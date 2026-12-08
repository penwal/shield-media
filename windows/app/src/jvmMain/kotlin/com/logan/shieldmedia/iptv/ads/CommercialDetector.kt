package com.logan.shieldmedia.iptv.ads

import java.io.File

/** A stretch to hide, on the detector's clock (8 ms frames; see [CommercialDetector.clock]). */
class CoverSpan(val adId: Int, val start: Int, val end: Int)

/**
 * Finds commercials in live TV by their sound, Olaf-style, and learns them by itself: nobody
 * publishes a list of commercials, but a commercial is the same 15, 30 or 60 seconds of audio
 * aired over and over, which a show almost never is.
 *
 * - Everything heard goes into a rolling memory of fingerprints (a few hours' worth, kept
 *   between runs).
 * - When a stretch of 8 to 125 seconds lines up exactly with something heard at least a minute
 *   earlier, it's learned as a commercial (anything longer is a rerun, not a commercial).
 * - Learned commercials are matched against the live audio; once a commercial is trusted (heard
 *   next to another repeat, on two channels, or three times) a match hides the picture until it
 *   ends. A commercial that turns out to be two glued together is split when only part repeats.
 * - The viewer can say "not a commercial", and that one is never hidden again.
 *
 * Time is one clock for everything ([clock], 8 ms frames), counting audio fed in, with a gap
 * at each [startSegment]. The caller maps it onto the player's position.
 *
 * Thread-safe: audio comes in on one thread while the UI reads [coverSpans].
 */
class CommercialDetector(
    libraryFile: File?,
    private val recentFile: File?,
    recentCapacityBits: Int,
    maxLibraryFingerprints: Int,
    private val log: (String) -> Unit,
) {
    private val recent = RecentIndex(recentCapacityBits)
    private val library = AdLibrary(libraryFile, maxLibraryFingerprints)
    private val fingerprinter = OlafFingerprinter(::onFingerprint)
    private var loaded = false

    private var segmentBase = 0
    private var segmentSamples = 0L
    private var channelTag = 0
    private var newest = 0
    private var lastHousekeeping = 0
    private var keptThisSegment = 0L

    private val live = HashMap<Long, LiveMatch>()
    private val runs = HashMap<Long, Run>()
    private val spans = ArrayList<MutableSpan>()
    private val heard = ArrayList<Heard>()
    private val hitTimes = IntArray(RECENT_HIT_LIMIT)
    private val hitTags = IntArray(RECENT_HIT_LIMIT)

    /** Now, on the detector's clock: the end of the audio fed in so far. */
    val clock: Int
        @Synchronized get() = segmentBase + (segmentSamples / Olaf.STEP_SIZE).toInt()

    /**
     * New audio starts (another channel, or the same one after a gap): returns where it starts
     * on [clock]. [channelKey] tells channels apart.
     */
    @Synchronized
    fun startSegment(channelKey: String): Int {
        ensureLoaded()
        live.clear()
        fingerprinter.reset()
        segmentBase = clock + SEGMENT_GAP
        segmentSamples = 0
        channelTag = channelKey.hashCode()
        keptThisSegment = 0
        housekeeping(force = true)
        return segmentBase
    }

    /** 16 kHz mono samples, continuing the current segment. */
    @Synchronized
    fun feed(samples: FloatArray, offset: Int, length: Int) {
        fingerprinter.feed(samples, offset, length)
        segmentSamples += length
        housekeeping(force = false)
    }

    /** What to hide that ends at or after [from]. */
    @Synchronized
    fun coverSpans(from: Int): List<CoverSpan> =
        spans.filter { it.end >= from }.map { CoverSpan(it.adId, it.start, it.end) }

    /** The viewer says these weren't commercials: never hide them again. */
    @Synchronized
    fun notCommercial(adIds: Collection<Int>) {
        for (id in adIds) {
            val ad = library.ads[id] ?: continue
            ad.blocked = true
            log("Commercial #$id marked as not a commercial")
        }
        spans.removeAll { it.adId in adIds }
        library.markDirty()
    }

    /** Saves what's been learned; [withRecent] also saves the rolling memory (bigger, slower). */
    @Synchronized
    fun save(withRecent: Boolean) {
        if (!loaded) return
        runCatching { if (library.dirty) library.save() }.onFailure { log("Couldn't save commercials: $it") }
        val recentTo = recentFile
        if (withRecent && recentTo != null) {
            runCatching { recent.save(recentTo, clock) }.onFailure { log("Couldn't save recent audio: $it") }
        }
    }

    @Synchronized
    fun describe(): String {
        ensureLoaded()
        val ads = library.ads.values
        return "${ads.size} commercials learned (${ads.count { it.coverable }} trusted, ${ads.count { it.blocked }} not commercials), " +
            "${recent.size} recent fingerprints"
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        library.load()
        recentFile?.let { f -> recent.load(f)?.let { saved -> segmentBase = saved + SEGMENT_GAP } }
        log("Commercial detection ready: ${describe()}")
    }

    // ---- Fingerprints ----

    private fun onFingerprint(hash: Long, t1: Int) {
        if (!keepFingerprint(hash)) return
        val q = segmentBase + t1
        if (q > newest) newest = q
        keptThisSegment++
        matchKnown(hash, q)
        findRepeats(hash, q)
        recent.add(hash, q, channelTag)
    }

    /** Against the learned commercials: each hit votes for (commercial, where it would have started). */
    private fun matchKnown(hash: Long, q: Int) {
        library.forEachMatch(hash, LIBRARY_HIT_LIMIT) { id, t ->
            val start = q - t
            val m = liveMatch(id, start)
            m.hits++
            m.lastQ = q
            if (t < m.minR) m.minR = t
            if (t > m.maxR) m.maxR = t
            if (!m.reported && m.hits >= LIVE_MIN_HITS) onAiring(m)
            if (m.reported) updateSpan(m)
        }
    }

    private fun liveMatch(id: Int, start: Int): LiveMatch {
        val b = start shr DELTA_SHIFT
        fun key(bucket: Int) = (id.toLong() shl 32) or (bucket.toLong() and 0xFFFFFFFFL)
        return live[key(b)] ?: live[key(b - 1)] ?: live[key(b + 1)]
            ?: LiveMatch(id, start, newest).also { live[key(b)] = it }
    }

    private fun onAiring(m: LiveMatch) {
        val ad = library.ads[m.id] ?: return
        m.reported = true
        ad.seen++
        ad.lastSeen = System.currentTimeMillis()
        ad.channels.add(channelTag)
        library.markDirty()
        addHeard(Heard(m.start, m.start + ad.length, ad.id, known = true))
        log(
            "Commercial #${ad.id} on again (${ad.length / Olaf.FRAMES_PER_SECOND}s, heard ${ad.seen} times)" +
                if (ad.coverable) "" else ", not trusted yet",
        )
    }

    /** Hides from the commercial's start until it ends: when its last stretch matches, or soon after matching stops. */
    private fun updateSpan(m: LiveMatch) {
        val ad = library.ads[m.id] ?: return
        if (!ad.coverable) return
        val predictedEnd = m.start + ad.length
        val end = if (predictedEnd - m.lastQ <= 3 * FPS) predictedEnd + FPS * 4 / 10 else m.lastQ + 2 * FPS
        val span = m.span ?: MutableSpan(ad.id, m.start - FPS / 4, end).also {
            m.span = it
            spans.add(it)
        }
        span.end = end
    }

    /** Against everything heard before: a run of hits at one time offset is a repeat. */
    private fun findRepeats(hash: Long, q: Int) {
        var n = 0
        val ok = recent.forEachMatch(hash, q - MIN_REPEAT_GAP, RECENT_HIT_LIMIT) { t, tag ->
            hitTimes[n] = t
            hitTags[n] = tag
            n++
        }
        if (!ok) return
        for (i in 0 until n) {
            val delta = q - hitTimes[i]
            val b = delta shr DELTA_SHIFT
            val run = runs[b.toLong()] ?: runs[(b - 1).toLong()] ?: runs[(b + 1).toLong()]
                ?: Run(q, channelTag, hitTags[i]).also { runs[b.toLong()] = it }
            run.hits++
            run.lastQ = q
        }
    }

    // ---- Every half second ----

    private fun housekeeping(force: Boolean) {
        val now = maxOf(newest, clock - 2 * FPS)
        if (!force && now - lastHousekeeping < FPS / 2) return
        lastHousekeeping = now

        live.values.removeAll { m ->
            (m.lastQ < now - LIVE_TIMEOUT).also { done -> if (done) finishAiring(m) }
        }
        val finished = runs.values.filter { it.lastQ < now - RUN_TIMEOUT }
        runs.values.removeAll { it.lastQ < now - RUN_TIMEOUT }
        finished.forEach(::finishRun)
        spans.removeAll { it.end < now - 10 * 60 * FPS }
        heard.removeAll { it.end < now - 15 * 60 * FPS }
    }

    /**
     * An airing stopped matching. If only part of a long-ish commercial matched and the rest
     * clearly didn't (we were listening the whole time), it was two things heard together
     * before: split it, and both parts are commercials next to other ones.
     */
    private fun finishAiring(m: LiveMatch) {
        if (!m.reported) return
        val ad = library.ads[m.id] ?: return
        val listenedFromStart = m.start >= segmentBase + FPS
        val head = if (listenedFromStart && m.minR >= MIN_AD) m.minR else 0
        val tail = if (ad.length - m.maxR >= MIN_AD) m.maxR else ad.length
        if (head == 0 && tail == ad.length) return
        val pieces = buildList {
            if (head > 0) add(0 to head)
            add(head to tail)
            if (tail < ad.length) add(tail to ad.length)
        }
        val taken = HashSet<Int>()
        val made = pieces.mapNotNull { (from, to) ->
            val id = if (from == head) ad.id else library.newId(except = taken) ?: return@mapNotNull null
            taken.add(id)
            piece(ad, id, from, to)
        }
        library.replace(ad, made)
        log("Commercial #${ad.id} was ${made.size} back to back; split")
    }

    private fun piece(ad: KnownAd, id: Int, from: Int, to: Int): KnownAd? {
        val keep = ad.times.indices.filter { ad.times[it] in from until to }
        if (keep.size < MIN_AD_FINGERPRINTS) return null
        return KnownAd(
            id = id,
            hashes = LongArray(keep.size) { ad.hashes[keep[it]] },
            times = IntArray(keep.size) { ad.times[keep[it]] - from },
            length = to - from,
            seen = ad.seen,
            lastSeen = ad.lastSeen,
            channels = ad.channels.toMutableSet(),
            inBreak = true,
            blocked = ad.blocked,
        )
    }

    private fun finishRun(run: Run) {
        val span = run.lastQ - run.firstQ
        if (run.hits < RUN_MIN_HITS || span < MIN_AD || span > MAX_AD) return
        if (run.hits * 10L * FPS < span * RUN_MIN_DENSITY_X10) return
        // Matching starts a moment into a commercial and stops a moment before its end: pad it.
        // What's already known (or just learned) over the same stretch is left out.
        var pieces = listOf(run.firstQ - LEARN_PAD to run.lastQ + LEARN_PAD)
        for (h in heard) {
            pieces = pieces.flatMap { (a, b) ->
                if (h.end <= a || h.start >= b) listOf(a to b) else listOf(a to h.start, h.end to b).filter { (x, y) -> y > x }
            }
        }
        for ((from, to) in pieces) {
            if (to - from < MIN_AD) continue
            val (hashes, times) = recent.collect(from, to, run.queryTag)
            if (hashes.size < MIN_AD_FINGERPRINTS) continue
            val id = library.newId() ?: return
            val ad = KnownAd(
                id = id,
                hashes = hashes,
                times = IntArray(times.size) { (times[it] - from).coerceIn(0, AdLibrary.MAX_TIME) },
                length = to - from,
                seen = 2,
                lastSeen = System.currentTimeMillis(),
                channels = mutableSetOf(run.queryTag, run.refTag),
                inBreak = false,
                blocked = false,
            )
            library.add(ad)
            log(
                "Learned commercial #$id: ${(to - from) / Olaf.FRAMES_PER_SECOND}s, ${hashes.size} fingerprints" +
                    if (run.refTag != run.queryTag) ", also on another channel" else "",
            )
            addHeard(Heard(from, to, id, known = false))
        }
    }

    /** Two repeats back to back means a commercial break: both are trusted from then on. */
    private fun addHeard(h: Heard) {
        for (o in heard) {
            if (o.adId == h.adId) continue
            val after = h.start - o.end
            val before = o.start - h.end
            if (after in -ADJACENT_OVERLAP..ADJACENT_GAP || before in -ADJACENT_OVERLAP..ADJACENT_GAP) {
                markInBreak(o.adId)
                markInBreak(h.adId)
            }
        }
        heard.add(h)
    }

    private fun markInBreak(id: Int) {
        val ad = library.ads[id] ?: return
        if (ad.inBreak) return
        ad.inBreak = true
        library.markDirty()
        log("Commercial #$id heard in a break: trusted")
    }

    private class LiveMatch(val id: Int, val start: Int, val firstQ: Int) {
        var hits = 0
        var lastQ = firstQ
        var minR = Int.MAX_VALUE
        var maxR = Int.MIN_VALUE
        var reported = false
        var span: MutableSpan? = null
    }

    private class Run(val firstQ: Int, val queryTag: Int, val refTag: Int) {
        var hits = 0
        var lastQ = firstQ
    }

    private class MutableSpan(val adId: Int, val start: Int, var end: Int)

    private class Heard(val start: Int, val end: Int, val adId: Int, val known: Boolean)

    private companion object {
        const val FPS = Olaf.FRAMES_PER_SECOND
        /** Time offsets are compared in buckets of 4 frames (32 ms), give or take one. */
        const val DELTA_SHIFT = 2
        const val MIN_AD = 8 * FPS
        const val MAX_AD = 125 * FPS
        const val MIN_AD_FINGERPRINTS = 30
        const val LIVE_MIN_HITS = 6
        const val LIVE_TIMEOUT = 3 * FPS
        const val RUN_MIN_HITS = 15
        /** Hits per second over a repeat, times ten. */
        const val RUN_MIN_DENSITY_X10 = 6
        const val RUN_TIMEOUT = 4 * FPS
        const val LEARN_PAD = FPS / 2
        /** A repeat must be of something at least this old (not the audio matching itself). */
        const val MIN_REPEAT_GAP = 60 * FPS
        const val SEGMENT_GAP = 10 * FPS
        const val ADJACENT_GAP = 3 * FPS
        const val ADJACENT_OVERLAP = 2 * FPS
        const val LIBRARY_HIT_LIMIT = 200
        const val RECENT_HIT_LIMIT = 100
    }
}
