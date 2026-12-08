package com.logan.shieldmedia.iptv.ads

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Two hashes match when everything but their time span is equal, and the spans are this close. */
internal const val HASH_TIME_TOLERANCE = 1

private const val GOLDEN = -0x61c8864680b583ebL
private const val TIME_MASK = (1L shl Olaf.HASH_TIME_BITS) - 1

/**
 * Keeps about half of all fingerprints, chosen by everything but their time span so that hashes
 * which would match are kept or dropped together: plenty to recognise a commercial, half the memory.
 */
internal fun keepFingerprint(hash: Long): Boolean = ((hash ushr Olaf.HASH_TIME_BITS) * GOLDEN) >= 0

/** Gets two numbers per match (no boxing): time and channel, or ad id and time. */
internal fun interface MatchVisitor {
    fun visit(a: Int, b: Int)
}

/** The range of hashes that match [hash]: same frequencies and shape, time span ± the tolerance. */
internal fun matchRange(hash: Long): LongRange {
    val base = hash and TIME_MASK.inv()
    val time = hash and TIME_MASK
    return (base + maxOf(0L, time - HASH_TIME_TOLERANCE))..(base + minOf(TIME_MASK, time + HASH_TIME_TOLERANCE))
}

/**
 * Everything heard lately: a ring of fingerprints (hash, time on the detector's clock, channel),
 * newest overwriting oldest, with a hash table on top. Table chains point at sequence numbers
 * rather than slots, so an overwritten entry simply ends its chain.
 */
internal class RecentIndex(private val capacityBits: Int) {
    private val capacity = 1 shl capacityBits
    private val mask = capacity - 1
    private val hashes = LongArray(capacity)
    private val times = IntArray(capacity)
    private val tags = IntArray(capacity)
    private val next = IntArray(capacity)
    private val heads = IntArray(capacity) { -1 }
    private var count = 0

    val size get() = minOf(count, capacity)

    private fun bucket(hash: Long): Int = (((hash ushr Olaf.HASH_TIME_BITS) * GOLDEN) ushr (64 - capacityBits)).toInt()

    fun clear() {
        heads.fill(-1)
        count = 0
    }

    fun add(hash: Long, time: Int, tag: Int) {
        if (count == Int.MAX_VALUE) clear()
        val seq = count
        val slot = seq and mask
        val b = bucket(hash)
        hashes[slot] = hash
        times[slot] = time
        tags[slot] = tag
        next[slot] = heads[b]
        heads[b] = seq
        count++
    }

    /**
     * Calls [visit] with the time and channel of each stored match for [hash] heard before
     * [before], newest first, and gives up (returning false) past [limit] of them: a hash that
     * common says nothing.
     */
    fun forEachMatch(hash: Long, before: Int, limit: Int, visit: MatchVisitor): Boolean {
        val range = matchRange(hash)
        val oldest = count - capacity
        var s = heads[bucket(hash)]
        var n = 0
        while (s >= 0 && s >= oldest) {
            val slot = s and mask
            if (hashes[slot] in range && times[slot] < before) {
                if (++n > limit) return false
                visit.visit(times[slot], tags[slot])
            }
            s = next[slot]
        }
        return true
    }

    /** The fingerprints of [tag] heard between [from] and [to] (inclusive), oldest first. */
    fun collect(from: Int, to: Int, tag: Int): Pair<LongArray, IntArray> {
        val outHashes = ArrayList<Long>()
        val outTimes = ArrayList<Int>()
        val oldest = maxOf(0, count - capacity)
        var s = count - 1
        // Fingerprints arrive nearly in time order; a few seconds of slack covers the rest.
        while (s >= oldest) {
            val slot = s and mask
            val t = times[slot]
            if (t < from - 5 * Olaf.FRAMES_PER_SECOND) break
            if (t in from..to && tags[slot] == tag) {
                outHashes.add(hashes[slot])
                outTimes.add(t)
            }
            s--
        }
        val order = outTimes.indices.sortedBy { outTimes[it] }
        return LongArray(order.size) { outHashes[order[it]] } to IntArray(order.size) { outTimes[order[it]] }
    }

    fun save(file: File, clock: Int) {
        writeAtomically(file) { out ->
            out.writeInt(RECENT_MAGIC)
            out.writeInt(clock)
            val oldest = maxOf(0, count - capacity)
            out.writeInt(count - oldest)
            for (s in oldest until count) {
                val slot = s and mask
                out.writeLong(hashes[slot])
                out.writeInt(times[slot])
                out.writeInt(tags[slot])
            }
        }
    }

    /** Loads what [save] wrote; returns the saved clock, or null if there was nothing usable. */
    fun load(file: File): Int? {
        if (!file.exists()) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { input ->
                if (input.readInt() != RECENT_MAGIC) return null
                val clock = input.readInt()
                val n = input.readInt()
                clear()
                repeat(n) { add(input.readLong(), input.readInt(), input.readInt()) }
                clock
            }
        }.getOrNull()
    }

    private companion object {
        const val RECENT_MAGIC = 0x50524543 // "PREC"
    }
}

/** A commercial learned from hearing it more than once. Times are 8 ms frames from its start. */
internal class KnownAd(
    val id: Int,
    val hashes: LongArray,
    val times: IntArray,
    /** Length in frames. */
    val length: Int,
    var seen: Int,
    var lastSeen: Long,
    val channels: MutableSet<Int>,
    /** Heard right next to another repeat at least once: part of a break. */
    var inBreak: Boolean,
    /** The viewer said it isn't a commercial: never covered. */
    var blocked: Boolean,
) {
    /** Sure enough to hide the picture for. */
    val coverable get() = !blocked && (inBreak || channels.size >= 2 || seen >= 3)
}

/**
 * The commercials learned so far, saved between runs, with a sorted index for matching: each
 * fingerprint packed into one Long (hash · ad id · time), so a lookup is a binary search.
 */
internal class AdLibrary(private val file: File?, private val maxFingerprints: Int) {
    val ads = HashMap<Int, KnownAd>()
    private var index = LongArray(0)
    var dirty = false
        private set

    val fingerprintCount get() = index.size

    fun load() {
        val f = file ?: return
        if (!f.exists()) return
        runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(f), 1 shl 16)).use { input ->
                if (input.readInt() != LIBRARY_MAGIC || input.readInt() != LIBRARY_VERSION) return
                repeat(input.readInt()) {
                    val id = input.readInt()
                    val length = input.readInt()
                    val seen = input.readInt()
                    val lastSeen = input.readLong()
                    val flags = input.readInt()
                    val channels = HashSet<Int>().apply { repeat(input.readInt()) { add(input.readInt()) } }
                    val n = input.readInt()
                    val hashes = LongArray(n)
                    val times = IntArray(n)
                    for (i in 0 until n) {
                        hashes[i] = input.readLong()
                        times[i] = input.readShort().toInt() and 0xFFFF
                    }
                    ads[id] = KnownAd(id, hashes, times, length, seen, lastSeen, channels, flags and 1 != 0, flags and 2 != 0)
                }
            }
        }.onFailure { ads.clear() }
        rebuild()
    }

    fun save() {
        val f = file ?: return
        writeAtomically(f) { out ->
            out.writeInt(LIBRARY_MAGIC)
            out.writeInt(LIBRARY_VERSION)
            out.writeInt(ads.size)
            for (ad in ads.values) {
                out.writeInt(ad.id)
                out.writeInt(ad.length)
                out.writeInt(ad.seen)
                out.writeLong(ad.lastSeen)
                out.writeInt((if (ad.inBreak) 1 else 0) or (if (ad.blocked) 2 else 0))
                out.writeInt(ad.channels.size)
                ad.channels.forEach { out.writeInt(it) }
                out.writeInt(ad.hashes.size)
                for (i in ad.hashes.indices) {
                    out.writeLong(ad.hashes[i])
                    out.writeShort(ad.times[i])
                }
            }
        }
        dirty = false
    }

    fun markDirty() {
        dirty = true
    }

    /** A free id, or null when every id is taken. */
    fun newId(except: Set<Int> = emptySet()): Int? = (1 until MAX_ADS).firstOrNull { it !in ads && it !in except }

    fun add(ad: KnownAd) {
        ads[ad.id] = ad
        evictIfFull()
        rebuild()
        dirty = true
    }

    fun replace(remove: KnownAd, with: List<KnownAd>) {
        ads.remove(remove.id)
        with.forEach { ads[it.id] = it }
        rebuild()
        dirty = true
    }

    /** Over the limit, the ones not heard for longest go first. */
    private fun evictIfFull() {
        var total = ads.values.sumOf { it.hashes.size }
        if (total <= maxFingerprints) return
        for (ad in ads.values.sortedBy { it.lastSeen }) {
            if (total <= maxFingerprints * 9L / 10) break
            ads.remove(ad.id)
            total -= ad.hashes.size
        }
    }

    private fun rebuild() {
        val packed = LongArray(ads.values.sumOf { it.hashes.size })
        var i = 0
        for (ad in ads.values) {
            for (k in ad.hashes.indices) {
                packed[i++] = (ad.hashes[k] shl 29) or (ad.id.toLong() shl 14) or ad.times[k].toLong()
            }
        }
        packed.sort()
        index = packed
    }

    /** Calls [visit] with the ad id and time of each indexed match for [hash]; false past [limit]. */
    fun forEachMatch(hash: Long, limit: Int, visit: MatchVisitor): Boolean {
        val range = matchRange(hash)
        val idx = index
        val hi = (range.last shl 29) or ((1L shl 29) - 1)
        var i = lowerBound(idx, range.first shl 29)
        var n = 0
        while (i < idx.size && idx[i] <= hi) {
            if (++n > limit) return false
            val v = idx[i]
            visit.visit(((v ushr 14) and 0x7FFF).toInt(), (v and 0x3FFF).toInt())
            i++
        }
        return true
    }

    private fun lowerBound(a: LongArray, key: Long): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (a[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        /** Ad ids fit in 15 bits of the packed index, times (frames) in 14: 131 s. */
        const val MAX_ADS = 1 shl 15
        const val MAX_TIME = (1 shl 14) - 1
        private const val LIBRARY_MAGIC = 0x5052414C // "PRAL"
        private const val LIBRARY_VERSION = 1
    }
}

/** Writes through a temporary file, so a crash mid-save never leaves half a file behind. */
internal fun writeAtomically(file: File, write: (DataOutputStream) -> Unit) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use(write)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
