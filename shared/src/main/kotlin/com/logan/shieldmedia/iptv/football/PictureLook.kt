package com.logan.shieldmedia.iptv.football

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What a picture looks like, as chances from 0 to 1: [broadcast], the game or anything around it
 * (coaches, crowd, studio); [football], the game itself. What's left over is a commercial.
 */
class PictureLook(val broadcast: Float, val football: Float) {
    companion object {
        /** How many numbers CLIP ViT-B/32 describes a picture with. */
        const val SIZE = 512
        /** The picture size it takes. */
        const val INPUT = 224

        private val MEAN = floatArrayOf(.48145466f, .4578275f, .40821073f)
        private val STD = floatArrayOf(.26862954f, .26130258f, .27577711f)

        /**
         * Fourteen descriptions, already turned into CLIP's numbers. Football: a live game on TV, a
         * replay, players on a field, a coach on the sideline, a crowd in the stadium. The rest of
         * the broadcast: a studio show, commentators in a booth. Then seven kinds of commercial.
         */
        private val prompts: Array<FloatArray> by lazy {
            val bytes = PictureLook::class.java.getResourceAsStream("/football/prompts.bin")!!.use { it.readBytes() }
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            Array(floats.capacity() / SIZE) { FloatArray(SIZE).also(floats::get) }
        }

        /** Compares CLIP's [picture] numbers with the descriptions. */
        fun of(picture: FloatArray): PictureLook {
            val length = sqrt(picture.fold(0f) { a, v -> a + v * v })
            val closeness = FloatArray(prompts.size) { p ->
                var dot = 0f
                for (i in 0 until SIZE) dot += picture[i] * prompts[p][i]
                100 * dot / length
            }
            val top = closeness.max()
            val shares = closeness.map { exp(it - top) }
            val all = shares.sum()
            return PictureLook(shares.take(7).sum() / all, shares.take(5).sum() / all)
        }

        /** A [SMALL_W] x [SMALL_H] picture the way CLIP takes it: 224 x 224, colors one after another. */
        fun input(rgb: ByteArray): FloatArray {
            // Across first, then down (bicubic, like CLIP's own preparation).
            val wide = FloatArray(INPUT * SMALL_H * 3)
            for (y in 0 until SMALL_H) for (x in 0 until INPUT) {
                val w = across[x]
                for (c in 0..2) {
                    var v = 0f
                    for (k in w.weights.indices) v += w.weights[k] * (rgb[(y * SMALL_W + w.first + k) * 3 + c].toInt() and 255)
                    wide[(y * INPUT + x) * 3 + c] = v
                }
            }
            val out = FloatArray(3 * INPUT * INPUT)
            for (y in 0 until INPUT) {
                val w = down[y]
                for (x in 0 until INPUT) for (c in 0..2) {
                    var v = 0f
                    for (k in w.weights.indices) v += w.weights[k] * wide[((w.first + k) * INPUT + x) * 3 + c]
                    out[(c * INPUT + y) * INPUT + x] = (v.coerceIn(0f, 255f) / 255 - MEAN[c]) / STD[c]
                }
            }
            return out
        }

        private class Weights(val first: Int, val weights: FloatArray)

        private val across by lazy { resample(SMALL_W, INPUT) }
        private val down by lazy { resample(SMALL_H, INPUT) }

        private fun resample(from: Int, to: Int): Array<Weights> {
            val scale = from.toDouble() / to
            val stretch = max(scale, 1.0)
            return Array(to) { i ->
                val center = (i + 0.5) * scale
                val first = max(0, floor(center - 2 * stretch + 0.5).toInt())
                val last = min(from, floor(center + 2 * stretch + 0.5).toInt())
                val raw = DoubleArray(last - first) { cubic((first + it + 0.5 - center) / stretch) }
                val sum = raw.sum()
                Weights(first, FloatArray(raw.size) { (raw[it] / sum).toFloat() })
            }
        }

        private fun cubic(t: Double): Double {
            val x = abs(t)
            return when {
                x < 1 -> (1.5 * x - 2.5) * x * x + 1
                x < 2 -> ((-0.5 * x + 2.5) * x - 4) * x + 2
                else -> 0.0
            }
        }
    }
}

/**
 * Shrinks a video frame (4 bytes a pixel: blue, green, red, unused; or red first, [redFirst]) to [SMALL_W] x [SMALL_H] RGB,
 * averaging what falls in each small pixel. [read] copies one row of the frame into the array.
 */
fun shrinkFrame(width: Int, height: Int, redFirst: Boolean = false, read: (row: Int, into: ByteArray) -> Unit): ByteArray {
    val row = ByteArray(width * 4)
    val red = if (redFirst) 0 else 2
    val out = ByteArray(SMALL_W * SMALL_H * 3)
    val sums = IntArray(SMALL_W * 3)
    // At most this many samples a small pixel, each way: plenty, and quick on a 4K picture.
    val stepX = max(1, width / SMALL_W / 4)
    val stepY = max(1, height / SMALL_H / 4)
    val counts = IntArray(SMALL_W)
    for (sy in 0 until SMALL_H) {
        sums.fill(0)
        counts.fill(0)
        val top = sy * height / SMALL_H
        val bottom = max(top + 1, ceil((sy + 1) * height / SMALL_H.toDouble()).toInt().coerceAtMost(height))
        for (y in top until bottom step stepY) {
            read(y, row)
            for (sx in 0 until SMALL_W) {
                val left = sx * width / SMALL_W
                val right = max(left + 1, (sx + 1) * width / SMALL_W)
                for (x in left until right step stepX) {
                    sums[sx * 3] += row[x * 4 + red].toInt() and 255
                    sums[sx * 3 + 1] += row[x * 4 + 1].toInt() and 255
                    sums[sx * 3 + 2] += row[x * 4 + 2 - red].toInt() and 255
                    counts[sx]++
                }
            }
        }
        for (sx in 0 until SMALL_W) for (c in 0..2) {
            out[(sy * SMALL_W + sx) * 3 + c] = (sums[sx * 3 + c] / counts[sx]).toByte()
        }
    }
    return out
}

/** A picture that's (all but) entirely black, as between commercials. */
fun isBlack(rgb: ByteArray): Boolean {
    var sum = 0L
    for (b in rgb) sum += b.toInt() and 255
    val mean = sum.toDouble() / rgb.size
    if (mean >= 12) return false
    var spread = 0.0
    for (b in rgb) (b.toInt() and 255).let { spread += (it - mean) * (it - mean) }
    return sqrt(spread / rgb.size) < 8
}
