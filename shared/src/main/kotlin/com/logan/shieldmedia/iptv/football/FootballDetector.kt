package com.logan.shieldmedia.iptv.football

import kotlin.math.hypot
import kotlin.math.max

/** The small picture the detector works on: RGB, 3 bytes a pixel. */
const val SMALL_W = 320
const val SMALL_H = 180

/**
 * Tells a football game from its commercials, one picture a second. It knows the game rather than
 * the ads, so ads it has never seen are no different from old ones. Two checks:
 *
 * - What the picture looks like ([PictureLook], from an image model that knows what football is).
 * - The channel's own graphics (score box, corner logo), which it finds by itself: whatever stays
 *   put during the game and goes away in the commercials. While one is up, it's never a commercial.
 *
 * Hiding a play is much worse than showing a few seconds of an ad, so when in doubt it's the game.
 * Tuned on three recorded games and checked on four others (2026-12-25): all 39 breaks found, 89%
 * of ad time caught, 3 seconds of game hidden in 2.4 hours. The idea of putting an image model and
 * learned graphics together, and several of the rules, come from FootballAdBlocker (MIT) by
 * LoganPSimmons.
 *
 * One per channel; not thread-safe.
 */
class FootballDetector {
    /** A commercial is on (and this is football). */
    var commercial = false
        private set
    /** Football has been on lately; without it nothing is ever called a commercial. */
    var football = false
        private set
    /** How much of the channel's graphics is on screen (0..1), or null while still learning them. */
    var graphics: Float? = null
        private set

    private val graphicsFinder = GraphicsFinder()
    private val recent = ArrayDeque<Float>()
    private var inBreak = false
    private var graphicsFor = 0
    private var graphicsGoneFor = 0
    private var looksAdFor = 0
    private var looksGameFor = 0
    private var second = 0
    private var blackAt = -1_000
    private val footballSeen = BooleanArray(FOOTBALL_WINDOW)
    private var lastFootball = -1_000

    /**
     * One second of the game: its picture ([rgb], [SMALL_W] x [SMALL_H]), what it looks like, and
     * whether the picture went black during it.
     */
    fun step(rgb: ByteArray, look: PictureLook, black: Boolean) {
        recent.addLast(look.broadcast)
        if (recent.size > 5) recent.removeFirst()
        val up = graphicsFinder.step(rgb, look.broadcast, median(5))
        graphics = up

        val quick = median(3) - 0.5f
        val have = up != null && up >= GRAPHICS_UP
        graphicsFor = if (have) graphicsFor + 1 else 0
        graphicsGoneFor = if (up != null && !have) graphicsGoneFor + 1 else 0
        looksAdFor = if (quick < -UNSURE) looksAdFor + 1 else 0
        looksGameFor = if (quick > UNSURE) looksGameFor + 1 else 0
        if (black) blackAt = second
        val sinceBlack = second - blackAt
        if (!inBreak) {
            if (!have && (looksAdFor >= HIDE_S || (graphicsGoneFor >= HIDE_NO_GRAPHICS_S && looksAdFor >= HIDE_NO_GRAPHICS_S))) inBreak = true
        } else {
            val enough = if (up != null) SHOW_NO_GRAPHICS_S else SHOW_S
            // Breaks end on black: what comes right after it needs less convincing.
            val afterBlack = sinceBlack < AFTER_BLACK_S && looksGameFor >= 2 && looksGameFor <= sinceBlack + 1
            if (graphicsFor >= 2 || looksGameFor >= enough || afterBlack) inBreak = false
        }

        footballSeen[second % FOOTBALL_WINDOW] = look.football > 0.6f
        if (look.football > 0.6f) lastFootball = second
        if (footballSeen.count { it } >= FOOTBALL_NEEDED) football = true
        else if (second - lastFootball > FOOTBALL_GONE_S) football = false
        commercial = inBreak && football
        second++
    }

    /** Playback jumped (a rewind, a pause): what was on a moment ago says nothing about now. */
    fun jumped() {
        recent.clear()
        graphicsFor = 0
        graphicsGoneFor = 0
        looksAdFor = 0
        looksGameFor = 0
        blackAt = -1_000
        inBreak = false
        commercial = false
    }

    private fun median(n: Int): Float {
        val last = recent.takeLast(n).sorted()
        val m = last.size / 2
        return if (last.size % 2 == 1) last[m] else (last[m - 1] + last[m]) / 2
    }

    private companion object {
        /** Closer than this to even: no opinion. */
        const val UNSURE = 0.15f
        const val GRAPHICS_UP = 0.12f
        /** Seconds of looking like an ad before hiding, before and after the graphics are known. */
        const val HIDE_S = 8
        const val HIDE_NO_GRAPHICS_S = 3
        /** Seconds of looking like the game before showing it again, with no graphics up yet. */
        const val SHOW_S = 2
        const val SHOW_NO_GRAPHICS_S = 5
        const val AFTER_BLACK_S = 15
        /** Football in this many of the last [FOOTBALL_WINDOW] seconds: it's a game. */
        const val FOOTBALL_NEEDED = 60
        const val FOOTBALL_WINDOW = 180
        /** Longer than any break: with no football for this long, the game's over. */
        const val FOOTBALL_GONE_S = 300
    }
}

/**
 * Finds a channel's on-screen graphics: edges that stay in the same place through the game's
 * moving picture. The screen is split into small squares; one counts once its edges have stayed
 * put for a while, are there most of the game, and are gone in the commercials (so a watermark
 * that never leaves doesn't count).
 */
private class GraphicsFinder {
    private val sumX = FloatArray(SMALL_W * SMALL_H)
    private val sumY = FloatArray(SMALL_W * SMALL_H)
    private var weight = 0f
    private var learned = 0
    private val known = FloatArray(CELLS)
    private val inAds = FloatArray(CELLS)
    private var adSeconds = 0
    private val inGame = FloatArray(CELLS)
    private val gameSeconds = FloatArray(CELLS)
    private val grey = FloatArray(SMALL_W * SMALL_H)
    private val dirX = FloatArray(SMALL_W * SMALL_H)
    private val dirY = FloatArray(SMALL_W * SMALL_H)
    private val cell = IntArray(SMALL_W * SMALL_H) { i -> (i / SMALL_W / 15) * 16 + i % SMALL_W / 20 }

    /** The part of the trusted graphics that's on screen, or null while there's nothing to go by. */
    fun step(rgb: ByteArray, look: Float, steadyLook: Float): Float? {
        edges(rgb)
        var result: Float? = null
        if (learned >= 60) {
            val count = IntArray(CELLS)
            val match = FloatArray(CELLS)
            for (i in sumX.indices) {
                val strength = hypot(sumX[i], sumY[i])
                if (strength <= 0.6f * weight) continue
                count[cell[i]]++
                match[cell[i]] += (dirX[i] * sumX[i] + dirY[i] * sumY[i]) / strength
            }
            var trusted = 0
            var up = 0
            for (c in 0 until CELLS) {
                val good = count[c] >= 12
                known[c] = if (good) known[c] + 1 else max(0f, known[c] - 2)
                val here = good && match[c] / count[c] > 0.6f
                if (good && known[c] >= 30 && inAds[c] / max(adSeconds, 1) < 0.2f && inGame[c] / max(gameSeconds[c], 1f) > 0.6f) {
                    trusted++
                    if (here) up++
                }
                if (steadyLook < 0.2f && look < 0.2f && here) inAds[c]++
                if (steadyLook > 0.8f) {
                    inGame[c] = inGame[c] * 0.998f + if (here) 1 else 0
                    gameSeconds[c] = gameSeconds[c] * 0.998f + if (good) 1 else 0
                }
            }
            if (adSeconds >= 20 && trusted >= 2) result = up.toFloat() / trusted
            if (steadyLook < 0.2f && look < 0.2f) adSeconds++
        }
        // Learns from the game only, forgetting over about eight minutes.
        if (steadyLook > 0.5f) {
            val keep = 1 - 1 / 480f
            for (i in sumX.indices) {
                sumX[i] = sumX[i] * keep + dirX[i]
                sumY[i] = sumY[i] * keep + dirY[i]
            }
            weight = weight * keep + 1
            learned++
        }
        return result
    }

    /** The direction of every clear edge in the picture, as a unit vector (0 where there's none). */
    private fun edges(rgb: ByteArray) {
        for (i in grey.indices) {
            grey[i] = 0.299f * (rgb[i * 3].toInt() and 255) + 0.587f * (rgb[i * 3 + 1].toInt() and 255) + 0.114f * (rgb[i * 3 + 2].toInt() and 255)
        }
        for (y in 0 until SMALL_H) for (x in 0 until SMALL_W) {
            val i = y * SMALL_W + x
            val gx = if (x in 1 until SMALL_W - 1) grey[i + 1] - grey[i - 1] else 0f
            val gy = if (y in 1 until SMALL_H - 1) grey[i + SMALL_W] - grey[i - SMALL_W] else 0f
            val m = hypot(gx, gy)
            dirX[i] = if (m > 16) gx / m else 0f
            dirY[i] = if (m > 16) gy / m else 0f
        }
    }

    private companion object {
        const val CELLS = 16 * 12
    }
}
