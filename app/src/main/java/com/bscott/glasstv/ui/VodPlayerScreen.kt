package com.bscott.glasstv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.WatchProgress
import com.bscott.glasstv.player.PlayerController
import kotlinx.coroutines.delay

@Composable
fun VodPlayerScreen(nav: Navigator, req: PlayRequest) {
    val playback = GlassApp.playback
    val exo = playback.player
    val store = GlassApp.repo.store
    val session by playback.session.collectAsState()

    var overlay by remember { mutableStateOf(true) }
    var overlayTick by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(req.startMs) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }

    fun save(markWatched: Boolean = false) {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val pos = if (markWatched) dur else exo.currentPosition.coerceIn(0, dur)
        if (pos < 5_000 && !markWatched) return
        store.saveProgress(
            WatchProgress(
                key = req.progressKey, kind = req.kind, title = req.title, subtitle = req.subtitle,
                image = req.image, positionMs = pos, durationMs = dur, updatedAt = System.currentTimeMillis(),
                refKey = req.refKey, season = req.season, episode = req.episode,
            )
        )
    }

    LaunchedEffect(Unit) { playback.playVod(req.progressKey, req.title, req.sources, req.startMs) }
    DisposableEffect(Unit) {
        onDispose {
            if (!finished) save()
            playback.stop()
        }
    }

    // Poll position for the UI, save every 15 s, detect the end.
    LaunchedEffect(Unit) {
        var lastSave = System.currentTimeMillis()
        while (true) {
            position = exo.currentPosition
            duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            playing = exo.playWhenReady
            if (exo.playbackState == Player.STATE_ENDED && !finished) {
                finished = true
                save(markWatched = true)
                nav.back()
                break
            }
            if (System.currentTimeMillis() - lastSave > 15_000) {
                save(); lastSave = System.currentTimeMillis()
            }
            delay(500)
        }
    }
    LaunchedEffect(overlay, overlayTick, playing) {
        if (overlay && playing) { delay(4_500); overlay = false }
    }

    fun poke() { overlay = true; overlayTick++ }
    fun seekBy(ms: Long) {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        exo.seekTo((exo.currentPosition + ms).coerceIn(0L, maxOf(0L, dur - 1_000)))
        poke()
    }

    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusSafely(fr) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (session?.status == PlayerController.Status.FAILED) playback.retry()
                        else exo.playWhenReady = !exo.playWhenReady
                        poke(); true
                    }
                    Key.MediaPlay -> { exo.play(); poke(); true }
                    Key.MediaPause -> { exo.pause(); poke(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { seekBy(-10_000); true }
                    Key.DirectionRight, Key.MediaFastForward -> { seekBy(30_000); true }
                    Key.DirectionUp, Key.DirectionDown, Key.Menu -> { poke(); true }
                    else -> false
                }
            }
            .focusRequester(fr)
            .focusable(),
    ) {
        VideoSurface(Modifier.fillMaxSize())

        when (session?.status) {
            PlayerController.Status.LOADING -> Box(Modifier.align(Alignment.Center).glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 18.dp, vertical = 10.dp)) {
                T("Loading… (${session?.current?.providerName ?: ""})", size = 13.sp, color = G.TextDim)
            }
            PlayerController.Status.FAILED -> Column(Modifier.align(Alignment.Center).glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                T("This title won't play right now", size = 18.sp, weight = FontWeight.SemiBold)
                T("Press OK to retry, Back to leave.", size = 12.sp, color = G.TextDim)
                session?.lastError?.let { T(it, size = 12.sp, color = Color(0xFFFFB4A8), maxLines = 2, modifier = Modifier.widthIn(max = 520.dp)) }
            }
            else -> Unit
        }

        AnimatedVisibility(visible = overlay, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                Modifier
                    .padding(horizontal = 54.dp, vertical = 50.dp)
                    .fillMaxWidth()
                    .glass(corner = 16.dp, tint = G.GlassStrong)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(req.title, size = 20.sp, weight = FontWeight.SemiBold)
                        if (req.subtitle.isNotBlank()) T(req.subtitle, size = 12.sp, color = G.TextDim)
                    }
                    Pill(if (playing) "Playing" else "Paused", size = 11.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(clockTime(position), size = 12.sp, color = G.TextDim)
                    Spacer(Modifier.width(10.dp))
                    ProgressLine(if (duration > 0) position.toFloat() / duration else 0f, Modifier.weight(1f), height = 4.dp)
                    Spacer(Modifier.width(10.dp))
                    T(if (duration > 0) clockTime(duration) else "--:--", size = 12.sp, color = G.TextDim)
                }
                Spacer(Modifier.height(6.dp))
                T("OK play/pause   ←  −10s   →  +30s", size = 11.sp, color = G.TextFaint)
            }
        }
    }
}

private fun clockTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
