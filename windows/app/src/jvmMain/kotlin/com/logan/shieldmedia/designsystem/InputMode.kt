package com.logan.shieldmedia.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the viewer is driving with the keyboard right now. Focus outlines only show then;
 * with a mouse, hover does the highlighting and a stray focus ring would just look wrong.
 */
object InputMode {
    var keyboard by mutableStateOf(false)
}
