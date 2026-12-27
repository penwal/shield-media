package com.logan.shieldmedia.iptv

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Takes the white (or fake "transparent" checkerboard) box out from behind a channel's logo, and
 * turns black lettering white so it still shows on the app's dark background. The same steps as
 * samsung/src/iptv/cleanlogo.js: change both together.
 */
object LogoCleaner {
    /** Logos are cleaned at most this big. */
    const val SIZE = 320

    private const val LIGHT = 236

    class Logo(val pixels: IntArray, val width: Int, val height: Int)

    /** Cleaned if it needs it, then at most [maxW] x [maxH]. Null if it's only a "no picture" picture. */
    fun prepare(px: IntArray, w: Int, h: Int, maxW: Int, maxH: Int): Logo? {
        if (isNoPicture(px, w, h)) return null
        return shrink(clean(px, w, h) ?: Logo(px, w, h), maxW, maxH)
    }

    /** Averages pixels rather than skipping them, so small logos stay smooth. */
    private fun shrink(logo: Logo, maxW: Int, maxH: Int): Logo {
        val w = logo.width
        val h = logo.height
        val scale = min(maxW.toDouble() / w, maxH.toDouble() / h)
        if (scale >= 1 || scale <= 0) return logo
        val nw = max(1, (w * scale).toInt())
        val nh = max(1, (h * scale).toInt())
        val out = IntArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            val fromX = x.toDouble() * w / nw
            val toX = (x + 1.0) * w / nw
            val fromY = y.toDouble() * h / nh
            val toY = (y + 1.0) * h / nh
            var a = 0.0
            var r = 0.0
            var g = 0.0
            var b = 0.0
            for (sy in fromY.toInt()..min(h - 1, toY.toInt())) for (sx in fromX.toInt()..min(w - 1, toX.toInt())) {
                val part = (min(toX, sx + 1.0) - max(fromX, sx.toDouble())) * (min(toY, sy + 1.0) - max(fromY, sy.toDouble()))
                if (part <= 0) continue
                val c = logo.pixels[sy * w + sx]
                val weight = part * (c ushr 24)
                a += weight
                r += weight * (c shr 16 and 255)
                g += weight * (c shr 8 and 255)
                b += weight * (c and 255)
            }
            if (a > 0) {
                val alpha = (a / ((toX - fromX) * (toY - fromY)) + 0.5).toInt().coerceAtMost(255)
                out[y * nw + x] = (alpha shl 24) or ((r / a + 0.5).toInt() shl 16) or ((g / a + 0.5).toInt() shl 8) or (b / a + 0.5).toInt()
            }
        }
        return Logo(out, nw, nh)
    }

    /** Whether this is a "no picture" picture, so the channel has no logo really. */
    fun isNoPicture(px: IntArray, w: Int, h: Int): Boolean {
        val s = small(px, w, h)
        return NO_PICTURE.any { p -> p.indices.sumOf { abs(p[it] - s[it]) } < 64 * 3 }
    }

    /** The picture as 8 x 8 greys. */
    private fun small(px: IntArray, w: Int, h: Int) = IntArray(64) { k ->
        val cx = k % 8
        val cy = k / 8
        var sum = 0
        var seen = 0
        for (y in cy * h / 8 until (cy + 1) * h / 8) for (x in cx * w / 8 until (cx + 1) * w / 8) {
            val c = px[y * w + x]
            sum += if (c ushr 24 < 128) 0 else lum(c)
            seen++
        }
        if (seen > 0) sum / seen else 0
    }

    /**
     * [px]: ARGB, not premultiplied. The cleaned logo, cropped to itself; or null to show the
     * picture as it is: already see-through, a coloured or photo background, or one this can't do well.
     */
    fun clean(px: IntArray, w: Int, h: Int): Logo? {
        val n = w * h
        // The part that isn't see-through already.
        val solid = bounds(w, h) { px[it] ushr 24 >= 128 }
        if (solid[2] - solid[0] < 11 || solid[3] - solid[1] < 11) return null

        val lo = IntArray(n)
        val hi = IntArray(n)
        for (i in 0 until n) {
            val r = px[i] shr 16 and 255
            val g = px[i] shr 8 and 255
            val b = px[i] and 255
            lo[i] = min(r, min(g, b))
            hi[i] = max(r, max(g, b))
        }
        val (x0, y0, x1, y1) = solid
        val edge = ArrayList<Int>()
        for (x in x0..x1) { edge += y0 * w + x; edge += y1 * w + x }
        for (y in y0 + 1 until y1) { edge += y * w + x0; edge += y * w + x1 }

        // White all round, or the two greys of a checkerboard.
        var grey = LIGHT
        fun white(i: Int) = px[i] ushr 24 >= 250 && hi[i] - lo[i] <= 12 && lo[i] >= LIGHT
        val whites = edge.count(::white)
        if (whites < edge.size * 0.95) {
            val counts = IntArray(256)
            for (i in edge) if (!white(i) && hi[i] - lo[i] <= 8 && px[i] ushr 24 >= 250) counts[lo[i]]++
            var best = 0
            for (v in 185 until LIGHT) if (counts[v] > counts[best]) best = v
            grey = best
            if (best < 185) return null
            val greys = edge.count { !white(it) && hi[it] - lo[it] <= 12 && abs(lo[it] - grey) <= 8 }
            if (greys < edge.size * 0.25 || whites < edge.size * 0.25 || greys + whites < edge.size * 0.85) return null
        }
        val floor = if (grey < LIGHT) grey - 8 else LIGHT
        val light = BooleanArray(n) { px[it] ushr 24 < 128 || (hi[it] - lo[it] <= 12 && lo[it] >= floor) }

        // Areas of touching pixels: light ones by their sides, the ink also by its corners.
        val area = IntArray(n) { -1 }
        val queue = IntArray(n)
        val sizeList = ArrayList<Int>()
        val startList = ArrayList<Int>()
        for (from in 0 until n) {
            if (area[from] >= 0) continue
            val id = sizeList.size
            val kind = light[from]
            var head = 0
            var tail = 0
            queue[tail++] = from
            area[from] = id
            while (head < tail) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                for (dy in -1..1) for (dx in -1..1) {
                    if ((dx == 0 && dy == 0) || (kind && dx != 0 && dy != 0)) continue
                    if (x + dx < 0 || x + dx >= w || y + dy < 0 || y + dy >= h) continue
                    val j = i + dy * w + dx
                    if (area[j] < 0 && light[j] == kind) {
                        area[j] = id
                        queue[tail++] = j
                    }
                }
            }
            sizeList += tail
            startList += from
        }
        val count = sizeList.size
        val sizes = sizeList.toIntArray()
        val starts = startList.toIntArray()
        // Specks a compressed picture leaves on its white.
        val speck = BooleanArray(count) { true }
        // Each area's left, top, right and bottom.
        val left = IntArray(count) { w }
        val top = IntArray(count) { h }
        val right = IntArray(count) { -1 }
        val bottom = IntArray(count) { -1 }
        for (i in 0 until n) {
            val a = area[i]
            val x = i % w
            val y = i / w
            if (light[i] || lo[i] < 190 || sizes[a] > 40) speck[a] = false
            if (x < left[a]) left[a] = x
            if (y < top[a]) top[a] = y
            if (x > right[a]) right[a] = x
            if (y > bottom[a]) bottom[a] = y
        }
        val clear = BooleanArray(count)
        for (i in edge) if (light[i]) clear[area[i]] = true
        for (i in 0 until n) if (px[i] ushr 24 < 128) clear[area[i]] = true

        // How far each ink pixel is from the nearest light one (roughly, in pixels).
        val depth = distance(light, w, h)

        // The holes in each piece of ink: the insides of letters, or white lettering on a coloured block.
        val holes = HashMap<Int, ArrayList<Int>>()
        for (a in 0 until count) {
            if (!light[starts[a]] || clear[a] || sizes[a] < 3) continue
            // An area is found by its first pixel in reading order, so the ink around it is just above.
            val above = starts[a] - w
            if (above >= 0 && !light[above]) holes.getOrPut(area[above]) { ArrayList() } += a
        }

        // What each piece of ink is like.
        val deep = IntArray(count)
        val deepDark = IntArray(count)
        val dark = IntArray(count)
        val plain = IntArray(count)
        val tones = HashMap<Int, IntArray>()
        for (i in 0 until n) {
            if (light[i]) continue
            val a = area[i]
            if (hi[i] - lo[i] <= (if (hi[i] <= 110) 60 else 45)) plain[a]++
            if (hi[i] <= 125) dark[a]++
            if (depth[i] >= 3) {
                deep[a]++
                if (hi[i] <= 115) deepDark[a]++
            }
            tones.getOrPut(a) { IntArray(256) }[lo[i]]++
        }
        // Lettering is open, with small gaps in it; a solid block with white words on it isn't, and those stay white.
        fun letters(a: Int): Boolean {
            val inside = holes[a] ?: return true
            return inside.size <= 2 || (inside.sumOf { sizes[it] } < sizes[a] * 0.16 &&
                sizes[a] < (right[a] - left[a] + 1) * (bottom[a] - top[a] + 1) * 0.72)
        }
        val black = BooleanArray(count)
        val ink = IntArray(count)
        val lift = BooleanArray(count)
        var inkTotal = 0
        for ((a, t) in tones) {
            inkTotal += sizes[a]
            ink[a] = min(130, percentile(t, sizes[a], 0.12))
            val thick = deep[a] >= sizes[a] * 0.1 && deep[a] >= 20
            black[a] = plain[a] >= sizes[a] * 0.82 && (if (thick) deepDark[a] >= deep[a] * 0.85 else dark[a] >= sizes[a] * 0.3)
            if (black[a] || letters(a)) holes[a]?.forEach { clear[it] = true }
            lift[a] = !black[a] && letters(a) && plain[a] < sizes[a] * 0.6
        }
        if (inkTotal < n * 0.004) return null

        val gone = BooleanArray(n) { (light[it] && clear[area[it]]) || speck[area[it]] }
        val rim = distance(gone, w, h)
        val out = px.copyOf()
        var hidden = 0
        var shown = 0
        var kept = 0
        for (i in 0 until n) {
            if (gone[i]) {
                out[i] = 0
                continue
            }
            if (light[i]) {
                kept++
                continue
            }
            val a = area[i]
            if (black[a]) {
                out[i] = (min(255, 255 * (255 - lo[i]) / (255 - ink[a])) shl 24) or 0xFFFFFF
                continue
            }
            if (rim[i] < 3) {
                // Partly the white behind it: find the ink's own colour further in, and how much of it this is.
                val x = i % w
                val y = i / w
                var from = i
                var best = rim[i] * 1000 - lum(px[i])
                for (dy in -2..2) for (dx in -2..2) {
                    if (x + dx < 0 || x + dx >= w || y + dy < 0 || y + dy >= h) continue
                    val j = i + dy * w + dx
                    if (area[j] != a) continue
                    val score = min(3, rim[j]) * 1000 - lum(px[j])
                    if (score > best) {
                        best = score
                        from = j
                    }
                }
                var mix = 0
                var all = 0
                for (shift in 0..16 step 8) {
                    val d = 255 - (px[from] shr shift and 255)
                    mix += d * (255 - (px[i] shr shift and 255))
                    all += d * d
                }
                if (all > 1200 && mix < all) out[i] = (max(0, 255 * mix / all) shl 24) or (px[from] and 0xFFFFFF)
            }
            if (lift[a]) {
                // Navy and the like hardly show on the app's background.
                val c = out[i]
                val most = max(c shr 16 and 255, max(c shr 8 and 255, c and 255))
                val by = max(0, 85 - lum(c)) / 85.0 * 0.6 * min(1.0, max(0.0, (180 - most) / 60.0))
                fun up(shift: Int) = (c shr shift and 255).let { v -> (v + (255 - v) * by).toInt() shl shift }
                out[i] = (c and (0xFF shl 24)) or up(16) or up(8) or up(0)
            }
            if (rim[i] < 4 && out[i] ushr 24 > 128) {
                shown++
                if (lum(out[i]) < 50) hidden++
            }
        }

        // Cropped to what's left, so a small logo in a big white box isn't tiny.
        val (l, t, r, b) = bounds(w, h) { out[it] ushr 24 >= 40 }
        val cw = r - l + 1
        val ch = b - t + 1
        if (cw < 8 || ch < 6) return null
        // White lettering on a checkerboard goes with it: when most of the picture went, leave it be.
        val bright = edge.count { lo[it] >= 251 }
        if (grey < 250 && bright > edge.size * 0.25 && bright < edge.size * 0.75 && cw * ch < n * 0.15) return null
        // Dark edges that would be lost on the app's background.
        if (hidden > shown * 0.6 && hidden > 40 && kept < cw * ch * 0.1) return null
        return Logo(IntArray(cw * ch) { out[(t + it / cw) * w + l + it % cw] }, cw, ch)
    }

    /** Left, top, right and bottom of the pixels that are [inside]; right is -1 if none are. */
    private inline fun bounds(w: Int, h: Int, inside: (Int) -> Boolean): IntArray {
        val b = intArrayOf(w, h, -1, -1)
        for (i in 0 until w * h) {
            if (!inside(i)) continue
            val x = i % w
            val y = i / w
            if (x < b[0]) b[0] = x
            if (y < b[1]) b[1] = y
            if (x > b[2]) b[2] = x
            if (y > b[3]) b[3] = y
        }
        return b
    }

    private fun lum(c: Int) = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000

    private fun percentile(counts: IntArray, total: Int, share: Double): Int {
        var rest = total * share
        for (v in 0..255) {
            rest -= counts[v]
            if (rest < 0) return v
        }
        return 255
    }

    /** Steps from each pixel to the nearest marked one; 0 on those. */
    private fun distance(marked: BooleanArray, w: Int, h: Int): IntArray {
        val d = IntArray(w * h)
        for (i in d.indices) {
            if (marked[i]) continue
            val x = i % w
            var v = 9999
            if (x > 0) v = min(v, d[i - 1])
            if (i >= w) {
                v = min(v, d[i - w])
                if (x > 0) v = min(v, d[i - w - 1])
                if (x < w - 1) v = min(v, d[i - w + 1])
            }
            d[i] = v + 1
        }
        for (i in d.indices.reversed()) {
            if (marked[i]) continue
            val x = i % w
            var v = d[i] - 1
            if (x < w - 1) v = min(v, d[i + 1])
            if (i < w * (h - 1)) {
                v = min(v, d[i + w])
                if (x > 0) v = min(v, d[i + w - 1])
                if (x < w - 1) v = min(v, d[i + w + 1])
            }
            d[i] = v + 1
        }
        return d
    }

    // The "no picture" pictures some services send in place of a logo, as 8 x 8 greys.
    private val NO_PICTURE = listOf(
        // A crossed-out camera
        intArrayOf(
            255, 254, 253, 247, 247, 253, 254, 255, 254, 248, 245, 253, 253, 245, 248, 254,
            253, 245, 250, 238, 238, 241, 244, 253, 247, 251, 222, 227, 229, 218, 252, 247,
            247, 251, 216, 232, 230, 216, 252, 247, 253, 244, 231, 237, 237, 235, 245, 253,
            254, 248, 244, 253, 253, 245, 248, 254, 255, 254, 253, 247, 247, 253, 254, 255,
        ),
        // Imgur's "The image you are requesting does not exist"
        intArrayOf(
            49, 41, 43, 39, 41, 40, 34, 34, 54, 64, 87, 69, 66, 67, 34, 34,
            63, 91, 83, 82, 84, 72, 81, 70, 43, 49, 48, 56, 49, 51, 52, 39,
            51, 56, 62, 70, 68, 68, 67, 48, 34, 34, 34, 34, 34, 34, 34, 34,
            54, 64, 63, 34, 34, 34, 34, 34, 38, 50, 42, 34, 34, 34, 34, 34,
        ),
    )
}
