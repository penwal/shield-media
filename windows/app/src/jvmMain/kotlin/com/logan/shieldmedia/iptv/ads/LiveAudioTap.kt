package com.logan.shieldmedia.iptv.ads

import com.logan.shieldmedia.platform.AppDirs
import com.logan.shieldmedia.platform.Log
import com.logan.shieldmedia.player.mpv.MpvOutput
import com.logan.shieldmedia.player.mpv.MpvPlayer
import com.logan.shieldmedia.player.mpv.MpvStreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The app's one commercial detector: what it learns is shared by every channel and kept between runs. */
object Commercials {
    val detector: CommercialDetector by lazy {
        CommercialDetector(
            libraryFile = File(AppDirs.data, "commercials.bin"),
            recentFile = File(AppDirs.data, "commercials-recent.bin"),
            // About a million fingerprints: several hours of TV.
            recentCapacityBits = 20,
            maxLibraryFingerprints = 2_000_000,
            log = { Log.i("Commercials", it) },
        )
    }

    /** Temporary recordings; anything left from an earlier run is cleared out first. */
    internal val audioDir: File by lazy {
        File(AppDirs.cache, "live-audio").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    internal val taps = AtomicInteger()
}

/**
 * Feeds what a live channel sounds like to the [CommercialDetector], without a second connection
 * to the provider (most allow only one): [player] records the stream it's already receiving to a
 * temporary file (mpv's stream-record), and a second, silent mpv decodes that growing file to
 * 16 kHz mono samples. It reads the file through [RecordingTail], which waits for more: providers
 * send in bursts several seconds apart, and mpv's own appending:// gave up after two seconds
 * without new data, so the decoder kept ending and starting over. Every few minutes the
 * recording moves on to a new file, so the files stay small; each part is deleted once heard.
 *
 * The player reads a few seconds ahead of what it shows, so commercials are usually found just
 * before they're on screen. [breakAt] answers in the player's own time.
 */
class LiveAudioTap(
    private val player: MpvPlayer,
    private val channelKey: String,
    private val detector: CommercialDetector = Commercials.detector,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = LinkedBlockingQueue<Part>()
    private val parts = CopyOnWriteArrayList<Part>()
    private val tapId = Commercials.taps.incrementAndGet()
    @Volatile private var stopped = false
    private var reader: Thread? = null

    private class Part(val rec: File, val pcm: File) {
        @Volatile var decoder: MpvPlayer? = null
        /** Its decoder has finished: the recording stopped growing. */
        @Volatile var done = false
        /** The recording has moved on to the next part: once read to its end, this one is over. */
        @Volatile var closed = false
        /** Player time (seconds) at the start of this part's audio; infinite until measured. */
        @Volatile var offset = Double.POSITIVE_INFINITY
        /** Where this part starts on the detector's clock; -1 until it's being heard. */
        @Volatile var startA = -1
    }

    fun start() {
        reader = Thread(::readLoop, "commercials-audio").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
        scope.launch { recordLoop() }
    }

    /** Stops listening and cleans up (in the background: decoders take a moment to close). */
    fun stop() {
        if (stopped) return
        stopped = true
        scope.cancel()
        player.setProperty("stream-record", "")
        (parts + queue).forEach { it.closed = true }
        val readerThread = reader
        readerThread?.interrupt()
        Thread({
            readerThread?.join(3_000)
            (parts + queue).forEach(::discard)
            detector.save(withRecent = true)
        }, "commercials-cleanup").apply { isDaemon = false }.start()
    }

    /**
     * The commercials (by id) on screen at the player's [positionMs], or none. A gap of up to a
     * two and a half seconds between two commercials counts as part of the break.
     */
    fun breakAt(positionMs: Long): Set<Int> {
        val heard = parts.filter { it.startA >= 0 }
        if (heard.isEmpty()) return emptySet()
        val at = positionMs / 1000.0
        val spans = detector.coverSpans(from = heard.first().startA).mapNotNull { s ->
            // A span belongs to the part it was found in (where it ends, give or take).
            val part = heard.lastOrNull { it.startA <= s.end } ?: heard.first()
            if (!part.offset.isFinite()) return@mapNotNull null
            Triple(s.adId, part.offset + (s.start - part.startA) / FPS, part.offset + (s.end - part.startA) / FPS)
        }
        val now = spans.filter { (_, start, end) -> at >= start && at < end }.map { it.first }.toSet()
        if (now.isNotEmpty()) return now
        val justEnded = spans.filter { (_, _, end) -> end <= at && end > at - BRIDGE_S }
        val startingSoon = spans.filter { (_, start, _) -> start > at && start <= at + BRIDGE_S }
        return if (justEnded.isNotEmpty() && startingSoon.isNotEmpty()) (justEnded + startingSoon).map { it.first }.toSet() else emptySet()
    }

    private suspend fun recordLoop() {
        var n = 0
        var previous: Part? = null
        while (scope.isActive) {
            n++
            val part = Part(File(Commercials.audioDir, "$tapId-$n.ts"), File(Commercials.audioDir, "$tapId-$n.pcm"))
            player.setProperty("stream-record", part.rec.absolutePath)
            previous?.closed = true
            previous = part
            // Something to decode first (none comes while paused, or if the stream stalls).
            val began = System.currentTimeMillis()
            while (part.rec.length() < MIN_RECORDING_BYTES && System.currentTimeMillis() - began < 30_000) delay(250)
            if (part.rec.length() < MIN_RECORDING_BYTES) {
                player.setProperty("stream-record", "")
                previous = null
                part.rec.delete()
                delay(5_000)
                continue
            }
            val decoder = MpvPlayer(decoderOptions(part.pcm), MpvOutput.Audio)
            part.decoder = decoder
            scope.launch {
                val end = decoder.ended.first()
                part.done = true
                if (end is com.logan.shieldmedia.player.mpv.MpvEnd.Failed) Log.w(TAG, "Couldn't decode part $n: ${end.message}")
            }
            decoder.addStreamProtocol(TAIL_PROTOCOL) { RecordingTail(part) }
            decoder.load("$TAIL_PROTOCOL://$tapId-$n")
            parts.add(part)
            queue.put(part)
            while (parts.size > KEEP_PARTS) parts.firstOrNull { it.done && it.decoder == null }?.let(parts::remove) ?: break
            if (n == 1) Log.i(TAG, "Listening for commercials")

            val since = System.currentTimeMillis()
            while (!part.done && System.currentTimeMillis() - since < PART_MS) {
                delay(250)
                measureOffset(part)
            }
            // Ended early (paused, or a stall): give it a moment before recording again.
            if (part.done) delay(1_000)
            // The recording moves to the next file; this part's decoder finishes the old one.
        }
    }

    /**
     * Lines a part's audio up with the player's clock. The recording ends at the newest data the
     * player has read (demuxer-cache-time); the decoder trails the end of the file by a moment,
     * never leads it. So (cache end − decoded) is at least the offset, and its smallest value
     * over time is the offset.
     */
    private fun measureOffset(part: Part) {
        val cacheEnd = player.buffered.value / 1000.0
        val decoded = part.pcm.length() / 4.0 / Olaf.SAMPLE_RATE
        if (decoded < 1.0 || cacheEnd <= 0.0) return
        val offset = cacheEnd - decoded
        if (offset < part.offset) {
            if (part.offset.isInfinite()) Log.i(TAG, "Audio lined up: ${"%.1f".format(cacheEnd - player.position.value / 1000.0)}s ahead of the picture")
            part.offset = offset
        }
    }

    private fun readLoop() {
        val bytes = ByteArray(Olaf.SAMPLE_RATE) // a quarter second of 4-byte floats
        val samples = FloatArray(bytes.size / 4)
        var lastSave = System.currentTimeMillis()
        try {
            while (!stopped) {
                val part = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                part.startA = detector.startSegment(channelKey)
                var file: RandomAccessFile? = null
                var position = 0L
                try {
                    while (!stopped) {
                        if (file == null && part.pcm.exists()) file = RandomAccessFile(part.pcm, "r")
                        val available = (file?.length() ?: 0L) - position
                        if (file != null && available >= 4) {
                            val n = (minOf(available, bytes.size.toLong()).toInt()) and 3.inv()
                            file.seek(position)
                            file.readFully(bytes, 0, n)
                            position += n
                            ByteBuffer.wrap(bytes, 0, n).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples, 0, n / 4)
                            for (i in 0 until n / 4) if (samples[i].isNaN()) samples[i] = 0f
                            detector.feed(samples, 0, n / 4)
                        } else if (part.done) {
                            // Closing the decoder flushes the last of its output; then read that.
                            val d = part.decoder ?: break
                            part.decoder = null
                            d.release()
                        } else {
                            Thread.sleep(50)
                        }
                    }
                } finally {
                    file?.close()
                    discard(part)
                }
                if (System.currentTimeMillis() - lastSave > SAVE_EVERY_MS) {
                    lastSave = System.currentTimeMillis()
                    detector.save(withRecent = false)
                }
            }
        } catch (_: InterruptedException) {
            // stop()
        } catch (e: Exception) {
            Log.w(TAG, "Listening for commercials stopped", e)
        }
    }

    /**
     * The recording as it grows. A read with nothing new waits for the next burst; the part ends
     * once the recording has moved on (or stopped) and everything written has been read, or if
     * nothing at all comes for [STALL_MS] (paused, or the stream died).
     */
    private inner class RecordingTail(private val part: Part) : MpvStreamSource {
        private val file = RandomAccessFile(part.rec, "r")
        @Volatile private var cancelled = false

        override fun read(buf: ByteArray, max: Int): Int {
            var lastData = System.currentTimeMillis()
            while (!cancelled && !stopped) {
                val n = file.read(buf, 0, max)
                if (n > 0) return n
                val now = System.currentTimeMillis()
                // mpv may still be writing the last of it just after moving on: a moment's grace.
                if (part.closed && now - lastData > CLOSE_GRACE_MS && file.filePointer >= part.rec.length()) return 0
                if (now - lastData > STALL_MS) {
                    Log.i(TAG, "Nothing new to hear for ${STALL_MS / 1000}s; listening again when it plays")
                    return 0
                }
                Thread.sleep(40)
            }
            return 0
        }

        override fun cancel() {
            cancelled = true
        }

        override fun close() {
            cancelled = true
            runCatching { file.close() }
        }
    }

    private fun discard(part: Part) {
        part.decoder?.let {
            part.decoder = null
            it.release()
        }
        part.done = true
        part.rec.delete()
        part.pcm.delete()
    }

    private fun decoderOptions(pcm: File) = mapOf(
        "ao" to "pcm",
        "ao-pcm-file" to pcm.absolutePath,
        "ao-pcm-waveheader" to "no",
        "audio-format" to "float",
        "audio-samplerate" to Olaf.SAMPLE_RATE.toString(),
        "audio-channels" to "mono",
        "audio-pitch-correction" to "no",
        "replaygain" to "no",
        "volume" to "100",
        "mute" to "no",
        "sid" to "no",
        "cache" to "no",
        // The recording is MPEG-TS; there's no file name to tell from, and it can't be rewound to probe.
        "demuxer-lavf-format" to "mpegts",
        "demuxer-readahead-secs" to "1",
    )

    private companion object {
        const val TAG = "Commercials"
        const val FPS = Olaf.FRAMES_PER_SECOND.toDouble()
        const val PART_MS = 8 * 60_000L
        const val KEEP_PARTS = 4
        const val MIN_RECORDING_BYTES = 128 * 1024L
        const val BRIDGE_S = 2.5
        const val TAIL_PROTOCOL = "livetail"
        const val STALL_MS = 30_000L
        const val CLOSE_GRACE_MS = 1_000L
        const val SAVE_EVERY_MS = 2 * 60_000L
    }
}
