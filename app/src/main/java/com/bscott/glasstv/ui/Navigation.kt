package com.bscott.glasstv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch

/**
 * Back, step one: while you're down a long list, Back returns to its top (and to the
 * chips/tabs there) instead of leaving the screen. Pressing Back again then leaves as usual.
 * Declared inside a screen, so it takes priority over the app-wide Back.
 */
@Composable
fun BackToTop(enabled: Boolean, toTop: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    BackHandler(enabled = enabled) { scope.launch { toTop() } }
}

/**
 * Page through a long list with the remote's ⏪ / ⏩ buttons: focus jumps [rows] items at a
 * time (held, it keeps going), so a channel list of hundreds is a few presses, not dozens.
 */
@Composable
fun Modifier.pageKeys(rows: Int): Modifier {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val busy = remember { booleanArrayOf(false) }
    return this.onPreviewKeyEvent { e ->
        val dir = when (e.key) {
            Key.MediaFastForward, Key.PageDown -> FocusDirection.Down
            Key.MediaRewind, Key.PageUp -> FocusDirection.Up
            else -> return@onPreviewKeyEvent false
        }
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
        if (busy[0]) return@onPreviewKeyEvent true
        busy[0] = true
        scope.launch {
            try {
                for (i in 0 until rows) {
                    if (!focus.moveFocus(dir)) break
                    withFrameNanos { } // let the list compose the next items before moving again
                }
            } finally { busy[0] = false }
        }
        true
    }
}
