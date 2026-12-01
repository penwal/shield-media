package com.logan.shieldmedia.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.unit.dp

/** Four-digit PIN: type it on the keyboard, or click the pad. */
@Composable
fun PinPad(title: String, error: String?, busy: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var pin by remember(title) { mutableStateOf("") }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { keys.requestFocus() }
    }
    LaunchedEffect(error) { if (error != null) pin = "" }
    fun type(d: String) {
        if (busy || pin.length >= 4) return
        pin += d
        if (pin.length == 4) onSubmit(pin)
    }
    BackHandler(onBack = onCancel)

    Column(
        Modifier
            .focusRequester(keys)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ch = e.utf16CodePoint.toChar()
                when {
                    ch.isDigit() -> { type(ch.toString()); true }
                    e.key == Key.Backspace -> { pin = pin.dropLast(1); true }
                    else -> false
                }
            }
            .focusable(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = ShieldColors.OnSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(4) { i ->
                Box(
                    Modifier
                        .size(18.dp)
                        .then(
                            if (i < pin.length) Modifier.background(ShieldColors.OnSurface, CircleShape)
                            else Modifier.border(2.dp, ShieldColors.OnSurfaceFaint, CircleShape),
                        ),
                )
            }
        }
        Text(error ?: if (busy) "Checking…" else "Type your PIN", color = if (error != null) ShieldColors.Accent else ShieldColors.OnSurfaceMuted)
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", ""))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { label ->
                        if (label.isEmpty()) {
                            Box(Modifier.size(84.dp, 64.dp))
                        } else {
                            PadKey(label) { if (label == "⌫") pin = pin.dropLast(1) else type(label) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PadKey(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) ShieldColors.OnSurface else ShieldColors.SurfaceHigh, tween(Motion.FOCUS_MS))
    val fg by animateColorAsState(if (hovered) ShieldColors.Background else ShieldColors.OnSurface, tween(Motion.FOCUS_MS))
    Box(
        Modifier
            .size(84.dp, 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.headlineSmall, color = fg)
    }
}
