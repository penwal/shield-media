package com.logan.shieldmedia.plex.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.logan.shieldmedia.platform.mpvVolume
import com.logan.shieldmedia.platform.resourceFile
import com.logan.shieldmedia.player.mpv.MpvOutput
import com.logan.shieldmedia.player.mpv.MpvPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Background music for the Blu-Ray vault (composeResources/files/vault_theme.m4a). Screens
 * inside the vault hold it with [VaultMusicEffect]; it fades out once none do (leaving the
 * vault or starting a movie).
 */
object VaultMusic {
    private const val RESOURCE = "vault_theme.m4a"
    private const val VOLUME = 0.20f
    private const val FADE_STEPS = 40

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MpvPlayer? = null
    private var holders = 0
    private var fadeJob: Job? = null
    private var volume = 0f

    fun acquire() {
        holders++
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val p = player ?: run {
                val file = resourceFile(RESOURCE) ?: return@launch
                MpvPlayer(mapOf("loop-file" to "inf", "volume" to "0"), MpvOutput.Audio).also {
                    it.load(file.absolutePath)
                    player = it
                }
            }
            p.play()
            fade(VOLUME, durationMs = 1500)
        }
    }

    /** Released after a short grace period, so moving between vault screens doesn't cut the music. */
    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        fadeJob?.cancel()
        fadeJob = scope.launch {
            delay(400)
            if (holders > 0) return@launch
            fade(0f, durationMs = 1500)
            stop()
        }
    }

    /** Fades to silence now (e.g. while the screen fades out); the player stops once released. */
    fun fadeOut(durationMs: Long) {
        fadeJob?.cancel()
        fadeJob = scope.launch { fade(0f, durationMs) }
    }

    private suspend fun fade(target: Float, durationMs: Long) {
        val start = volume
        for (i in 1..FADE_STEPS) {
            volume = start + (target - start) * i / FADE_STEPS
            player?.setVolume(mpvVolume(volume))
            delay(durationMs / FADE_STEPS)
        }
    }

    private fun stop() {
        val p = player ?: return
        player = null
        volume = 0f
        // mpv takes a moment to shut down; not on the UI thread.
        Thread { p.release() }.start()
    }
}

/** Keeps the vault music playing while this screen is shown. */
@Composable
fun VaultMusicEffect() {
    DisposableEffect(Unit) {
        VaultMusic.acquire()
        onDispose { VaultMusic.release() }
    }
}
