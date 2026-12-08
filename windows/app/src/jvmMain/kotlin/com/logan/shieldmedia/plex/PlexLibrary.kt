package com.logan.shieldmedia.plex

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import com.logan.shieldmedia.player.StreamQuality
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Read access to a Plex Media Server's library. */
class PlexLibrary(private val session: PlexSession) {

    private val http get() = session.http

    // Kept for the whole run, so a library's filter bar is complete the moment it opens.
    private val genreCache = ConcurrentHashMap<String, List<LibrarySection>>()
    private val collectionCache = ConcurrentHashMap<String, List<PlexItem>>()
    /** Title -> a background other than the one Plex shows ("" when it has only one). */
    private val altArtCache = ConcurrentHashMap<String, String>()
    /** Plex guid -> whether it's a major release (see [majorTitles]). */
    private val majorCache = ConcurrentHashMap<String, Boolean>()

    /** The last speed test to the connected server (Mbps), for "may buffer" warnings. */
    val speedMbps get() = session.speedMbps

    private fun ActiveServer.url(path: String, vararg query: Pair<String, Any>): HttpUrl =
        "$baseUrl$path".toHttpUrl().newBuilder().apply {
            query.forEach { (k, v) -> addQueryParameter(k, v.toString()) }
        }.build()

    private suspend fun ActiveServer.container(path: String, vararg query: Pair<String, Any>): MediaContainer =
        http.get(url(path, *query), session.clientInfo, token, MediaContainerResponse.serializer()).container

    /** Home screen rows: Continue Watching, Recently Added per library, etc. */
    suspend fun homeHubs(server: ActiveServer): List<PlexHub> =
        server.container("/hubs", "count" to 20).hubs.filter { it.items.isNotEmpty() }

    suspend fun continueWatching(server: ActiveServer): PlexHub? =
        runCatching { server.container("/hubs/continueWatching", "count" to 20).hubs.firstOrNull() }.getOrNull()

    /** Every row Plex can offer for one library (recently added, recently released, seasonal...). */
    suspend fun sectionHubs(server: ActiveServer, sectionKey: String): List<PlexHub> =
        server.container("/hubs/sections/$sectionKey", "count" to 20).hubs

    suspend fun sections(server: ActiveServer): List<LibrarySection> =
        server.container("/library/sections").directories

    /**
     * One page of a library. [sort] is a Plex sort key such as "addedAt:desc"; [genreKey] comes
     * from [genres]; [unwatched] hides anything already watched.
     */
    suspend fun sectionItems(
        server: ActiveServer,
        sectionKey: String,
        start: Int,
        size: Int,
        sort: String = "titleSort",
        genreKey: String? = null,
        unwatched: Boolean = false,
    ): MediaContainer {
        val query = mutableListOf<Pair<String, Any>>(
            "sort" to sort,
            "X-Plex-Container-Start" to start,
            "X-Plex-Container-Size" to size,
        )
        genreKey?.let { query += "genre" to it }
        if (unwatched) query += "unwatched" to 1
        return server.container("/library/sections/$sectionKey/all", *query.toTypedArray())
    }

    /** Trailers, featurettes, etc. attached to a title. */
    suspend fun extras(server: ActiveServer, ratingKey: String): List<PlexItem> =
        server.container("/library/metadata/$ratingKey/extras").metadata

    fun cachedGenres(server: ActiveServer, sectionKey: String): List<LibrarySection>? = genreCache["${server.id}/$sectionKey"]

    fun cachedCollections(server: ActiveServer, sectionKey: String): List<PlexItem>? = collectionCache["${server.id}/$sectionKey"]

    /** A library's collections (e.g. "Marvel Cinematic Universe"), as items with a poster and count. */
    suspend fun collections(server: ActiveServer, sectionKey: String): List<PlexItem> =
        server.container("/library/sections/$sectionKey/collections").metadata.also { collectionCache["${server.id}/$sectionKey"] = it }

    suspend fun collectionItems(server: ActiveServer, collectionKey: String): List<PlexItem> =
        server.container("/library/collections/$collectionKey/children").metadata

    /** Loads every library's genres and collections in the background, ahead of opening it. */
    suspend fun prefetchFilters(server: ActiveServer, sectionKeys: List<String>) = coroutineScope {
        sectionKeys.forEach { key ->
            launch { runCatching { genres(server, key) } }
            launch { runCatching { collections(server, key) } }
        }
    }

    /**
     * The guids of [items] that are major releases: over $50M at the box office, a budget over
     * $40M, or more than 50,000 IMDb votes, from Plex's online metadata (20 titles a request).
     * Titles it can't look up (offline, not matched) are kept rather than hidden.
     */
    suspend fun majorTitles(items: List<PlexItem>): Set<String> {
        val guids = items.mapNotNull { it.guid }.distinct()
        val token = session.accountToken() ?: return guids.toSet()
        val unknown = mutableSetOf<String>()
        guids.filter { it.startsWith("plex://") && !majorCache.containsKey(it) }.chunked(20).forEach { chunk ->
            runCatching {
                val ids = chunk.joinToString(",") { it.substringAfterLast('/') }
                val url = "https://metadata.provider.plex.tv/library/metadata/$ids".toHttpUrl()
                http.get(url, session.clientInfo, token, ProviderResponse.serializer()).container.metadata
            }.onSuccess { found ->
                val byGuid = found.associateBy { it.guid }
                chunk.forEach { g -> majorCache[g] = byGuid[g]?.isMajorRelease() ?: false }
            }.onFailure { unknown += chunk }
        }
        return guids.filter { majorCache[it] ?: (it in unknown || !it.startsWith("plex://")) }.toSet()
    }

    private val showScoreCache = ConcurrentHashMap<String, ProviderTitle>()

    /**
     * [items] with Rotten Tomatoes scores for TV, from Plex's online metadata: servers keep TV
     * ratings from TMDB only, but the online catalog has the Tomatometer and audience score for
     * shows, as for movies. Seasons and episodes get their show's. Items that already have
     * Rotten Tomatoes scores, or that can't be looked up, stay as they are.
     */
    suspend fun withShowScores(items: List<PlexItem>): List<PlexItem> {
        fun PlexItem.showGuid() = when (type) {
            "show" -> guid
            "season" -> parentGuid
            "episode" -> grandparentGuid
            else -> null
        }?.takeIf { it.startsWith("plex://") }
        val wanted = items.filter { !it.hasRottenTomatoes() }.mapNotNull { it.showGuid() }.distinct()
        val token = session.accountToken()
        if (token != null) {
            wanted.filter { !showScoreCache.containsKey(it) }.chunked(20).forEach { chunk ->
                runCatching {
                    val ids = chunk.joinToString(",") { it.substringAfterLast('/') }
                    val url = "https://metadata.provider.plex.tv/library/metadata/$ids".toHttpUrl()
                    http.get(url, session.clientInfo, token, ProviderResponse.serializer()).container.metadata
                }.onSuccess { found ->
                    val byGuid = found.associateBy { it.guid }
                    chunk.forEach { g -> showScoreCache[g] = byGuid[g] ?: ProviderTitle(guid = g) }
                }
            }
        }
        return items.map { item ->
            if (item.hasRottenTomatoes()) return@map item
            val show = item.showGuid()?.let(showScoreCache::get) ?: return@map item
            val critics = show.rating?.takeIf { show.ratingImage.isRottenTomatoes() }
            val audience = show.audienceRating?.takeIf { show.audienceRatingImage.isRottenTomatoes() }
            if (critics == null && audience == null) return@map item
            item.copy(
                rating = critics,
                ratingImage = show.ratingImage.takeIf { critics != null },
                audienceRating = audience,
                audienceRatingImage = show.audienceRatingImage.takeIf { audience != null },
            )
        }
    }

    private fun String?.isRottenTomatoes() = this?.startsWith("rottentomatoes://") == true
    private fun PlexItem.hasRottenTomatoes() = ratingImage.isRottenTomatoes() || audienceRatingImage.isRottenTomatoes()

    private fun ProviderTitle.isMajorRelease() =
        (revenue ?: 0) >= 50_000_000 || (budget ?: 0) >= 40_000_000 || (imdbRatingCount ?: 0) >= 50_000

    /**
     * How fast media comes from [server] to this device, in Mbps: reads a real movie file for up
     * to 8 seconds. Remembered for the server, so movie pages can warn about files too big for it.
     */
    suspend fun speedTest(server: ActiveServer): Double {
        val movieSections = sections(server).filter { it.type == "movie" }
        val part = movieSections.firstNotNullOfOrNull { s ->
            sectionItems(server, s.key, 0, 20, "addedAt:desc").metadata
                .firstNotNullOfOrNull { it.media.firstOrNull()?.parts?.firstOrNull()?.takeIf { p -> (p.size ?: 0) > 300_000_000 } }
        } ?: error("There's no large movie file on this server to test with.")
        val (bytes, ms) = http.measureDownload(server.url(part.key), session.clientInfo, server.token, maxBytes = 600_000_000, maxMs = 8_000)
        val mbps = bytes * 8.0 / 1_000_000 / (ms / 1000.0)
        session.rememberSpeed(server.id, mbps)
        return mbps
    }

    /** Genres present in a library, for filtering. */
    suspend fun genres(server: ActiveServer, sectionKey: String): List<LibrarySection> =
        server.container("/library/sections/$sectionKey/genre").directories.also { genreCache["${server.id}/$sectionKey"] = it }

    suspend fun item(server: ActiveServer, ratingKey: String): PlexItem? =
        server.container("/library/metadata/$ratingKey", "includeImages" to 1, "includeMarkers" to 1, "includeGuids" to 1)
            .metadata.firstOrNull()
            // A show's or season's page shows its Rotten Tomatoes scores too (an episode keeps its own rating).
            ?.let { found -> if (found.type == "show" || found.type == "season") withShowScores(listOf(found)).first() else found }

    /**
     * A background for the title other than the one Plex shows (Plex keeps several for most
     * films), as a path for [imageUrl]. Null when it only has the one.
     */
    suspend fun secondaryArt(server: ActiveServer, ratingKey: String): String? {
        val cacheKey = "${server.id}/$ratingKey"
        altArtCache[cacheKey]?.let { return it.ifEmpty { null } }
        val arts = runCatching {
            http.get(server.url("/library/metadata/$ratingKey/arts"), session.clientInfo, server.token, ArtsResponse.serializer()).container.metadata
        }.getOrElse { return null }
        val pick = arts.firstOrNull { it.selected != true }?.let { it.thumb ?: it.key }?.takeIf { it.isNotBlank() }
        altArtCache[cacheKey] = pick.orEmpty()
        return pick
    }

    suspend fun children(server: ActiveServer, ratingKey: String): List<PlexItem> =
        server.container("/library/metadata/$ratingKey/children", "includeImages" to 1).metadata

    suspend fun search(server: ActiveServer, query: String): List<PlexHub> =
        server.container("/hubs/search", "query" to query, "limit" to 20).hubs.filter { it.items.isNotEmpty() }

    /** Server-side resized artwork, so a 4K poster never gets decoded just to fill a 136dp card. */
    fun imageUrl(server: ActiveServer, path: String?, width: Int, height: Int): String? {
        if (path.isNullOrBlank()) return null
        return server.url(
            "/photo/:/transcode",
            "width" to width,
            "height" to height,
            "minSize" to 1,
            "upscale" to 1,
            "url" to path,
            "X-Plex-Token" to server.token,
        ).toString()
    }

    // ---- playback state ----

    /**
     * Tells the server where playback is. This drives Continue Watching everywhere, the "Now
     * Playing" view in Plex, and marks the item watched once a stopped report passes ~90%.
     */
    suspend fun timeline(server: ActiveServer, item: PlexItem, state: String, timeMs: Long, durationMs: Long) {
        http.send(
            server.url(
                "/:/timeline",
                "ratingKey" to item.ratingKey,
                "key" to "/library/metadata/${item.ratingKey}",
                "state" to state,
                "time" to timeMs,
                "duration" to durationMs,
                "identifier" to "com.plexapp.plugins.library",
            ),
            session.clientInfo,
            server.token,
        )
    }

    suspend fun markWatched(server: ActiveServer, ratingKey: String) {
        http.send(server.url("/:/scrobble", "key" to ratingKey, "identifier" to "com.plexapp.plugins.library"), session.clientInfo, server.token)
    }

    /**
     * Drops an in-progress title from Continue Watching and forgets where it was stopped, so it
     * just says Play again. Plex's own remove action keeps the position, so the position is
     * cleared too, without changing whether it counts as watched: a rewatch stays watched.
     */
    suspend fun removeFromContinueWatching(server: ActiveServer, item: PlexItem) {
        runCatching {
            http.send(server.url("/actions/removeFromContinueWatching", "ratingKey" to item.ratingKey), session.clientInfo, server.token, method = "PUT")
        }
        if ((item.viewCount ?: 0) > 0) markWatched(server, item.ratingKey) else markUnwatched(server, item.ratingKey)
    }

    suspend fun markUnwatched(server: ActiveServer, ratingKey: String) {
        http.send(server.url("/:/unscrobble", "key" to ratingKey, "identifier" to "com.plexapp.plugins.library"), session.clientInfo, server.token)
    }

    /** The episode after [episode]: next in its season, else the first of the following season. */
    suspend fun nextEpisode(server: ActiveServer, episode: PlexItem): PlexItem? {
        val seasonKey = episode.parentRatingKey ?: return null
        val inSeason = children(server, seasonKey).sortedBy { it.index ?: 0 }
        inSeason.firstOrNull { (it.index ?: 0) > (episode.index ?: 0) }?.let { return it }
        val showKey = episode.grandparentRatingKey ?: return null
        val seasons = children(server, showKey).sortedBy { it.index ?: 0 }
        val nextSeason = seasons.firstOrNull { (it.index ?: 0) > (episode.parentIndex ?: 0) } ?: return null
        return children(server, nextSeason.ratingKey).minByOrNull { it.index ?: 0 }
    }

    /**
     * Asks Plex to convert the item to HLS: as a last resort when the original file can't play
     * here (no [quality]: best quality), or capped at [quality]'s bitrate and size. Direct stream
     * (original video/audio when they fit) is preferred over a full transcode.
     */
    fun transcodeUrl(server: ActiveServer, item: PlexItem, offsetMs: Long, sessionId: String, quality: StreamQuality? = null): String {
        val query = mutableListOf<Pair<String, Any>>(
            "path" to "/library/metadata/${item.ratingKey}",
            "mediaIndex" to 0,
            "partIndex" to 0,
            "protocol" to "hls",
            "offset" to offsetMs / 1000,
            "fastSeek" to 1,
            "directPlay" to 0,
            "directStream" to 1,
            "directStreamAudio" to 1,
            "videoQuality" to 100,
            "maxVideoBitrate" to (quality?.maxBitrateKbps ?: 40_000),
            "videoResolution" to (quality?.let { "${it.width}x${it.height}" } ?: "3840x2160"),
            "subtitles" to "auto",
            "session" to sessionId,
            "X-Plex-Session-Identifier" to sessionId,
            "X-Plex-Token" to server.token,
        )
        http.identityQuery(session.clientInfo).forEach { (k, v) -> query += k to v }
        return server.url("/video/:/transcode/universal/start.m3u8", *query.toTypedArray()).toString()
    }

    /** Makes [streamId] the part's audio track for this account; Plex uses it when it converts. */
    suspend fun selectAudioStream(server: ActiveServer, partId: Long, streamId: Long) {
        http.send(
            server.url("/library/parts/$partId", "audioStreamID" to streamId, "allParts" to 1),
            session.clientInfo,
            server.token,
            method = "PUT",
        )
    }

    /** The original file as a download (the server must allow downloads for this account). */
    fun downloadUrl(server: ActiveServer, partKey: String): String =
        server.url(partKey, "download" to 1, "X-Plex-Token" to server.token).toString()

    /** Direct-play URL for a media part: the original file, untouched. */
    fun directPlayUrl(server: ActiveServer, part: PlexPart): String =
        server.url(part.key, "X-Plex-Token" to server.token).toString()
}
