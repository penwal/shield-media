package com.logan.shieldmedia.iptv.football

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** What the football check makes of the channel: a [commercial] to hide, and a line for the playback stats. */
data class FootballStatus(val commercial: Boolean = false, val info: String? = null)

/**
 * Watches a channel for football and its commercials until cancelled: a picture a second goes to
 * [detector]. It looks at the picture itself, so covering the video changes nothing, and it
 * follows what's playing, live or rewound ([positionMs], in the recording). What it has learned
 * stays in [detector], so the same one carries on after a reconnect.
 *
 * [waiting]: nothing is moving (paused, loading). [picture]: the frame on screen now, made small
 * ([shrinkFrame]), or null. These are called off the main thread, and so is [onStatus].
 */
suspend fun watchFootball(
    vision: FootballVision,
    detector: FootballDetector,
    waiting: () -> Boolean,
    positionMs: () -> Long,
    picture: suspend () -> ByteArray?,
    log: (String) -> Unit,
    onStatus: (FootballStatus) -> Unit,
) = withContext(Dispatchers.Default) {
    vision.prepare()
    vision.state.transformWhile { state ->
        emit(state)
        state is FootballVision.State.Downloading
    }.collect { state ->
        when (state) {
            is FootballVision.State.Downloading -> onStatus(FootballStatus(info = "Downloading the picture check, ${state.percent}%"))
            FootballVision.State.TooSlow -> onStatus(FootballStatus(info = TOO_SLOW))
            FootballVision.State.Ready -> {}
            else -> onStatus(FootballStatus(info = "The picture check isn't available"))
        }
    }
    if (vision.state.value != FootballVision.State.Ready) return@withContext
    detector.jumped()
    var lastPosition = positionMs()
    var lastAt = System.nanoTime()
    var black = false
    var half = false
    val lookTimes = ArrayList<Long>()
    while (currentCoroutineContext().isActive) {
        val started = System.nanoTime()
        if (waiting()) {
            // The position is left as it was, so a jump that needed loading still shows.
            lastAt = started
            delay(HALF_SECOND_MS)
            continue
        }
        val position = positionMs()
        val expected = lastPosition + (started - lastAt) / 1_000_000
        if (abs(position - expected) > JUMP_MS) detector.jumped()
        lastPosition = position
        lastAt = started
        val small = picture()
        if (small != null) {
            black = black || isBlack(small)
            half = !half
            if (half) {
                val before = System.nanoTime()
                val look = vision.look(small)
                if (look != null) {
                    lookTimes.add((System.nanoTime() - before) / 1_000_000)
                    val was = detector.commercial
                    detector.step(small, look, black)
                    black = false
                    if (detector.commercial != was) log(if (was) "The game is back" else "A commercial break")
                    onStatus(FootballStatus(detector.commercial, detector.describe(look)))
                } else if (vision.state.value != FootballVision.State.Ready) {
                    onStatus(FootballStatus(info = "The picture check isn't available"))
                    return@withContext
                }
                if (lookTimes.size == TIMED_LOOKS) {
                    // The rules count in seconds: a device that can't keep up would hide the game.
                    val typical = lookTimes.sorted()[TIMED_LOOKS / 2]
                    log("Looking at a picture takes $typical ms")
                    if (typical > SLOWEST_LOOK_MS) {
                        vision.tooSlow()
                        onStatus(FootballStatus(info = TOO_SLOW))
                        return@withContext
                    }
                }
            }
        }
        delay((HALF_SECOND_MS - (System.nanoTime() - started) / 1_000_000).coerceAtLeast(20))
    }
}

private fun FootballDetector.describe(look: PictureLook): String = listOf(
    if (!football) "No football seen yet" else if (commercial) "Commercial" else "Game",
    "looks like the game ${(look.broadcast * 100).toInt()}%",
    graphics?.let { "score box ${(it * 100).toInt()}%" } ?: "learning the score box",
).joinToString(" · ")

private const val TOO_SLOW = "This device is too slow to spot commercials"
private const val HALF_SECOND_MS = 500L
private const val JUMP_MS = 3_000L
private const val TIMED_LOOKS = 20
private const val SLOWEST_LOOK_MS = 800L
