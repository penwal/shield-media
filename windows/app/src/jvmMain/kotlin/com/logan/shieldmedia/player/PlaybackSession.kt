package com.logan.shieldmedia.player

/** A range the viewer can jump past, e.g. an intro or the end credits. */
data class SkipMarker(val label: String, val startMs: Long, val endMs: Long, val isCredits: Boolean)

/** What plays after this item, shown on the Up Next card. */
data class UpNext(val title: String, val subtitle: String?, val imageUrl: String?)

enum class PlaybackReport { Playing, Paused, Stopped }

/** A way to play an item: the untouched original, or converted by the server to a bitrate cap. */
data class StreamQuality(val label: String, val maxBitrateKbps: Int?, val width: Int, val height: Int) {
    val isOriginal: Boolean get() = maxBitrateKbps == null

    companion object {
        val Original = StreamQuality("Original", null, 0, 0)

        /** Converted steps, best first (Plex's usual ladder). */
        val Converted = listOf(
            StreamQuality("4K · 40 Mbps", 40_000, 3840, 2160),
            StreamQuality("1080p · 20 Mbps", 20_000, 1920, 1080),
            StreamQuality("1080p · 12 Mbps", 12_000, 1920, 1080),
            StreamQuality("1080p · 8 Mbps", 8_000, 1920, 1080),
            StreamQuality("720p · 4 Mbps", 4_000, 1280, 720),
            StreamQuality("480p · 2 Mbps", 2_000, 720, 480),
        )
    }
}

/**
 * Hooks a content source (Plex) into the generic player: progress reporting, skip markers,
 * Up Next, and a fallback stream when the original file can't be played on this PC.
 */
interface PlaybackSession {
    val markers: List<SkipMarker>

    /** Called on play/pause, every few seconds while playing, and once when the player closes. */
    fun report(state: PlaybackReport, positionMs: Long, durationMs: Long)

    /** Loaded near the end of playback; null when there is nothing to play next. */
    suspend fun loadUpNext(): UpNext?

    /** Switch to the Up Next item. */
    fun playUpNext()

    /**
     * A converted stream to use when direct play fails, starting at [positionMs].
     * Null when no fallback exists.
     */
    suspend fun fallbackUri(positionMs: Long): String?

    /** The item's real length, when known: a converted stream doesn't report it reliably. */
    val durationMs: Long? get() = null

    /** Qualities the player offers, best first ([StreamQuality.Original] first). Empty: only the original. */
    val qualities: List<StreamQuality> get() = emptyList()

    /** A stream at [quality] starting at [positionMs] (the original file plays from its start). */
    suspend fun streamUri(quality: StreamQuality, positionMs: Long): String? = null

    /**
     * The file's audio tracks as the server knows them ([TrackOption.id] is the track's place,
     * 0-based). A converted stream carries only one, so these are what its audio menu offers.
     */
    val sourceAudio: List<TrackOption> get() = emptyList()

    /** Converted streams from now on use the file's audio track number [index] (0-based). */
    suspend fun setAudio(index: Int) {}
}
