package com.logan.shieldmedia.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pause and rewind for live TV. The player can't seek in a live MPEG-TS stream, so the channel is
 * recorded here instead: one connection to the provider (most allow only one), written to disk as
 * it arrives, and the player plays the recording ([mediaSource]): right behind the newest bytes
 * when live, or from an earlier keyframe after a rewind. Pausing just pauses the player; the
 * recording carries on. Up to [maxBytes] is kept (the oldest goes first); a new channel starts a
 * new recording.
 *
 * Times ([Point.timeMs], [liveMs]) are on the recording's own clock: milliseconds of programme
 * since tuning in, from the stream's timestamps.
 */
class LiveTimeshift(private val dir: File, private val userAgent: String, private val maxBytes: Long) {

    /** A place playback can start from: a keyframe (or a frame, if the stream marks none). */
    data class Point(val offset: Long, val timeMs: Long)

    init {
        dir.deleteRecursively()
        dir.mkdirs()
    }

    private val ids = AtomicInteger()
    @Volatile private var recording: Recording? = null

    /** Starts recording [url] (a new channel), dropping the previous recording. */
    fun start(url: String) {
        recording?.stop()
        recording = Recording(ids.incrementAndGet(), url).also { it.start() }
    }

    fun stop() {
        recording?.stop()
        recording = null
    }

    /** Programme recorded so far, up to the newest frame (ms on the recording's clock). */
    val liveMs: Long get() = recording?.liveMs ?: 0L

    /** The connection gave up for good (the channel's offline). */
    val failed: Boolean get() = recording?.failed == true

    /** Where to play from to be [behindMs] behind live; null before anything's arrived. */
    fun pointBehindLive(behindMs: Long): Point? = recording?.pointAtOrBefore(liveMs - behindMs)

    /** The latest place to start from at or before [timeMs] (the earliest kept, if before that). */
    fun pointAt(timeMs: Long): Point? = recording?.pointAtOrBefore(timeMs)

    /** Where the recording carries on after a reconnect that came after [offset], if one has. */
    fun nextRunAfter(offset: Long): Point? = recording?.nextRunAfter(offset)

    /** The start of the recording: what plays right after tuning in. */
    fun startPoint(): Point = Point(0, 0)

    /** The recording from [point] on, for the player. */
    fun mediaSource(point: Point): MediaSource {
        val id = recording?.id ?: 0
        // ".ts" so the player goes straight to the MPEG-TS reader.
        val item = MediaItem.Builder().setUri("timeshift://$id/live.ts?at=${point.offset}").build()
        return ProgressiveMediaSource.Factory({ Reader() }, DefaultExtractorsFactory()).createMediaSource(item)
    }

    /** One continuous connection's worth of the recording; a reconnect starts the next. */
    private class Run(val start: Long) {
        @Volatile var end = Long.MAX_VALUE
        /** The latest PAT and PMT, put in front of a read that starts mid-run. */
        @Volatile var pat: ByteArray? = null
        @Volatile var pmt: ByteArray? = null
    }

    private inner class Recording(val id: Int, private val url: String) {
        @Volatile var written = 0L
            private set
        @Volatile var first = 0L
            private set
        @Volatile var liveMs = 0L
            private set
        @Volatile var failed = false
            private set
        @Volatile private var stopped = false
        private val folder = File(dir, id.toString()).apply { mkdirs() }
        private val points = ArrayList<Point>()
        private val runs = ArrayList<Run>()
        private var thread: Thread? = null
        private var out: RandomAccessFile? = null
        private var outChunk = -1L
        private var connection: DataSource? = null

        private val indexer = TsIndexer()

        fun start() {
            thread = Thread(::recordLoop, "live-timeshift-$id").apply {
                isDaemon = true
                start()
            }
        }

        fun stop() {
            stopped = true
            runCatching { connection?.close() }
            thread?.interrupt()
            Thread({
                thread?.join(3_000)
                folder.deleteRecursively()
            }, "live-timeshift-cleanup").apply { isDaemon = true }.start()
        }

        fun chunkFile(n: Long) = File(folder, "$n.ts")

        @Synchronized
        fun pointAtOrBefore(timeMs: Long): Point? =
            points.lastOrNull { it.timeMs <= timeMs } ?: points.firstOrNull()

        @Synchronized
        fun runAt(offset: Long): Run? = runs.lastOrNull { it.start <= offset }

        @Synchronized
        fun nextRunAfter(offset: Long): Point? {
            val run = runs.firstOrNull { it.start > offset } ?: return null
            return points.firstOrNull { it.offset >= run.start } ?: Point(run.start, liveMs)
        }

        private fun recordLoop() {
            var attempt = 0
            val buffer = ByteArray(188 * 1024)
            var carry = 0
            while (!stopped) {
                val source = DefaultHttpDataSource.Factory()
                    .setUserAgent(userAgent)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15_000)
                    .setReadTimeoutMs(8_000)
                    .createDataSource()
                connection = source
                var run: Run? = null
                try {
                    source.open(DataSpec(Uri.parse(url)))
                    run = Run(written).also { synchronized(this) { runs += it } }
                    carry = 0
                    while (!stopped) {
                        val n = source.read(buffer, carry, buffer.size - carry)
                        if (n == C.RESULT_END_OF_INPUT) break
                        attempt = 0
                        carry = consume(run, buffer, carry + n)
                    }
                } catch (e: IOException) {
                    if (!stopped) Log.w(TAG, "Live stream connection dropped: ${e.message}")
                } catch (e: Exception) {
                    if (!stopped) Log.w(TAG, "Recording stopped", e)
                } finally {
                    runCatching { source.close() }
                    run?.end = written
                }
                if (stopped) break
                attempt++
                if (attempt > MAX_ATTEMPTS) {
                    failed = true
                    break
                }
                try {
                    Thread.sleep(minOf(1_000L * attempt, 4_000L))
                } catch (_: InterruptedException) {
                    break
                }
            }
            runCatching { out?.close() }
        }

        /**
         * Writes the whole 188-byte packets in [buf] (up to [length]) and indexes them; returns how
         * many bytes of a partial packet are left at the start of [buf] for the next read.
         */
        private fun consume(run: Run, buf: ByteArray, length: Int): Int {
            val (start, end) = indexer.scan(buf, length, written)
            indexer.pat?.let { run.pat = it }
            indexer.pmt?.let { run.pmt = it }
            if (indexer.found.isNotEmpty()) synchronized(this) { indexer.found.forEach { points += it } }
            liveMs = indexer.clockMs
            if (end > start) write(buf, start, end - start)
            val keep = if (end > start) end else start
            val left = length - keep
            System.arraycopy(buf, keep, buf, 0, left)
            return left
        }

        private fun write(buf: ByteArray, from: Int, length: Int) {
            var pos = from
            var left = length
            while (left > 0) {
                val chunk = written / CHUNK_BYTES
                if (chunk != outChunk) {
                    runCatching { out?.close() }
                    out = RandomAccessFile(chunkFile(chunk), "rw")
                    outChunk = chunk
                }
                val n = minOf(left.toLong(), CHUNK_BYTES - written % CHUNK_BYTES).toInt()
                out!!.write(buf, pos, n)
                pos += n
                left -= n
                written += n
            }
            prune()
        }

        /** Keeps the recording under [maxBytes]: the oldest chunk goes. */
        private fun prune() {
            while (written - first > maxBytes) {
                val chunk = first / CHUNK_BYTES
                val next = (chunk + 1) * CHUNK_BYTES
                synchronized(this) {
                    first = next
                    points.removeAll { it.offset < next }
                }
                // A reader still on it keeps its open file until it's done.
                chunkFile(chunk).delete()
            }
        }
    }

    /** Plays the recording, waiting at the end for more as it comes in (it's live). */
    private inner class Reader : DataSource {
        private var uri: Uri? = null
        private var rec: Recording? = null
        private var run: Run? = null
        private var position = 0L
        private var header = ByteArray(0)
        private var headerPos = 0
        private var file: RandomAccessFile? = null
        private var fileChunk = -1L
        @Volatile private var closed = false

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            val r = recording?.takeIf { it.id.toString() == dataSpec.uri.host } ?: throw IOException("That recording has ended")
            rec = r
            position = (dataSpec.uri.getQueryParameter("at")?.toLongOrNull() ?: 0L) + dataSpec.position
            if (position < r.first) throw IOException("That part of the recording is gone")
            run = r.runAt(position)
            // Mid-stream: the programme tables first, so the player knows what it's reading.
            val pat = run?.pat
            val pmt = run?.pmt
            header = if (position > (run?.start ?: 0) && pat != null && pmt != null) pat + pmt else ByteArray(0)
            headerPos = 0
            closed = false
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (headerPos < header.size) {
                val n = minOf(length, header.size - headerPos)
                System.arraycopy(header, headerPos, buffer, offset, n)
                headerPos += n
                return n
            }
            val r = rec ?: return C.RESULT_END_OF_INPUT
            var waitedSince = 0L
            while (!closed) {
                if (position < r.first) throw IOException("Fell behind the recording")
                // Opened before the first bytes came in: which connection's part this is.
                if (run == null) run = r.runAt(position)
                val runEnd = run?.end ?: Long.MAX_VALUE
                val available = minOf(r.written, runEnd) - position
                if (available > 0) {
                    val chunk = position / CHUNK_BYTES
                    if (chunk != fileChunk) {
                        runCatching { file?.close() }
                        file = RandomAccessFile(r.chunkFile(chunk), "r")
                        fileChunk = chunk
                    }
                    val n = minOf(length.toLong(), available, CHUNK_BYTES - position % CHUNK_BYTES).toInt()
                    val f = file!!
                    f.seek(position % CHUNK_BYTES)
                    val got = f.read(buffer, offset, n)
                    if (got > 0) {
                        position += got
                        return got
                    }
                }
                // This connection's part is over (a reconnect carries on in the next), or it's all gone.
                if (position >= runEnd || r.failed || recording !== r) return C.RESULT_END_OF_INPUT
                if (waitedSince == 0L) waitedSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - waitedSince > STALL_MS) throw IOException("Nothing new from the channel")
                try {
                    Thread.sleep(15)
                } catch (e: InterruptedException) {
                    throw InterruptedIOException()
                }
            }
            return C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = uri

        override fun close() {
            closed = true
            runCatching { file?.close() }
            file = null
            fileChunk = -1
        }
    }

    private companion object {
        const val TAG = "LiveTimeshift"
        const val CHUNK_BYTES = 32L * 1024 * 1024
        const val MAX_ATTEMPTS = 6
        const val STALL_MS = 15_000L
    }
}

/**
 * Reads MPEG-TS as it's recorded: lines up the 188-byte packets, keeps the latest programme
 * tables (PAT/PMT), and finds places to start playback (keyframes, about one a second) with their
 * times. Plain Kotlin, so it can be tested off the device.
 */
internal class TsIndexer {
    /** The latest PAT and PMT packets. */
    var pat: ByteArray? = null
        private set
    var pmt: ByteArray? = null
        private set

    /** Programme time of the newest frame (ms since the first). */
    val clockMs: Long get() = clock.toLong()

    /** Places to start found by the last [scan]. */
    val found = ArrayList<LiveTimeshift.Point>()

    private var pmtPid = -1
    private var indexPid = -1
    private var indexIsVideo = false
    private var maxPts = -1L
    private var clock = 0.0
    private var lastPointMs = -1_000_000L
    private var lastRaiMs = -1_000_000L

    /**
     * Reads the whole packets in [buf] up to [length]. Returns where they start and end in [buf];
     * the first will be written at stream offset [offset]. Bytes before the start aren't packets
     * (skipped); bytes from the end on are a partial packet, to be completed by the next read.
     */
    fun scan(buf: ByteArray, length: Int, offset: Long): Pair<Int, Int> {
        found.clear()
        var start = 0
        // Line up on packet boundaries (at the start, or after garbage).
        while (start + 188 < length && !(buf[start] == SYNC && buf[start + 188] == SYNC)) start++
        if (start + 188 > length) return start to start
        var p = start
        while (p + 188 <= length && buf[p] == SYNC) {
            packet(buf, p, offset + (p - start))
            p += 188
        }
        return start to p
    }

    private fun packet(b: ByteArray, p: Int, offset: Long) {
        val pid = ((b[p + 1].toInt() and 0x1F) shl 8) or (b[p + 2].toInt() and 0xFF)
        val unitStart = b[p + 1].toInt() and 0x40 != 0
        val afc = (b[p + 3].toInt() shr 4) and 3
        var payload = p + 4
        var randomAccess = false
        if (afc and 2 != 0) {
            val afLen = b[p + 4].toInt() and 0xFF
            if (afLen > 0) randomAccess = b[p + 5].toInt() and 0x40 != 0
            payload += 1 + afLen
        }
        if (afc and 1 == 0 || payload >= p + 188) return
        when {
            pid == 0 && unitStart -> {
                pat = b.copyOfRange(p, p + 188)
                val s = payload + 1 + (b[payload].toInt() and 0xFF)
                if (s + 12 <= p + 188) {
                    val sectionLength = ((b[s + 1].toInt() and 0x0F) shl 8) or (b[s + 2].toInt() and 0xFF)
                    var i = s + 8
                    while (i + 4 <= minOf(s + 3 + sectionLength - 4, p + 188)) {
                        val program = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
                        if (program != 0) {
                            pmtPid = ((b[i + 2].toInt() and 0x1F) shl 8) or (b[i + 3].toInt() and 0xFF)
                            break
                        }
                        i += 4
                    }
                }
            }
            pid == pmtPid && unitStart -> {
                pmt = b.copyOfRange(p, p + 188)
                parsePmt(b, payload + 1 + (b[payload].toInt() and 0xFF), p + 188)
            }
            pid == indexPid && unitStart -> {
                if (randomAccess) lastRaiMs = clock.toLong()
                pts(b, payload, p + 188)?.let(::advanceClock)
                val now = clock.toLong()
                // Keyframes where the stream marks them (some channels only every 8-10 s); any
                // frame if it stops marking them.
                val marked = !indexIsVideo || randomAccess || now - lastRaiMs > 12_000
                if (marked && now - lastPointMs >= POINT_EVERY_MS) {
                    lastPointMs = now
                    found += LiveTimeshift.Point(offset, now)
                }
            }
        }
    }

    private fun parsePmt(b: ByteArray, s: Int, limit: Int) {
        if (s + 12 > limit) return
        val sectionLength = ((b[s + 1].toInt() and 0x0F) shl 8) or (b[s + 2].toInt() and 0xFF)
        val infoLength = ((b[s + 10].toInt() and 0x0F) shl 8) or (b[s + 11].toInt() and 0xFF)
        var i = s + 12 + infoLength
        val end = minOf(s + 3 + sectionLength - 4, limit)
        var video = -1
        var audio = -1
        while (i + 5 <= end) {
            val type = b[i].toInt() and 0xFF
            val pid = ((b[i + 1].toInt() and 0x1F) shl 8) or (b[i + 2].toInt() and 0xFF)
            val esInfo = ((b[i + 3].toInt() and 0x0F) shl 8) or (b[i + 4].toInt() and 0xFF)
            if (video < 0 && type in VIDEO_TYPES) video = pid
            if (audio < 0 && type in AUDIO_TYPES) audio = pid
            i += 5 + esInfo
        }
        val pid = if (video >= 0) video else audio
        if (pid >= 0 && pid != indexPid) {
            indexPid = pid
            indexIsVideo = video >= 0
        }
    }

    /** The PES header's presentation time (90 kHz), if it has one. */
    private fun pts(b: ByteArray, s: Int, limit: Int): Long? {
        if (s + 14 > limit) return null
        if (b[s].toInt() != 0 || b[s + 1].toInt() != 0 || b[s + 2].toInt() != 1) return null
        if (b[s + 7].toInt() and 0x80 == 0) return null
        val p = s + 9
        return ((b[p].toLong() and 0x0E) shl 29) or
            ((b[p + 1].toLong() and 0xFF) shl 22) or
            ((b[p + 2].toLong() and 0xFE) shl 14) or
            ((b[p + 3].toLong() and 0xFF) shl 7) or
            ((b[p + 4].toLong() and 0xFE) shr 1)
    }

    /**
     * Moves the clock on with the newest timestamp. Frames can come slightly out of order
     * (B-frames), so only a newer time counts; a jump of more than a few seconds either way (a
     * reconnect, the stream restarting) carries on from where the clock was.
     */
    private fun advanceClock(pts: Long) {
        if (maxPts < 0) {
            maxPts = pts
            return
        }
        var d = (pts - maxPts) and PTS_MASK
        if (d > PTS_MASK / 2) d -= PTS_MASK + 1
        when {
            d in 1 until JUMP_90K -> {
                clock += d / 90.0
                maxPts = pts
            }
            d <= 0 && d > -JUMP_90K -> Unit
            else -> maxPts = pts
        }
    }

    private companion object {
        const val SYNC = 0x47.toByte()
        const val POINT_EVERY_MS = 1_000L
        const val PTS_MASK = (1L shl 33) - 1
        const val JUMP_90K = 5L * 90_000
        val VIDEO_TYPES = setOf(0x01, 0x02, 0x10, 0x1B, 0x24, 0x42, 0xD1, 0xEA)
        val AUDIO_TYPES = setOf(0x03, 0x04, 0x0F, 0x11, 0x81, 0x82, 0x87)
    }
}
