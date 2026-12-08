package com.logan.shieldmedia.plex.ui

import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexStream

/** Starts playback of a Plex item; [fromStart] ignores any saved position. */
typealias PlexPlayHandler = (ratingKey: String, fromStart: Boolean) -> Unit

sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Failed(val message: String) : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
}

/** Everything a Plex screen needs: the library API and the server it's talking to. */
class PlexEnv(val library: PlexLibrary, val server: ActiveServer) {

    /**
     * Identifies this connection for screen state: a profile switch (new token) or a new address
     * gives screens a fresh ViewModel instead of one still talking as the old profile.
     */
    val key: String = "${server.id}-${(server.token + server.baseUrl).hashCode()}"

    fun poster(item: PlexItem): String? = library.imageUrl(server, item.posterPath(), 300, 450)
    /** Big single posters (the Blu-Ray deck): sharp at 4K output. */
    fun posterLarge(item: PlexItem): String? = library.imageUrl(server, item.posterPath(), 800, 1200)
    fun landscape(item: PlexItem): String? = library.imageUrl(server, item.landscapePath(), 520, 293)
    fun backdrop(item: PlexItem?): String? = item?.let { library.imageUrl(server, it.artPath(), 1920, 1080) }
    /** A second background for [item] (not the one shown behind it), for the Blu-Ray disc's print. */
    suspend fun secondaryBackdrop(item: PlexItem): String? =
        library.secondaryArt(server, item.ratingKey)?.let { library.imageUrl(server, it, 1280, 720) }
    fun logo(item: PlexItem): String? = library.imageUrl(server, item.clearLogo, 900, 360)
    fun person(path: String?): String? = library.imageUrl(server, path, 200, 200)

    /**
     * The sharpest trailer available: every trailer comes in several versions (1080p, 720p,
     * 480p...), so take the highest-resolution, highest-bitrate one, preferring the main trailer.
     */
    suspend fun trailerUrl(ratingKey: String): String? {
        val trailers = library.extras(server, ratingKey).filter { it.subtype == "trailer" }
        val best = trailers.withIndex()
            .flatMap { (i, t) -> t.media.map { m -> Triple(i, m, m.parts.firstOrNull()) } }
            .filter { it.third != null }
            .maxWithOrNull(
                compareBy<Triple<Int, com.logan.shieldmedia.plex.PlexMedia, com.logan.shieldmedia.plex.PlexPart?>>(
                    { it.second.width ?: 0 },
                    { -it.first }, // same resolution: the earlier (main) trailer wins
                    { it.second.bitrate ?: 0 },
                ),
            ) ?: return null
        return library.directPlayUrl(server, best.third!!)
    }

    fun play(item: PlexItem, fromStart: Boolean, onPlay: PlexPlayHandler): Boolean {
        if (item.type !in setOf("movie", "episode")) return false
        onPlay(item.ratingKey, fromStart)
        return true
    }
}

internal fun PlexItem.posterPath(): String? = when (type) {
    "episode" -> grandparentThumb ?: parentThumb ?: thumb
    "season" -> thumb ?: parentThumb
    else -> thumb
}

internal fun PlexItem.landscapePath(): String? = when (type) {
    "episode" -> thumb ?: grandparentArt
    else -> art ?: thumb
}

internal fun PlexItem.artPath(): String? = when (type) {
    "episode", "season" -> grandparentArt ?: art
    else -> art
}

internal fun PlexItem.playerTitle(): String = when (type) {
    "episode" -> listOfNotNull(grandparentTitle, episodeLabel, title).joinToString("  ·  ")
    else -> listOfNotNull(title, year?.toString()).joinToString("  ·  ")
}

/** Card caption pieces: (title, subtitle). Episodes lead with the show name. */
/** A movie from Plex's online catalogue that isn't on the server (Home's New & Coming Soon). */
internal val PlexItem.isUpcoming: Boolean get() = ratingKey.startsWith(com.logan.shieldmedia.plex.UPCOMING_PREFIX)

/** When an [isUpcoming] movie comes out: "Dec 16" ("Mar 11, 2027" after this year), or "Out Nov 25" once it has. */
internal fun PlexItem.releaseLabel(): String? {
    val day = releaseDay(originallyAvailableAt) ?: return null
    return if (isFuture(originallyAvailableAt)) day else "Out $day"
}

/** "Dec 16", or "Mar 11, 2027" outside this year, from a yyyy-MM-dd date. */
internal fun releaseDay(iso: String?): String? {
    val date = iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
    val pattern = if (date.year == java.time.LocalDate.now().year) "MMM d" else "MMM d, yyyy"
    return date.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.getDefault()))
}

internal fun isFuture(iso: String?): Boolean =
    iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)).isAfter(java.time.LocalDate.now()) }.getOrNull() } == true

/** "Digital Jan 6", "On digital now", or with [announced] "Digital date not announced" (TMDB asked, nothing yet). */
internal fun PlexItem.digitalLabel(announced: Boolean = false): String? = when {
    digitalRelease != null -> if (isFuture(digitalRelease)) "Digital ${releaseDay(digitalRelease)}" else "On digital now"
    announced && releaseDatesKnown -> "Digital date not announced"
    else -> null
}

/** The strip across an [isUpcoming] poster: "OUT NOW" (highlighted) once released, else "DEC 16". */
internal fun PlexItem.upcomingRibbon(): Pair<String, Boolean>? {
    val label = releaseLabel() ?: return null
    return when {
        digitalRelease != null && !isFuture(digitalRelease) -> "ON DIGITAL" to true
        label.startsWith("Out ") -> (if (releaseDatesKnown) "IN THEATERS" else "OUT NOW") to true
        else -> label.substringBefore(',').uppercase() to false
    }
}

internal fun PlexItem.cardText(): Pair<String, String?> = if (isUpcoming) title to (studio ?: releaseLabel()) else when (type) {
    "episode" -> (grandparentTitle ?: title) to listOfNotNull(episodeLabel, title).joinToString(" · ")
    "season" -> (parentTitle ?: title) to title
    "movie" -> {
        val offset = viewOffset ?: 0L
        val total = duration
        title to if (offset > 0 && total != null) "${formatDuration(total - offset)} left" else year?.toString()
    }
    else -> title to year?.toString()
}

internal fun formatDuration(ms: Long): String {
    val minutes = (ms / 60_000).toInt()
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

internal fun formatTimestamp(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "2019 · 2h 14m · 🍅 92% · 🍿 85%" — the quiet facts line under a title. */
internal fun PlexItem.factsLine(): String = if (isUpcoming) {
    listOfNotNull(releaseLabel()?.let { if (it.startsWith("Out ")) it else "Coming $it" }, digitalLabel(), studio, contentRating).joinToString("  ·  ")
} else (
    listOfNotNull(
        if (type == "episode") listOfNotNull(episodeLabel, originallyAvailableAt?.take(4)).joinToString(" · ") else year?.toString(),
        duration?.takeIf { type != "show" }?.let(::formatDuration),
        childCount?.takeIf { type == "show" }?.let { if (it == 1) "1 season" else "$it seasons" },
    ) + scores()
    ).filter { it.isNotBlank() }.joinToString("  ·  ")

/**
 * Rotten Tomatoes first: the critics' Tomatometer (🍅) and the audience score (🍿), as Plex
 * stores them when a library's ratings come from Rotten Tomatoes. Without those, the IMDb
 * rating (★ 7.3), or whatever single score the server has.
 */
internal fun PlexItem.scores(): List<String> {
    fun fromRt(image: String?) = image?.startsWith("rottentomatoes://") == true
    val tomatometer = rating?.takeIf { fromRt(ratingImage) }
    val popcorn = audienceRating?.takeIf { fromRt(audienceRatingImage) }
    if (tomatometer != null || popcorn != null) {
        return listOfNotNull(tomatometer?.let { "🍅 ${percent(it)}" }, popcorn?.let { "🍿 ${percent(it)}" })
    }
    val imdb = ratings.firstOrNull { it.image.startsWith("imdb://") }?.value
        ?: audienceRating?.takeIf { audienceRatingImage?.startsWith("imdb://") == true }
    return listOfNotNull((imdb ?: audienceRating ?: rating)?.let { "★ %.1f".format(it) })
}

private fun percent(outOfTen: Double) = "${(outOfTen * 10).toInt()}%"

/** Tech badges from the primary file: 4K, DOLBY VISION / HDR10, ATMOS / TRUEHD 7.1, CC. */
internal fun PlexItem.specBadges(): List<String> {
    val media = media.firstOrNull() ?: return listOfNotNull(contentRating)
    val streams = media.parts.firstOrNull()?.streams.orEmpty()
    val video = streams.firstOrNull { it.streamType == PlexStream.VIDEO }
    val audio = streams.filter { it.streamType == PlexStream.AUDIO }.let { list ->
        list.firstOrNull { it.selected == true } ?: list.firstOrNull { it.isDefault == true } ?: list.firstOrNull()
    }
    val hasSubs = streams.any { it.streamType == PlexStream.SUBTITLE }

    val resolution = when (media.videoResolution?.lowercase()) {
        "4k" -> "4K"
        "1080" -> "1080p"
        "720" -> "720p"
        null -> null
        else -> "SD"
    }
    val range = when {
        video?.doviPresent == true -> "Dolby Vision"
        video?.colorTrc == "smpte2084" -> "HDR10"
        video?.colorTrc == "arib-std-b67" -> "HLG"
        else -> null
    }
    val audioLabel = audio?.let { a ->
        val title = (a.extendedDisplayTitle ?: a.displayTitle).orEmpty()
        val codec = when (a.codec?.lowercase()) {
            "truehd" -> "TrueHD"
            "eac3" -> "DD+"
            "ac3" -> "Dolby Digital"
            "dca", "dts" -> if (title.contains("DTS-HD", ignoreCase = true)) "DTS-HD" else "DTS"
            "flac" -> "FLAC"
            "aac" -> "AAC"
            "opus" -> "Opus"
            else -> a.codec?.uppercase()
        }
        val channels = when (a.channels ?: media.audioChannels) {
            8 -> "7.1"
            6 -> "5.1"
            2 -> "Stereo"
            else -> null
        }
        if (title.contains("Atmos", ignoreCase = true)) "Atmos" else listOfNotNull(codec, channels).joinToString(" ")
    }
    return listOfNotNull(contentRating, resolution, range, audioLabel, "CC".takeIf { hasSubs })
}
