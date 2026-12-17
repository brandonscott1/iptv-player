package com.bscott.glasstv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * On TV devices Compose scrolls every focused item to ~30% down the screen ("pivot" scrolling).
 * That pushes the Play button up and cuts hero titles off, and slides rows along on every move.
 * This replaces it with calm scrolling: nothing moves while the focused item is comfortably on
 * screen; otherwise the list moves just enough to show it with a margin (room for the focus zoom).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CalmScrolling(content: @Composable () -> Unit) {
    val margin = with(LocalDensity.current) { 36.dp.toPx() }
    val spec = remember(margin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val m = minOf(margin, (containerSize - size).coerceAtLeast(0f) / 2f)
                val leading = offset - m
                val trailing = offset + size + m - containerSize
                return when {
                    leading >= 0f && trailing <= 0f -> 0f            // already comfortably visible
                    leading < 0f && trailing > 0f -> 0f              // bigger than the screen: leave it
                    abs(leading) < abs(trailing) -> leading
                    else -> trailing
                }
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) { content() }
}
