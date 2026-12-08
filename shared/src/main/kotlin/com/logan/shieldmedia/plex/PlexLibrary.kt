package com.logan.shieldmedia.plex

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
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

    // ---- coming soon (Plex's online catalogue, not the server) ----

    /** "server id|token" -> (when worked out, the picks). */
    private val recommendedCache = ConcurrentHashMap<String, Pair<Long, List<PlexItem>>>()

    /**
     * Home's "Recommended for You": unwatched movies from [candidateSections], ranked against
     * what this profile has watched in [historySections] (the server answers for whoever's token
     * [server] carries, so each profile gets its own). A movie scores for being on Plex's similar
     * list of a recent watch, for genres the profile watches most, and for sharing directors or
     * main cast with it; recent watches count more, and well-rated films get a small lift. Empty
     * until the profile has watched a few movies. Worked out again after half an hour.
     */
    suspend fun recommendedMovies(server: ActiveServer, historySections: List<String>, candidateSections: List<String>): List<PlexItem> {
        val cacheKey = "${server.id}|${server.token.hashCode()}"
        recommendedCache[cacheKey]?.let { (at, items) -> if (System.currentTimeMillis() - at < 30 * 60_000L) return items }
        val (history, unwatched) = coroutineScope {
            val history = historySections.map { key ->
                async { runCatching { sectionItems(server, key, 0, 40, "lastViewedAt:desc").metadata }.getOrDefault(emptyList()) }
            }
            val unwatched = candidateSections.map { key ->
                async { runCatching { sectionItems(server, key, 0, 5000, "addedAt:desc", unwatched = true).metadata }.getOrDefault(emptyList()) }
            }
            history.flatMap { it.await() } to unwatched.flatMap { it.await() }
        }
        // The same film can sit in two libraries (a Blu-Ray copy): its most recent watch counts once.
        val seeds = history.filter { it.lastViewedAt != null && (it.viewCount ?: 0) > 0 }
            .sortedByDescending { it.lastViewedAt }
            .distinctBy { it.guid ?: it.ratingKey }
            .take(30)
        if (seeds.size < 3) return emptyList()
        val seen = seeds.mapNotNull { it.guid }.toSet()
        val weight = seeds.mapIndexed { i, seed ->
            seed to (1.0 / (1 + i * 0.12)) * (1 + ((seed.viewCount ?: 1) - 1).coerceAtMost(3) * 0.1)
        }
        val total = weight.sumOf { it.second }
        val genres = HashMap<String, Double>()
        val directors = HashMap<String, Double>()
        val cast = HashMap<String, Double>()
        for ((seed, w) in weight) {
            seed.genres.forEach { genres.merge(it.tag, w / total, Double::plus) }
            seed.directors.forEach { directors.merge(it.tag, w, Double::plus) }
            seed.roles.take(3).forEach { cast.merge(it.tag, w, Double::plus) }
        }
        // Plex's own "similar" lists for the ten latest watches. They can be way off (a 1989
        // martial-arts film listed Toy Story 5), so a match only counts fully when it shares a
        // genre with the film that listed it.
        val similar = HashMap<String, Double>()
        coroutineScope {
            weight.take(10).map { (seed, w) ->
                async {
                    val seedGenres = seed.genres.map { it.tag }.toSet()
                    runCatching { server.container("/library/metadata/${seed.ratingKey}/similar", "count" to 20).metadata }
                        .getOrDefault(emptyList())
                        .map { it to if (it.genres.any { g -> g.tag in seedGenres }) w else w * 0.2 }
                }
            }.flatMap { it.await() }
        }.forEach { (item, w) -> item.guid?.let { similar.merge(it, w, Double::plus) } }

        val picks = unwatched
            .filter { (it.viewOffset ?: 0) <= 0 && it.guid !in seen }
            .distinctBy { it.guid ?: it.ratingKey }
            .map { movie ->
                val genreFit = if (movie.genres.isEmpty()) 0.0 else movie.genres.sumOf { genres[it.tag] ?: 0.0 } / movie.genres.size
                val directorFit = movie.directors.sumOf { directors[it.tag] ?: 0.0 }.coerceAtMost(1.0)
                val castFit = movie.roles.take(3).sumOf { cast[it.tag] ?: 0.0 }.coerceAtMost(2.0)
                val quality = ((movie.audienceRating ?: movie.rating ?: 6.0) / 10).coerceIn(0.0, 1.0)
                // Weighed so the profile's own taste leads and Plex's similar lists only help: the next
                // Hunger Games (same director, cast and genres) should beat a stray similar match.
                val score = 2.0 * (similar[movie.guid] ?: 0.0).coerceAtMost(1.5) + 5.0 * genreFit + 1.5 * directorFit +
                    0.8 * castFit + 0.5 * quality
                movie to score
            }
            .filter { (_, score) -> score > 2.5 }
            .sortedByDescending { it.second }
            .take(20)
            .map { it.first }
        recommendedCache[cacheKey] = System.currentTimeMillis() to picks
        return picks
    }

    private var comingSoonCache: Pair<Long, List<PlexItem>>? = null
    /** "server id|guid" -> (when checked, on the server). */
    private val onServerCache = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    /**
     * Home's "New & Coming Soon": major-studio movies out in the last six weeks that [server]
     * doesn't have yet, and those coming out in the next month: the 15 nearest today, in date
     * order (the oldest releases and the furthest off drop first). From Plex's online
     * catalogue, so they have no server ratingKey: theirs starts with [UPCOMING_PREFIX] (see
     * [upcomingItem]). Their [PlexItem.studio] is the major studio behind them.
     */
    suspend fun comingSoon(server: ActiveServer): List<PlexItem> {
        val today = java.time.LocalDate.now().toString()
        val films = majorFilmsAroundNow()
        val missing = coroutineScope {
            films.map { film -> async { film.takeIf { (it.originallyAvailableAt ?: "") > today || !isOnServer(server, it.guid) } } }
                .mapNotNull { it.await() }
        }
        val now = java.time.LocalDate.now().toEpochDay()
        fun PlexItem.day() = originallyAvailableAt?.let { runCatching { java.time.LocalDate.parse(it).toEpochDay() }.getOrNull() } ?: now
        val picked = missing.sortedBy { kotlin.math.abs(it.day() - now) }.take(COMING_SOON_MAX)
        return withReleaseDates(picked).sortedBy { it.day() }
    }

    /** Whether any library on [server] has the film with this Plex [guid] (checked again after half an hour). */
    private suspend fun isOnServer(server: ActiveServer, guid: String?): Boolean {
        guid ?: return false
        val key = "${server.id}|$guid"
        onServerCache[key]?.let { (at, has) -> if (System.currentTimeMillis() - at < 30 * 60_000L) return has }
        val has = runCatching { server.container("/library/all", "type" to 1, "guid" to guid).size > 0 }.getOrElse { return false }
        onServerCache[key] = System.currentTimeMillis() to has
        return has
    }

    /**
     * Major-studio movies released in the last six weeks or coming in the next month, in date
     * order, from Plex's online catalogue: its Coming Soon, Highly Anticipated and most-watchlisted
     * lists, this year's best, new family films, and the films behind its trailer lists. Kept for
     * a few hours.
     */
    private suspend fun majorFilmsAroundNow(): List<PlexItem> {
        comingSoonCache?.let { (at, items) -> if (System.currentTimeMillis() - at < COMING_SOON_TTL_MS) return items }
        val token = session.accountToken() ?: return emptyList()
        val now = java.time.LocalDate.now()
        val from = now.minusWeeks(6)
        val until = now.plusMonths(1)
        suspend fun hub(name: String, size: Int): List<PlexItem> = runCatching {
            val url = "https://discover.provider.plex.tv/hubs/sections/home/$name".toHttpUrl().newBuilder()
                .addQueryParameter("X-Plex-Container-Start", "0")
                .addQueryParameter("X-Plex-Container-Size", size.toString())
                .build()
            catalogue(url, token)
        }.getOrDefault(emptyList())
        val candidates = coroutineScope {
            listOf(
                "coming-soon" to 100, "highly-anticipated-movies" to 60, "top_watchlisted" to 100,
                "best-movies-of-2026" to 100, "recently-released-family" to 100, "trending-plex" to 100,
                "blockbuster-trailers" to 60, "trending-trailers" to 60, "recently-released-trailers" to 100,
            ).map { (name, size) -> async { hub(name, size) } }.flatMap { it.await() }
        }
            // A trailer stands for its film (primaryGuid plex://movie/<its ratingKey>).
            .mapNotNull { item ->
                when (item.type) {
                    "movie" -> item.ratingKey.takeIf { it.isNotEmpty() }
                    "clip" -> item.primaryGuid?.takeIf { it.startsWith("plex://movie/") }?.substringAfterLast('/')
                    else -> null
                }
            }
            .distinct()
        // The lists only name a film's main production company; the full entries name them all
        // (Jumanji: Matt Tolmach Productions, Seven Bucks, Columbia Pictures...).
        val full = coroutineScope {
            candidates.chunked(20).map { chunk ->
                async {
                    runCatching {
                        val url = "https://metadata.provider.plex.tv/library/metadata/${chunk.joinToString(",")}".toHttpUrl()
                        catalogue(url, token)
                    }.getOrDefault(emptyList())
                }
            }.flatMap { it.await() }
        }
        val items = full
            .filter { item ->
                val date = item.originallyAvailableAt?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                item.type == "movie" && date != null && !date.isBefore(from) && date.isBefore(until)
            }
            .distinctBy { it.ratingKey }
            .mapNotNull { item ->
                val major = item.studios.map { it.tag }.plus(listOfNotNull(item.studio)).firstOrNull(::isMajorStudio) ?: return@mapNotNull null
                item.copy(ratingKey = UPCOMING_PREFIX + item.ratingKey, studio = major)
            }
            .sortedBy { it.originallyAvailableAt }
        if (items.isNotEmpty()) comingSoonCache = System.currentTimeMillis() to items
        return items
    }

    /**
     * Entries from Plex's online catalogue, read loosely. Some carry trailer files whose ids
     * aren't numbers, which [PlexItem] can't take: read strictly, one of those would lose the
     * whole list (Sunrise on the Reaping went missing that way). Files aren't needed for these
     * pages, so they're left out, and an entry that still doesn't fit is skipped on its own.
     */
    private suspend fun catalogue(url: HttpUrl, token: String): List<PlexItem> {
        val root = http.get(url, session.clientInfo, token, JsonObject.serializer())
        val entries = (root["MediaContainer"] as? JsonObject)?.get("Metadata") as? JsonArray ?: return emptyList()
        return entries.mapNotNull { entry ->
            val fields = entry as? JsonObject ?: return@mapNotNull null
            runCatching { plexJson.decodeFromJsonElement(PlexItem.serializer(), JsonObject(fields - "Media")) }.getOrNull()
        }
    }

    /**
     * The page of a [comingSoon] movie (its ratingKey starts with [UPCOMING_PREFIX]): the entry
     * Home already holds, else fetched from Plex's online catalogue. Null if Plex doesn't know it.
     */
    suspend fun upcomingItem(ratingKey: String): PlexItem? {
        comingSoonCache?.second?.firstOrNull { it.ratingKey == ratingKey }?.let { return withReleaseDates(listOf(it)).first() }
        val id = ratingKey.removePrefix(UPCOMING_PREFIX)
        val token = session.accountToken() ?: return null
        val found = runCatching {
            val url = "https://metadata.provider.plex.tv/library/metadata/$id".toHttpUrl()
            catalogue(url, token).firstOrNull()
        }.getOrNull() ?: return null
        val major = found.studios.map { it.tag }.plus(listOfNotNull(found.studio)).firstOrNull(::isMajorStudio) ?: found.studio
        return withReleaseDates(listOf(found.copy(ratingKey = ratingKey, studio = major))).first()
    }

    /** TMDB id -> (when fetched, US theatrical, digital and Blu-ray/DVD dates as yyyy-MM-dd). */
    private val releaseDatesCache = ConcurrentHashMap<String, Pair<Long, ReleaseDates>>()

    private data class ReleaseDates(val theatrical: String?, val digital: String?, val physical: String?)

    /** Whether TMDB accepts [key]; Settings checks it as it's typed. */
    suspend fun checkTmdbKey(key: String): Boolean = runCatching { tmdb("configuration", key.trim()) != null }.getOrDefault(false)

    /** A TMDB API call. Takes either kind of key: the short API key, or the long read access token. */
    private suspend fun tmdb(path: String, key: String): JsonObject? {
        val token = key.startsWith("eyJ")
        val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder()
            .apply { if (!token) addQueryParameter("api_key", key) }
            .build()
        val headers = buildMap {
            put("Accept", "application/json")
            if (token) put("Authorization", "Bearer $key")
        }
        val body = http.getOther(url, headers) ?: return null
        return kotlinx.serialization.json.Json.parseToJsonElement(body) as? JsonObject
    }

    /**
     * New & Coming Soon movies with TMDB's US release dates, once a TMDB key is set in Settings.
     * Plex only knows one release date, which can be another country's, and nothing about
     * streaming or Blu-ray: TMDB's theatrical date replaces it, and its digital and Blu-ray/DVD
     * dates are added once a studio announces them. Kept for half a day.
     */
    private suspend fun withReleaseDates(items: List<PlexItem>): List<PlexItem> {
        val key = session.tmdbKey() ?: return items
        return coroutineScope {
            items.map { item ->
                async {
                    val id = item.externalIds.firstOrNull { it.id.startsWith("tmdb://") }?.id?.removePrefix("tmdb://")
                        ?: return@async item
                    val dates = releaseDatesCache[id]?.takeIf { System.currentTimeMillis() - it.first < 12 * 3_600_000L }?.second
                        ?: fetchReleaseDates(id, key)?.also { releaseDatesCache[id] = System.currentTimeMillis() to it }
                        ?: return@async item
                    item.copy(
                        originallyAvailableAt = dates.theatrical ?: item.originallyAvailableAt,
                        digitalRelease = dates.digital,
                        physicalRelease = dates.physical,
                        releaseDatesKnown = true,
                    )
                }
            }.map { it.await() }
        }
    }

    private suspend fun fetchReleaseDates(tmdbId: String, key: String): ReleaseDates? {
        val root = runCatching { tmdb("movie/$tmdbId/release_dates", key) }.getOrNull() ?: return null
        val us = (root["results"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .firstOrNull { it["iso_3166_1"]?.jsonPrimitive?.contentOrNull == "US" }
        // TMDB's types: 1 premiere, 2 limited theatrical, 3 theatrical, 4 digital, 5 physical, 6 TV.
        val dates = (us?.get("release_dates") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { d ->
            val type = d["type"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val date = d["release_date"]?.jsonPrimitive?.contentOrNull?.take(10) ?: return@mapNotNull null
            type to date
        }
        fun earliest(type: Int) = dates.filter { it.first == type }.minOfOrNull { it.second }
        return ReleaseDates(theatrical = earliest(3) ?: earliest(2), digital = earliest(4), physical = earliest(5))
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
     * Drops a title from Continue Watching: an in-progress one, or the next episode of a show
     * Plex lists as up next. An in-progress title also forgets where it was stopped, so it just
     * says Play again. Plex's own remove action keeps the position, so the position is cleared
     * too, without changing whether it counts as watched: a rewatch stays watched.
     */
    suspend fun removeFromContinueWatching(server: ActiveServer, item: PlexItem) {
        runCatching {
            http.send(server.url("/actions/removeFromContinueWatching", "ratingKey" to item.ratingKey), session.clientInfo, server.token, method = "PUT")
        }
        if ((item.viewOffset ?: 0) <= 0) return
        if ((item.viewCount ?: 0) > 0) markWatched(server, item.ratingKey) else markUnwatched(server, item.ratingKey)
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
     * here (no limits: best quality), or capped at [maxBitrateKbps] and [maxWidth]x[maxHeight]
     * (Windows' streaming quality choice). Direct stream (original video/audio when they fit) is
     * preferred over a full transcode.
     */
    fun transcodeUrl(
        server: ActiveServer,
        item: PlexItem,
        offsetMs: Long,
        sessionId: String,
        maxBitrateKbps: Int? = null,
        maxWidth: Int? = null,
        maxHeight: Int? = null,
    ): String {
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
            "maxVideoBitrate" to (maxBitrateKbps ?: 40_000),
            "videoResolution" to "${maxWidth ?: 3840}x${maxHeight ?: 2160}",
            "subtitles" to "auto",
            "session" to sessionId,
            "X-Plex-Session-Identifier" to sessionId,
            "X-Plex-Token" to server.token,
        )
        http.identityQuery(session.clientInfo).forEach { (k, v) -> query += k to v }
        return server.url("/video/:/transcode/universal/start.m3u8", *query.toTypedArray()).toString()
    }

    /** The original file as a download (the server must allow downloads for this account). */
    fun downloadUrl(server: ActiveServer, partKey: String): String =
        server.url(partKey, "download" to 1, "X-Plex-Token" to server.token).toString()

    /** Direct-play URL for a media part: the original file, untouched. */
    fun directPlayUrl(server: ActiveServer, part: PlexPart): String =
        server.url(part.key, "X-Plex-Token" to server.token).toString()
}

/** ratingKey prefix of [PlexLibrary.comingSoon] movies: from Plex's online catalogue, not the server. */
const val UPCOMING_PREFIX = "upcoming:"

private const val COMING_SOON_MAX = 15
private const val COMING_SOON_TTL_MS = 6 * 60 * 60 * 1000L

/** The big studios and their labels (Disney, Warner Bros., Universal, Sony, Paramount, Lionsgate, Amazon MGM). */
private val MAJOR_STUDIOS = listOf(
    "walt disney", "disney animation", "marvel studios", "lucasfilm", "pixar", "20th century", "searchlight pictures",
    "warner bros", "new line cinema", "dc studios", "legendary pictures",
    "universal pictures", "illumination", "dreamworks animation", "focus features", "amblin", "blumhouse",
    "columbia pictures", "sony pictures", "tristar", "screen gems",
    "paramount pictures", "paramount animation", "nickelodeon movies",
    "lionsgate", "summit entertainment",
    "metro-goldwyn-mayer", "amazon mgm", "united artists",
)

/** Their direct-to-video and TV arms, which aren't the big releases this is about. */
private val NOT_THEATRICAL = listOf("warner bros. animation", "home entertainment", "television")

internal fun isMajorStudio(name: String): Boolean = name.lowercase().let { n ->
    MAJOR_STUDIOS.any { it in n } && NOT_THEATRICAL.none { it in n }
}
