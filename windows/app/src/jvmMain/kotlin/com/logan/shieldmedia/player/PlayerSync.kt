package com.logan.shieldmedia.player

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The player as a watch-together room drives it. Positions are on the file's own timeline, so a
 * converted stream (which starts part-way in) still lines up with everyone else.
 */
interface SyncedPlayer {
    val positionMs: Long
    val durationMs: Long?
    val paused: Boolean
    val buffering: Boolean
    /** The file is open and showing a picture. */
    val ready: Boolean
    /** Small speed changes keep it in step smoothly; without them (audio passthrough) it only seeks. */
    val canSetRate: Boolean get() = true

    suspend fun play()
    suspend fun pause()
    /** Returns once the seek has landed. */
    suspend fun seek(positionMs: Long)
    suspend fun setRate(rate: Double)
}

/**
 * Watching together: the viewer's play, pause and seek go to the room, and the room moves this
 * player (and everyone else's) to match.
 */
interface PlayerSync {
    /** Shown on the player, e.g. "Watching with Sam". Null hides it. */
    val label: StateFlow<String?>

    /** Short messages for the player, e.g. "Sam paused". */
    val notices: Flow<String>

    /** Still in the room. False once it ends: the player is the viewer's own again. */
    val active: Boolean

    /** False for guests: only the host moves the room on to the next episode. */
    val canAdvance: Boolean

    /** Where the room is now in this file, for opening it at the right spot. Null when unknown. */
    fun roomPositionMs(): Long?

    /** Hands the player to the room, once its file is open. */
    fun attach(player: SyncedPlayer)

    /** Takes the player back, when it closes. */
    fun detach()

    /** The player's state changed (paused, buffering...): tell the room now. */
    fun changed()

    fun play()
    fun pause()
    fun seek(positionMs: Long)
}
