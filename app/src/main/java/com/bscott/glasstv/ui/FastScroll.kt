package com.bscott.glasstv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hold-to-fast-scroll for poster grids: tracks when it's active so the letter bubble can show. */
@Stable
class FastScrollState {
    var active by mutableStateOf(false)
    var tick by mutableIntStateOf(0)
    internal val busy = booleanArrayOf(false)
}

@Composable
fun rememberFastScroll() = remember { FastScrollState() }

/**
 * Holding Up/Down on a grid speeds up the longer it's held: one row at a time at first (as
 * normal), then 2, 4 and 8 rows per step. Taps are untouched.
 */
@Composable
fun Modifier.fastScroll(fast: FastScrollState): Modifier {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    LaunchedEffect(fast.tick) { if (fast.active) { delay(800); fast.active = false } }
    return this.onPreviewKeyEvent { e ->
        val dir = when (e.key) {
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionUp -> FocusDirection.Up
            else -> return@onPreviewKeyEvent false
        }
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val repeat = e.nativeKeyEvent.repeatCount
        if (repeat < 4) return@onPreviewKeyEvent false // a tap, or just started holding: normal moves
        fast.active = true
        fast.tick++
        if (fast.busy[0]) return@onPreviewKeyEvent true // still moving: drop this repeat
        val rows = when {
            repeat < 12 -> 2
            repeat < 30 -> 4
            else -> 8
        }
        fast.busy[0] = true
        scope.launch {
            try {
                for (i in 0 until rows) {
                    if (!focus.moveFocus(dir)) break
                    withFrameNanos { }
                }
            } finally { fast.busy[0] = false }
        }
        true
    }
}

/**
 * The bubble on the right while fast-scrolling: the letter (A–Z order), the year (newest order)
 * or where you are in the list. [label] gets the index of the item in the middle of the screen.
 */
@Composable
fun BoxScope.FastScrollBubble(fast: FastScrollState, grid: LazyGridState, label: (Int) -> String?) {
    val text by remember(grid, label) {
        derivedStateOf {
            val vis = grid.layoutInfo.visibleItemsInfo
            if (vis.isEmpty()) null else label(vis[vis.size / 2].index)
        }
    }
    AnimatedVisibility(
        visible = fast.active && text != null,
        enter = fadeIn(), exit = fadeOut(),
        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 36.dp),
    ) {
        val t = text.orEmpty()
        val big = t.length <= 2
        Box(
            Modifier.clip(RoundedCornerShape(22.dp)).background(Color(0xE61C1D22))
                .then(if (big) Modifier.size(96.dp) else Modifier.widthIn(min = 96.dp).padding(horizontal = 18.dp, vertical = 20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            T(t, size = if (big) 46.sp else 22.sp, weight = FontWeight.Bold)
        }
    }
}

/** Label for a title: its first letter, digits grouped as "#". */
fun initialOf(name: String): String {
    val c = name.trimStart().firstOrNull()?.uppercaseChar() ?: return "#"
    return if (c in 'A'..'Z') c.toString() else "#"
}

/** True when names are (mostly) in A–Z order — checked on a sample so long lists stay cheap. */
fun looksAlphabetical(names: List<String>): Boolean {
    if (names.size < 20) return false
    val step = maxOf(1, names.size / 60)
    var ok = 0
    var total = 0
    var prev: String? = null
    var i = 0
    while (i < names.size) {
        val n = names[i].trim().lowercase()
        if (prev != null) { total++; if (n >= prev) ok++ }
        prev = n
        i += step
    }
    return total > 0 && ok >= total * 0.9
}

/** "1,240 / 3,800" */
fun positionLabel(index: Int, total: Int): String = "%,d / %,d".format(index + 1, total)
