package com.bscott.glasstv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.media3.common.TrackSelectionOverride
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

    var seekLabel by remember { mutableStateOf<String?>(null) }
    var seekTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(seekTick) { if (seekLabel != null) { delay(900); seekLabel = null } }
    var buttonsFocused by remember { mutableStateOf(false) }   // pills under the bar
    var iconsFocused by remember { mutableStateOf(false) }     // round icons above the bar
    var trackMenu by remember { mutableStateOf<Int?>(null) } // C.TRACK_TYPE_AUDIO / C.TRACK_TYPE_TEXT

    fun poke() { overlay = true; overlayTick++ }
    fun seekBy(ms: Long) {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        exo.seekTo((exo.currentPosition + ms).coerceIn(0L, maxOf(0L, dur - 1_000)))
        position = exo.currentPosition
        seekLabel = if (ms > 0) "+${ms / 1000}s" else "−${-ms / 1000}s"; seekTick++
        poke()
    }

    val fr = remember { FocusRequester() }
    val buttonsFr = remember { FocusRequester() }
    val iconsFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusSafely(fr) }
    // Buttons keep the overlay up while you're on them.
    LaunchedEffect(overlay, overlayTick, playing, buttonsFocused, iconsFocused, trackMenu) {
        if (overlay && playing && !buttonsFocused && !iconsFocused && trackMenu == null) { delay(4_500); overlay = false }
    }
    val title = com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle(req.title)
    val logo = GlassApp.repo.tmdb.collectAsState().value[req.refKey]?.logo

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (buttonsFocused) {
                    // On the pills: Up goes back to scrubbing, everything else is normal navigation.
                    return@onKeyEvent if (e.key == Key.DirectionUp) { requestFocusSafely(fr); poke(); true } else { poke(); false }
                }
                if (iconsFocused) {
                    return@onKeyEvent if (e.key == Key.DirectionDown) { requestFocusSafely(fr); poke(); true } else { poke(); false }
                }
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
                    Key.DirectionDown -> {
                        if (overlay) requestFocusSafely(buttonsFr)
                        poke(); true
                    }
                    Key.DirectionUp -> {
                        if (overlay) requestFocusSafely(iconsFr)
                        poke(); true
                    }
                    Key.Menu -> { poke(); true }
                    else -> false
                }
            }
            .focusRequester(fr)
            .focusable(),
    ) {
        VideoSurface(Modifier.fillMaxSize())

        when (session?.status) {
            PlayerController.Status.LOADING -> Box(Modifier.align(Alignment.Center).glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 18.dp, vertical = 10.dp)) {
                T("Loading…", size = 13.sp, color = G.TextDim)
            }
            PlayerController.Status.FAILED -> Column(Modifier.align(Alignment.Center).glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                T("This title won't play right now", size = 18.sp, weight = FontWeight.SemiBold)
                T("Press OK to retry, Back to leave.", size = 12.sp, color = G.TextDim)
                session?.lastError?.let { T(it, size = 12.sp, color = Color(0xFFFFB4A8), maxLines = 2, modifier = Modifier.widthIn(max = 520.dp)) }
            }
            else -> Unit
        }

        // Paused: a quiet glass play symbol in the middle (tvOS style).
        AnimatedVisibility(
            visible = !playing && session?.status != PlayerController.Status.FAILED && session?.status != PlayerController.Status.LOADING,
            enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center),
        ) {
            Box(Modifier.size(76.dp).clip(CircleShape).glass(corner = 38.dp, tint = Color(0x55000000)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Paused", tint = Color.White, modifier = Modifier.size(40.dp))
            }
        }

        AnimatedVisibility(visible = overlay, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000), Color(0xDD000000))))) {
                Column(Modifier.fillMaxWidth().padding(start = 60.dp, end = 60.dp, top = 120.dp, bottom = 34.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            if (req.subtitle.isNotBlank()) T(req.subtitle, size = 13.sp, weight = FontWeight.SemiBold, color = Color(0xCCFFFFFF), shadow = ArtShadow)
                            Spacer(Modifier.height(4.dp))
                            if (logo != null) {
                                coil.compose.AsyncImage(
                                    model = logo, contentDescription = title, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                    alignment = Alignment.CenterStart, modifier = Modifier.height(54.dp).widthIn(max = 340.dp),
                                )
                            } else {
                                T(title, size = 30.sp, weight = FontWeight.Bold, shadow = ArtShadow, maxLines = 1)
                            }
                        }
                        // Round glass icons on the right, as on tvOS (press Up to reach them).
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.onFocusChanged { iconsFocused = it.hasFocus }) {
                            RoundIconButton(Icons.Filled.ClosedCaption, "Subtitles", iconsFr) { trackMenu = C.TRACK_TYPE_TEXT }
                            RoundIconButton(Icons.Filled.GraphicEq, "Audio") { trackMenu = C.TRACK_TYPE_AUDIO }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Scrubber(position, duration, seekLabel)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.onFocusChanged { buttonsFocused = it.hasFocus },
                        ) {
                            RoundIconButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", buttonsFr) { exo.playWhenReady = !exo.playWhenReady; poke() }
                            PillButton("Start over", Icons.Filled.Replay, { exo.seekTo(0); exo.play(); poke() }, height = 34.dp)
                        }
                        Spacer(Modifier.weight(1f))
                        if (duration > 0) {
                            val endsAt = System.currentTimeMillis() + (duration - position).coerceAtLeast(0)
                            T("Ends at " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(endsAt)), size = 12.sp, color = G.TextDim)
                        }
                    }
                }
            }
        }
    }

    trackMenu?.let { type ->
        val back = if (type == C.TRACK_TYPE_TEXT || type == C.TRACK_TYPE_AUDIO) iconsFr else buttonsFr
        val options = trackOptions(exo, type)
        OptionsDialog(
            title = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles",
            subtitle = if (options.size <= (if (type == C.TRACK_TYPE_TEXT) 1 else 0)) "This title doesn't offer any others." else null,
            options = options.map { (label, apply) -> MenuOption(label, null) { apply(); trackMenu = null; poke() } },
            onDismiss = { trackMenu = null; requestFocusSafely(back) },
        )
    }
}

@Composable
private fun RoundIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, focusRequester: FocusRequester? = null, onClick: () -> Unit) {
    FocusCard(onClick = onClick, focusRequester = focusRequester, corner = 20.dp, tint = Color(0x33FFFFFF), focusedScale = 1.1f, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = label, tint = tvTint(), modifier = Modifier.align(Alignment.Center).size(20.dp))
    }
}

/** tvOS-style progress: thin bar, elapsed time riding under the playhead, time left on the right. */
@Composable
private fun Scrubber(position: Long, duration: Long, seekLabel: String?) {
    val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth
        Column {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x40FFFFFF))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Color.White))
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth()) {
                val label = clockTime(position)
                val x = (w * frac - 24.dp).coerceIn(0.dp, (w - 150.dp).coerceAtLeast(0.dp))
                Row(Modifier.offset(x = x), verticalAlignment = Alignment.CenterVertically) {
                    T(label, size = 12.sp, weight = FontWeight.SemiBold)
                    if (seekLabel != null) { Spacer(Modifier.width(8.dp)); T(seekLabel, size = 12.sp, color = G.TextDim) }
                }
                T(if (duration > 0) "−" + clockTime(duration - position) else "--:--", size = 12.sp, color = G.TextDim, modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

/** Audio or subtitle choices from the stream itself (label, apply). */
private fun trackOptions(exo: androidx.media3.exoplayer.ExoPlayer, type: Int): List<Pair<String, () -> Unit>> {
    val out = ArrayList<Pair<String, () -> Unit>>()
    if (type == C.TRACK_TYPE_TEXT) {
        out.add("Off" to {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        })
    }
    for (g in exo.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val lang = f.language?.let { java.util.Locale(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != it } ?: it.uppercase() }
            val extra = when {
                type == C.TRACK_TYPE_AUDIO && f.channelCount >= 6 -> "5.1"
                type == C.TRACK_TYPE_AUDIO && f.channelCount == 2 -> "Stereo"
                else -> null
            }
            val label = listOfNotNull(f.label ?: lang ?: "Track ${out.size + 1}", extra).joinToString(" · ") + if (g.isTrackSelected(i)) "  ✓" else ""
            val override = TrackSelectionOverride(g.mediaTrackGroup, i)
            out.add(label to {
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(override)
                    .build()
            })
        }
    }
    return out
}

private fun clockTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
