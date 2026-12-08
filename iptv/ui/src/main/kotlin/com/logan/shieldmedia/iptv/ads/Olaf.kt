// Audio fingerprinting ported to Kotlin from Olaf (Overly Lightweight Acoustic Fingerprinting),
// Copyright (C) 2019-2025 Joren Six, https://github.com/JorenSix/Olaf
//
// This file is a derivative of Olaf and, like Olaf, is free software: you can redistribute it
// and/or modify it under the terms of the GNU Affero General Public License as published by the
// Free Software Foundation, either version 3 of the License, or (at your option) any later
// version. It is distributed WITHOUT ANY WARRANTY; see <https://www.gnu.org/licenses/>.
//
// Ported: olaf_config.c (defaults), olaf_ep_extractor.c, olaf_fp_extractor.c (three event points
// per fingerprint, and the hash), olaf_max_filter_perceptual_van_herk.c. The FFT is a plain
// radix-2 one in place of pffft (same unnormalised forward transform). Two of Olaf's edge cases
// are filled in rather than copied: frequency bins 82-132 and 461-511 get a real max filter value.
package com.logan.shieldmedia.iptv.ads

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Olaf's default configuration (olaf_config_default). */
internal object Olaf {
    const val SAMPLE_RATE = 16_000
    const val BLOCK_SIZE = 1024
    const val STEP_SIZE = 128
    const val HALF_BLOCK = BLOCK_SIZE / 2
    /** Fingerprint times count in steps of [STEP_SIZE] samples: 8 ms. */
    const val FRAMES_PER_SECOND = SAMPLE_RATE / STEP_SIZE

    const val MAX_EVENT_POINTS = 60
    const val EVENT_POINT_THRESHOLD = 30
    const val FILTER_SIZE_TIME = 24
    const val HALF_FILTER_SIZE_TIME = FILTER_SIZE_TIME / 2
    const val MIN_EVENT_POINT_MAGNITUDE = 0.001f
    const val MAX_EVENT_POINT_USAGES = 10
    const val MIN_FREQUENCY_BIN = 9

    const val MIN_TIME_DISTANCE = 2
    const val MAX_TIME_DISTANCE = 33
    const val MIN_FREQ_DISTANCE = 1
    const val MAX_FREQ_DISTANCE = 128
    const val MAX_FINGERPRINTS = 300

    /** olaf_fp_extractor_hash: frequency, time and shape of three event points in 34 bits. */
    fun hash(t1: Int, f1: Int, t2: Int, f2: Int, t3: Int, f3: Int): Long {
        val f1LargerThanF2 = if (f1 > f2) 1L else 0L
        val f2LargerThanF3 = if (f2 > f3) 1L else 0L
        val f3LargerThanF1 = if (f3 > f1) 1L else 0L
        // Olaf computes magnitude comparisons here too, then zeroes them: left out.
        val dt1t2LargerThant3t2 = if ((t2 - t1) > (t3 - t2)) 1L else 0L
        val df1f2LargerThanf3f2 = if (abs(f2 - f1) > abs(f3 - f2)) 1L else 0L
        val f1Range = (f1 shr 1).toLong()
        val df2f1 = (abs(f2 - f1) shr 2).toLong()
        val df3f2 = (abs(f3 - f2) shr 2).toLong()
        val diffT = (t3 - t1).toLong()
        return ((diffT and 0x3F) shl 0) +
            ((f1LargerThanF2 and 1) shl 6) +
            ((f2LargerThanF3 and 1) shl 7) +
            ((f3LargerThanF1 and 1) shl 8) +
            ((dt1t2LargerThant3t2 and 1) shl 12) +
            ((df1f2LargerThanf3f2 and 1) shl 13) +
            ((f1Range and 0xFF) shl 14) +
            ((df2f1 and 0x3F) shl 22) +
            ((df3f2 and 0x3F) shl 28)
    }

    /** The low six bits of a hash are the time span of its three points (see [hash]). */
    const val HASH_TIME_BITS = 6
}

/**
 * Turns 16 kHz mono audio into Olaf fingerprints: [onFingerprint] gets each one's hash and the
 * time of its first point, in 8 ms frames since the last [reset]. Not thread-safe.
 */
internal class OlafFingerprinter(private val onFingerprint: (hash: Long, t1: Int) -> Unit) {
    private val block = FloatArray(Olaf.BLOCK_SIZE)
    private var stepFill = 0
    private var blockIndex = 0

    private val fft = Fft1024()
    private val re = FloatArray(Olaf.BLOCK_SIZE)
    private val im = FloatArray(Olaf.BLOCK_SIZE)

    // olaf_ep_extractor state
    private val mags = Array(Olaf.FILTER_SIZE_TIME) { FloatArray(Olaf.HALF_BLOCK) }
    private val maxes = Array(Olaf.FILTER_SIZE_TIME) { FloatArray(Olaf.HALF_BLOCK) }
    private var filterIndex = 0
    private val deque = IntArray(Olaf.HALF_BLOCK)

    // Event points, kept sorted by time (unused slots hold EMPTY_TIME and sort last).
    private val epTime = IntArray(Olaf.MAX_EVENT_POINTS) { EMPTY_TIME }
    private val epBin = IntArray(Olaf.MAX_EVENT_POINTS)
    private val epMag = FloatArray(Olaf.MAX_EVENT_POINTS)
    private val epUsages = IntArray(Olaf.MAX_EVENT_POINTS)
    private var epCount = 0
    private var fingerprintsThisRound = 0

    /** Fingerprints made since the last [reset]. */
    var total = 0L
        private set

    fun reset() {
        block.fill(0f)
        stepFill = 0
        blockIndex = 0
        filterIndex = 0
        mags.forEach { it.fill(0f) }
        maxes.forEach { it.fill(0f) }
        epTime.fill(EMPTY_TIME)
        epBin.fill(0)
        epMag.fill(0f)
        epUsages.fill(0)
        epCount = 0
        total = 0
    }

    /** Adds [length] samples from [samples] at [offset]. */
    fun feed(samples: FloatArray, offset: Int = 0, length: Int = samples.size) {
        var i = offset
        val end = offset + length
        while (i < end) {
            val n = min(Olaf.STEP_SIZE - stepFill, end - i)
            System.arraycopy(samples, i, block, Olaf.BLOCK_SIZE - Olaf.STEP_SIZE + stepFill, n)
            stepFill += n
            i += n
            if (stepFill == Olaf.STEP_SIZE) {
                processBlock()
                // Slide the window on by one step.
                System.arraycopy(block, Olaf.STEP_SIZE, block, 0, Olaf.BLOCK_SIZE - Olaf.STEP_SIZE)
                stepFill = 0
            }
        }
    }

    private fun processBlock() {
        for (j in 0 until Olaf.BLOCK_SIZE) {
            re[j] = block[j] * HAMMING[j]
            im[j] = 0f
        }
        fft.forward(re, im)

        val m = mags[filterIndex]
        // pffft's ordered real output puts DC and Nyquist together in its first "bin".
        m[0] = re[0] * re[0] + re[Olaf.HALF_BLOCK] * re[Olaf.HALF_BLOCK]
        for (k in 1 until Olaf.HALF_BLOCK) m[k] = re[k] * re[k] + im[k] * im[k]
        maxFilterFrequency(m, maxes[filterIndex])

        if (filterIndex == Olaf.FILTER_SIZE_TIME - 1) {
            extractEventPoints()
            rotate()
        } else {
            filterIndex++
        }

        if (epCount > Olaf.EVENT_POINT_THRESHOLD) extractFingerprints()
        blockIndex++
    }

    /** olaf_max_filter (perceptual): a max over about an octave around each frequency bin. */
    private fun maxFilterFrequency(a: FloatArray, out: FloatArray) {
        for (f in Olaf.MIN_FREQUENCY_BIN until NAIVE_STOP_BIN) {
            val from = PERCEPTUAL_MIN[f - Olaf.MIN_FREQUENCY_BIN]
            val to = PERCEPTUAL_MAX[f - Olaf.MIN_FREQUENCY_BIN]
            var mx = -1_000_000f
            for (j in from until to) if (mx < a[j]) mx = a[j]
            out[f] = mx
        }
        // From bin 82 a fixed 103-bin window, centred (a running max with a monotonic deque).
        var head = 0
        var tail = 0
        var next = NAIVE_STOP_BIN
        val last = Olaf.HALF_BLOCK - 1
        for (f in NAIVE_STOP_BIN..last) {
            val hi = min(last, f + HALF_VAN_HERK)
            val lo = max(NAIVE_STOP_BIN, f - HALF_VAN_HERK)
            while (next <= hi) {
                while (tail > head && a[deque[tail - 1]] <= a[next]) tail--
                deque[tail++] = next
                next++
            }
            while (deque[head] < lo) head++
            out[f] = a[deque[head]]
        }
    }

    /** extract_internal: a point is a maximum in both frequency and time. */
    private fun extractEventPoints() {
        val h = Olaf.HALF_FILTER_SIZE_TIME
        val center = mags[h]
        val centerMax = maxes[h]
        for (j in Olaf.MIN_FREQUENCY_BIN until Olaf.HALF_BLOCK - 1) {
            val current = center[j]
            if (current < Olaf.MIN_EVENT_POINT_MAGNITUDE || current != centerMax[j]) continue
            var mx = -10_000_000f
            for (t in 0 until Olaf.FILTER_SIZE_TIME) {
                val v = maxes[t][j]
                if (v > mx) mx = v
            }
            if (current == mx && epCount < Olaf.MAX_EVENT_POINTS) {
                epTime[epCount] = blockIndex - h
                epBin[epCount] = j
                epMag[epCount] = current
                epUsages[epCount] = 0
                epCount++
            }
        }
    }

    private fun rotate() {
        val firstMax = maxes[0]
        val firstMag = mags[0]
        for (i in 1 until Olaf.FILTER_SIZE_TIME) {
            maxes[i - 1] = maxes[i]
            mags[i - 1] = mags[i]
        }
        maxes[Olaf.FILTER_SIZE_TIME - 1] = firstMax
        mags[Olaf.FILTER_SIZE_TIME - 1] = firstMag
    }

    /** olaf_fp_extractor_extract_three, then the clean-up of used and old event points. */
    private fun extractFingerprints() {
        fingerprintsThisRound = 0
        val n = epCount
        outer@ for (i in 0 until n) {
            val t1 = epTime[i]
            val f1 = epBin[i]
            if (f1 == 0 && t1 == 0) break
            if (epUsages[i] > Olaf.MAX_EVENT_POINT_USAGES) break
            if (t1 > blockIndex - Olaf.MAX_TIME_DISTANCE) break
            for (j in i + 1 until n) {
                val t2 = epTime[j]
                val f2 = epBin[j]
                if (epUsages[j] > Olaf.MAX_EVENT_POINT_USAGES) break
                val dt12 = t2 - t1
                if (dt12 > Olaf.MAX_TIME_DISTANCE) break
                val df12 = abs(f1 - f2)
                if (dt12 < Olaf.MIN_TIME_DISTANCE || df12 < Olaf.MIN_FREQ_DISTANCE || df12 > Olaf.MAX_FREQ_DISTANCE) continue
                for (k in j + 1 until n) {
                    val t3 = epTime[k]
                    val f3 = epBin[k]
                    if (epUsages[k] > Olaf.MAX_EVENT_POINT_USAGES) break
                    val dt23 = t3 - t2
                    // (Olaf re-checks the first gap here, which never breaks; the second gap
                    // can't shrink as k grows, so stopping once it's too far is the same result.)
                    if (dt23 > Olaf.MAX_TIME_DISTANCE) break
                    val df23 = abs(f2 - f3)
                    if (dt23 < Olaf.MIN_TIME_DISTANCE || df23 < Olaf.MIN_FREQ_DISTANCE || df23 > Olaf.MAX_FREQ_DISTANCE) continue
                    if (fingerprintsThisRound >= Olaf.MAX_FINGERPRINTS) break@outer
                    epUsages[i]++
                    epUsages[j]++
                    epUsages[k]++
                    fingerprintsThisRound++
                    total++
                    onFingerprint(Olaf.hash(t1, f1, t2, f2, t3, f3), t1)
                }
            }
        }

        val cutoff = epTime[n - 1] - Olaf.MAX_TIME_DISTANCE
        for (i in 0 until n) {
            if (epTime[i] <= cutoff || epUsages[i] >= Olaf.MAX_EVENT_POINT_USAGES) {
                epTime[i] = EMPTY_TIME
                epBin[i] = 0
                epMag[i] = 0f
            }
        }
        sortEventPoints()
        var kept = n
        for (i in 0 until n) {
            if (epTime[i] == EMPTY_TIME) {
                kept = i
                break
            }
        }
        epCount = kept
    }

    /** Insertion sort by time over all slots (60 at most, nearly sorted already). */
    private fun sortEventPoints() {
        for (i in 1 until Olaf.MAX_EVENT_POINTS) {
            val t = epTime[i]
            val f = epBin[i]
            val m = epMag[i]
            val u = epUsages[i]
            var j = i - 1
            while (j >= 0 && epTime[j] > t) {
                epTime[j + 1] = epTime[j]
                epBin[j + 1] = epBin[j]
                epMag[j + 1] = epMag[j]
                epUsages[j + 1] = epUsages[j]
                j--
            }
            epTime[j + 1] = t
            epBin[j + 1] = f
            epMag[j + 1] = m
            epUsages[j + 1] = u
        }
    }

    private companion object {
        const val EMPTY_TIME = 1 shl 23
        const val NAIVE_STOP_BIN = 82
        const val HALF_VAN_HERK = 103 / 2

        /** scipy.signal.windows.hamming(1024), as Olaf's olaf_window.h. */
        val HAMMING = FloatArray(Olaf.BLOCK_SIZE) { n -> (0.54 - 0.46 * cos(2 * PI * n / (Olaf.BLOCK_SIZE - 1))).toFloat() }

        /** olaf_max_filter_perceptual_min_idx / max_idx for bins 9 to 81 (about ±1000 cents). */
        val PERCEPTUAL_MIN = intArrayOf(
            9, 9, 9, 9, 9, 9, 9, 9, 10, 10, 11, 12, 12, 12, 13, 14, 14, 14, 15, 15, 16, 16, 17, 17, 18, 19, 19, 19, 21, 21, 22, 22, 23, 23,
            25, 25, 25, 26, 26, 26, 27, 27, 27, 29, 29, 29, 31, 31, 31, 33, 33, 33, 35, 35, 35, 35, 37, 37, 37, 37, 39, 39, 39, 39, 41, 41,
            41, 41, 43, 43, 43, 43, 43,
        )
        val PERCEPTUAL_MAX = intArrayOf(
            16, 18, 19, 22, 23, 26, 27, 29, 31, 33, 35, 37, 37, 39, 41, 43, 43, 47, 51, 51, 53, 53, 55, 55, 59, 63, 63, 63, 67, 67, 71, 71,
            75, 75, 79, 79, 79, 83, 83, 83, 87, 87, 87, 95, 95, 95, 99, 99, 99, 103, 103, 103, 111, 111, 111, 111, 119, 119, 119, 119, 127,
            127, 127, 127, 135, 135, 135, 135, 143, 143, 143, 143, 143,
        )
    }
}

/** In-place radix-2 complex FFT of 1024 points, forward and unnormalised (as pffft). */
internal class Fft1024 {
    private val n = Olaf.BLOCK_SIZE
    private val cosTable = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinTable = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val reversed = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun forward(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = reversed[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosTable[k]
                    val wi = -sinTable[k]
                    val l = j + half
                    val tr = re[l] * wr - im[l] * wi
                    val ti = re[l] * wi + im[l] * wr
                    re[l] = re[j] - tr
                    im[l] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }
}
