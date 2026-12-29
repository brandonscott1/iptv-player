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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import com.bscott.glasstv.player.SubtitleTracks
import com.bscott.glasstv.player.TextTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import androidx.compose.ui.text.withStyle

@Composable
fun VodPlayerScreen(nav: Navigator, req: PlayRequest) {
    val playback = GlassApp.playback
    val exo = playback.player
    val store = GlassApp.repo.store
    val session by playback.session.collectAsState()
    // Kids profiles get the YouTube Kids-style controls and "Up next" (same playback underneath).
    val kids = remember { store.active.value.kids }
    var kidsFocused by remember { mutableStateOf(false) }
    var kidsEnded by remember { mutableStateOf(false) }
    val kidsPlayFr = remember { FocusRequester() }
    val kidsNextFr = remember { FocusRequester() }

    var overlay by remember { mutableStateOf(true) }
    var overlayTick by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(req.startMs) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }

    fun save(markWatched: Boolean = false) {
        if (req.kind == "catchup") return // archives expire: not for Continue Watching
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

    SafeEffect(Unit) {
        // The profile's languages: preferred audio, subtitles on in a language or off.
        val subs = store.preferredSubtitles
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredAudioLanguage(store.preferredAudio)
            .setPreferredTextLanguage(subs)
            // Files mark the "forced" track (foreign speech only) as the default: don't let that win.
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subs == null)
            .build()
        playback.playVod(req.progressKey, req.title, req.sources, req.startMs)
    }

    // Episodes: skip intro/recap (community timestamps) and the next episode.
    val repo = GlassApp.repo
    val series = remember { if (req.kind == "episode") repo.catalogue.value.seriesByKey[req.refKey] else null }
    val segments by safeState<com.bscott.glasstv.data.EpisodeSegments?>(null) {
        if (req.kind != "episode") return@safeState
        // Wait (briefly) for the video's length: it lets TheIntroDB match the exact release.
        var waited = 0
        while (waited < 8_000 && (exo.duration == C.TIME_UNSET || exo.duration <= 0)) { delay(250); waited += 250 }
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        value = runCatching { repo.episodeSegments(series, repo.tmdb.value[req.refKey]?.id, req.season, req.episode, dur) }.getOrNull()
    }
    val nextEp by safeState<com.bscott.glasstv.data.Episode?>(null) {
        if (series != null) value = runCatching { repo.nextEpisode(series, req.season, req.episode) }.getOrNull()
    }
    var nextCancelled by remember { mutableStateOf(false) }

    fun playNext() {
        val ep = nextEp ?: return
        finished = true
        save(markWatched = true)
        nav.replace(
            Route.Play(
                PlayRequest(
                    progressKey = ep.key, kind = "episode", title = req.title,
                    subtitle = "S${ep.season} E${ep.episode} · ${ep.title}",
                    image = ep.image ?: req.image, sources = listOf(ep.source), refKey = req.refKey,
                    season = ep.season, episode = ep.episode, startMs = 0,
                )
            )
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            if (!finished) save()
            playback.stop()
        }
    }

    // Poll position for the UI, save every 15 s, detect the end.
    SafeEffect(Unit) {
        var lastSave = System.currentTimeMillis()
        while (true) {
            position = exo.currentPosition
            duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            playing = exo.playWhenReady
            if (exo.playbackState == Player.STATE_ENDED && !finished) {
                if (nextEp != null && store.autoplayNext && !nextCancelled) { playNext(); break }
                finished = true
                save(markWatched = true)
                if (kids) { kidsEnded = true; break } // stay for the big "Up next" tiles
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
    SafeEffect(seekTick) { if (seekLabel != null) { delay(900); seekLabel = null } }
    var buttonsFocused by remember { mutableStateOf(false) }   // pills under the bar
    var iconsFocused by remember { mutableStateOf(false) }     // round icons above the bar
    var trackMenu by remember { mutableStateOf<Int?>(null) } // C.TRACK_TYPE_AUDIO / C.TRACK_TYPE_TEXT
    // X-Ray: the cast panel (pauses while open, resumes if it was playing).
    var xray by remember { mutableStateOf(false) }
    var pictureOpen by remember { mutableStateOf(false) }
    // Every video starts on Best fit.
    SafeEffect(req.progressKey) { PictureSize.mode = PictureSize.Mode.FIT }
    var xrayResume by remember { mutableStateOf(false) }
    var xraySeen by remember { mutableStateOf(false) }

    // ---- Online subtitles (Wyzie Subs), drawn by the app over the video ----
    val scope = rememberSafeScope()
    val canFindOnline = req.kind == "movie" || req.kind == "episode"
    var cues by remember { mutableStateOf<List<com.bscott.glasstv.data.Cue>?>(null) }
    var cueSource by remember { mutableStateOf<com.bscott.glasstv.data.OnlineSub?>(null) }
    var subOffset by remember { mutableLongStateOf(0L) }
    var onlineList by remember { mutableStateOf<List<com.bscott.glasstv.data.OnlineSub>?>(null) }
    var timingOpen by remember { mutableStateOf(false) }
    var subScale by remember { androidx.compose.runtime.mutableDoubleStateOf(1.0) } // frame-rate drift fix (25 ↔ 23.976 fps)
    var subSize by remember { mutableIntStateOf(store.subtitleSize) }
    var cue by remember { mutableStateOf<com.bscott.glasstv.data.Cue?>(null) }
    var candidates by remember { mutableStateOf<List<com.bscott.glasstv.data.OnlineSub>>(emptyList()) }
    fun durationMs() = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
    fun ownSubs() = SubtitleTracks.read(exo.currentTracks)
    /** The video's own track that Halo picked by itself (null once you choose one, or online ones are on). */
    var ownTrack by remember { mutableStateOf<TextTrack?>(null) }
    fun useOwn(t: TextTrack) {
        val g = exo.currentTracks.groups.getOrNull(t.group) ?: return
        cues = null; cueSource = null
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, t.index))
            .build()
    }
    /** Nothing complete to show: use what there is, and say so rather than leave you wondering. */
    fun noFullSubs(why: String?) {
        com.bscott.glasstv.data.Diag.log("Subtitles", "${req.title}: ${why ?: "nothing complete found online"}")
        val partial = SubtitleTracks.fallback(ownSubs(), repo.subtitleLanguage())
        if (partial != null) { useOwn(partial); playback.notify("Couldn't find full subtitles – these may miss some lines") }
        else playback.notify(why ?: "No subtitles found for this title")
    }
    fun applySubs(sub: com.bscott.glasstv.data.OnlineSub, list: List<com.bscott.glasstv.data.Cue>, quiet: Boolean) {
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        cues = list; cueSource = sub; subOffset = 0; subScale = 1.0
        ownTrack = null
        store.preferredSubtitles = repo.subtitleLanguage() // next time they load by themselves
        if (!quiet) playback.notify("Subtitles on · ${sub.source ?: "online"}")
    }
    /** Loads [sub]; if it only covers part of the dialogue (forced/foreign-only), moves on to the next file. */
    fun useOnline(sub: com.bscott.glasstv.data.OnlineSub, quiet: Boolean = false) {
        scope.launch {
            val rest = candidates.dropWhile { it != sub }.drop(1)
            for (s in listOf(sub) + rest.take(3)) {
                val list = runCatching { repo.loadSubtitle(s) }.getOrNull() ?: continue
                if (list.isEmpty()) continue
                if (com.bscott.glasstv.data.SubtitleParser.looksPartial(list, durationMs())) {
                    if (!quiet) playback.notify("That file only has some of the lines – trying the next one")
                    continue
                }
                applySubs(s, list, quiet)
                return@launch
            }
            playback.notify("Couldn't find complete subtitles – try another from the list")
        }
    }
    /** Of the best three regular files, the most complete one. */
    suspend fun mostComplete(list: List<com.bscott.glasstv.data.OnlineSub>): Pair<com.bscott.glasstv.data.OnlineSub, List<com.bscott.glasstv.data.Cue>>? {
        val pool = list.filter { !it.forced && !it.hearingImpaired }.take(3).ifEmpty { list.take(3) }
        var best: Pair<com.bscott.glasstv.data.OnlineSub, List<com.bscott.glasstv.data.Cue>>? = null
        for (s in pool) {
            val cs = runCatching { repo.loadSubtitle(s) }.getOrNull() ?: continue
            if (cs.isEmpty() || com.bscott.glasstv.data.SubtitleParser.looksPartial(cs, durationMs())) continue
            if (best == null || cs.size > best.second.size) best = s to cs
        }
        return best
    }
    fun autoPick(list: List<com.bscott.glasstv.data.OnlineSub>) {
        scope.launch {
            val best = mostComplete(list)
            ensureActive() // left the video while it was looking
            if (best != null) applySubs(best.first, best.second, quiet = true) else noFullSubs(null)
        }
    }
    fun searchOnline(auto: Boolean) {
        if (!auto) playback.notify("Searching for subtitles…")
        scope.launch {
            runCatching { repo.onlineSubtitles(req.kind, req.refKey, req.season, req.episode) }
                .onSuccess { list ->
                    candidates = list
                    when {
                        auto -> autoPick(list)
                        list.isEmpty() -> playback.notify("No subtitles found for this title")
                        else -> onlineList = list
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) return@onFailure
                    if (!auto) playback.notify(e.message ?: "Couldn't search for subtitles") else noFullSubs(e.message)
                }
        }
    }
    /** The video's own full track in your language if it has one, otherwise the most complete file online. */
    fun autoSubtitles() {
        val lang = repo.subtitleLanguage()
        val own = ownSubs()
        val full = SubtitleTracks.full(own, lang)
        com.bscott.glasstv.data.Diag.log("Subtitles", "${req.title}: ${SubtitleTracks.describe(own)}. Using ${full?.let { it.label ?: it.language } ?: "online ones"}")
        when {
            full != null -> { useOwn(full); ownTrack = full }
            canFindOnline && repo.hasSubtitleKey -> searchOnline(auto = true)
            else -> SubtitleTracks.fallback(own, lang)?.let(::useOwn)
        }
    }
    // Subtitles switched on for this profile: choose them once the video's own tracks are known.
    SafeEffect(Unit) {
        if (store.preferredSubtitles == null) return@SafeEffect
        var waited = 0
        while (waited < 30_000 && exo.playbackState != Player.STATE_READY) { delay(250); waited += 250 }
        autoSubtitles()
    }
    // Some partial tracks aren't labelled as partial. While one Halo picked is on, count its lines;
    // if there are few, compare with the full subtitles online for the same two minutes.
    SafeEffect(ownTrack) {
        if (ownTrack == null || !canFindOnline || !repo.hasSubtitleKey) return@SafeEffect
        var lines = 0
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) { if (cueGroup.cues.isNotEmpty()) lines++ }
        }
        exo.addListener(listener)
        try {
            var online: Pair<com.bscott.glasstv.data.OnlineSub, List<com.bscott.glasstv.data.Cue>>? = null
            var from = exo.currentPosition
            var last = from
            while (true) {
                delay(2_000)
                val now = exo.currentPosition
                if (now < last || now - last > 6_000) { from = now; lines = 0 } // skipped: start counting again
                last = now
                if (now - from < 120_000) continue
                if (SubtitleTracks.quiet(lines, now - from)) {
                    val o = online ?: runCatching { repo.onlineSubtitles(req.kind, req.refKey, req.season, req.episode) }.getOrNull()
                        ?.let { candidates = it; mostComplete(it) } ?: break // nothing to compare with
                    online = o
                    val expected = o.second.count { it.startMs in from..now }
                    if (SubtitleTracks.missingLines(lines, expected)) {
                        com.bscott.glasstv.data.Diag.log("Subtitles", "${req.title}: the video's own track showed $lines lines in ${(now - from) / 1000}s, the full one has $expected. Switched")
                        applySubs(o.first, o.second, quiet = true)
                        playback.notify("The video's own subtitles were missing lines – switched to full ones")
                        break
                    }
                }
                from = now; lines = 0
            }
        } finally {
            exo.removeListener(listener)
        }
    }
    SafeEffect(cues, subOffset, subScale) {
        val c = cues ?: run { cue = null; return@SafeEffect }
        while (true) {
            val t = ((exo.currentPosition - subOffset) * subScale).toLong()
            val now = com.bscott.glasstv.data.SubtitleParser.at(c, t)
            if (now != cue) cue = now
            delay(50)
        }
    }

    fun poke() { overlay = true; overlayTick++ }
    fun seekBy(ms: Long) {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        exo.seekTo((exo.currentPosition + ms).coerceIn(0L, maxOf(0L, dur - 1_000)))
        position = exo.currentPosition
        seekLabel = if (ms > 0) "+${ms / 1000}s" else "−${-ms / 1000}s"; seekTick++
        poke()
    }

    // ---- Scrubbing: Left/Right move a marker (faster the longer you hold) with the time above it;
    // the video jumps there when you stop (or press OK). Back cancels.
    var scrubTo by remember { mutableStateOf<Long?>(null) }
    var scrubFrom by remember { mutableLongStateOf(0L) }
    var scrubResume by remember { mutableStateOf(false) }
    var scrubTick by remember { mutableIntStateOf(0) }
    fun scrubStep(repeat: Int, forward: Boolean): Long {
        val s = when {
            repeat == 0 -> if (forward) 30_000L else 10_000L
            repeat < 10 -> 15_000L
            repeat < 25 -> 30_000L
            else -> 60_000L
        }
        return if (forward) s else -s
    }
    fun scrubBy(ms: Long) {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        if (dur == null) { seekBy(ms); return }
        if (scrubTo == null) {
            scrubFrom = exo.currentPosition
            scrubResume = exo.playWhenReady
            exo.pause()
        }
        val t = ((scrubTo ?: scrubFrom) + ms).coerceIn(0L, maxOf(0L, dur - 1_000))
        scrubTo = t
        scrubTick++
        poke()
    }
    fun endScrub(to: Long) {
        exo.seekTo(to)
        position = to
        if (scrubResume) exo.play()
        scrubTo = null
        poke()
    }
    fun commitScrub() { scrubTo?.let { endScrub(it) } }
    fun cancelScrub() { if (scrubTo != null) endScrub(scrubFrom) }
    // Stopped pressing: go there.
    SafeEffect(scrubTick) { if (scrubTo != null) { delay(1_600); commitScrub() } }
    androidx.activity.compose.BackHandler(enabled = scrubTo != null) { cancelScrub() }

    // ---- Match frame rate: switch the TV's refresh rate to the video's (24p films at 23.976 Hz
    // instead of 60 Hz) so motion doesn't judder. The TV blanks for a moment, so playback
    // pauses while it switches. Back to the normal mode when the player closes.
    MatchFrameRate(exo, req.progressKey, pauseWhileSwitching = true)

    val fr = remember { FocusRequester() }
    val buttonsFr = remember { FocusRequester() }
    val iconsFr = remember { FocusRequester() }
    SafeEffect(Unit) { requestFocusSafely(fr) }
    // Buttons keep the overlay up while you're on them.
    SafeEffect(overlay, overlayTick, playing, buttonsFocused, iconsFocused, trackMenu, onlineList, timingOpen, pictureOpen) {
        if (overlay && playing && !buttonsFocused && !iconsFocused && trackMenu == null && onlineList == null && !timingOpen && !pictureOpen) { delay(4_500); overlay = false }
    }
    // Kids: controls take focus when shown; hidden again, the video does.
    SafeEffect(overlay, kidsEnded) {
        if (!kids || kidsEnded) return@SafeEffect
        withFrameNanos { }
        if (overlay) requestFocusSafely(kidsPlayFr) else requestFocusSafely(fr)
    }
    // Back on the subtitles button once the timing menu closes.
    var timingSeen by remember { mutableStateOf(false) }
    SafeEffect(timingOpen) {
        if (timingOpen) timingSeen = true
        else if (timingSeen) { withFrameNanos { }; requestFocusSafely(iconsFr) }
    }
    val title = com.bscott.glasstv.data.ChannelMatcher.displayTitle(req.title)
    // "Skip intro"/"Skip recap" while inside one (until 1.5s before its end).
    val skipOffer: Pair<String, com.bscott.glasstv.data.Segment>? = segments?.let { s ->
        listOfNotNull(s.recap?.let { "Skip recap" to it }, s.intro?.let { "Skip intro" to it })
            .firstOrNull { (_, g) -> position >= g.startMs && position < g.endMs - 1_500 }
    }
    // Next episode: from the end credits (community timestamp) or the last 25 seconds.
    val creditsAt = segments?.outro?.startMs?.takeIf { duration == 0L || it < duration } ?: (duration - 25_000)
    val showNext = nextEp != null && store.autoplayNext && !nextCancelled && duration > 60_000 && position >= creditsAt
    var countdown by remember { mutableIntStateOf(10) }
    SafeEffect(showNext) {
        if (!showNext) return@SafeEffect
        countdown = 10
        while (countdown > 0) { delay(1_000); if (exo.playWhenReady) countdown-- }
        playNext()
    }
    androidx.activity.compose.BackHandler(enabled = showNext) { nextCancelled = true }
    androidx.activity.compose.BackHandler(enabled = xray) {
        xray = false
        if (xrayResume) exo.play()
    }
    SafeEffect(xray) {
        if (xray) xraySeen = true
        else if (xraySeen) { withFrameNanos { }; requestFocusSafely(iconsFr); poke() }
    }
    val logo = GlassApp.repo.tmdb.collectAsState().value[req.refKey]?.logo

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (xray) return@onKeyEvent false // moving around the cast panel
                if (kids) {
                    // On the big buttons or Up next tiles: normal navigation.
                    if (kidsFocused) { poke(); return@onKeyEvent false }
                    return@onKeyEvent when (e.key) {
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            val skip = skipOffer
                            when {
                                skip != null -> { exo.seekTo(skip.second.endMs); position = skip.second.endMs }
                                session?.status == PlayerController.Status.FAILED -> playback.retry()
                                else -> poke()
                            }
                            true
                        }
                        Key.MediaPlayPause, Key.Spacebar -> { exo.playWhenReady = !exo.playWhenReady; poke(); true }
                        Key.MediaPlay -> { exo.play(); poke(); true }
                        Key.MediaPause -> { exo.pause(); poke(); true }
                        Key.MediaRewind -> { seekBy(-10_000); true }
                        Key.MediaFastForward -> { seekBy(10_000); true }
                        Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.Menu -> { poke(); true }
                        else -> false
                    }
                }
                if (buttonsFocused) {
                    // On the pills: Up goes back to scrubbing, everything else is normal navigation.
                    return@onKeyEvent if (e.key == Key.DirectionUp) { requestFocusSafely(fr); poke(); true } else { poke(); false }
                }
                if (iconsFocused) {
                    return@onKeyEvent if (e.key == Key.DirectionDown) { requestFocusSafely(fr); poke(); true } else { poke(); false }
                }
                if (scrubTo != null) when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar, Key.MediaPlay -> { commitScrub(); return@onKeyEvent true }
                    Key.MediaPause -> { scrubResume = false; commitScrub(); return@onKeyEvent true }
                    else -> {}
                }
                if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) {
                    skipOffer?.let { (_, seg) -> exo.seekTo(seg.endMs); position = seg.endMs; return@onKeyEvent true }
                    if (showNext) { playNext(); return@onKeyEvent true }
                }
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (session?.status == PlayerController.Status.FAILED) playback.retry()
                        else exo.playWhenReady = !exo.playWhenReady
                        poke(); true
                    }
                    Key.MediaPlay -> { exo.play(); poke(); true }
                    Key.MediaPause -> { exo.pause(); poke(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { scrubBy(scrubStep(e.nativeKeyEvent.repeatCount, false)); true }
                    Key.DirectionRight, Key.MediaFastForward -> { scrubBy(scrubStep(e.nativeKeyEvent.repeatCount, true)); true }
                    Key.DirectionDown -> {
                        if (scrubTo != null) return@onKeyEvent true
                        if (overlay) requestFocusSafely(buttonsFr)
                        poke(); true
                    }
                    Key.DirectionUp -> {
                        if (scrubTo != null) return@onKeyEvent true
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

        if (kids) when (session?.status) {
            PlayerController.Status.LOADING -> KidsStatus("Getting it ready…", null, Modifier.align(Alignment.TopCenter).padding(top = 150.dp))
            PlayerController.Status.FAILED -> KidsStatus("Oops! This one won't play", "Press the big yellow button to try again", Modifier.align(Alignment.TopCenter).padding(top = 150.dp))
            else -> Unit
        } else when (session?.status) {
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

        // Online subtitles, Netflix-style: white, outlined with a drop shadow, lifted above the controls.
        cue?.let { c ->
            NetflixSubtitle(
                raw = c.text, size = subSize,
                modifier = if (c.top) Modifier.align(Alignment.TopCenter).padding(start = 140.dp, end = 140.dp, top = 56.dp)
                else Modifier.align(Alignment.BottomCenter).padding(start = 140.dp, end = 140.dp, bottom = if (overlay) 210.dp else 58.dp),
            )
        }

        // Skip intro / recap: bottom-right, already "selected" — OK skips.
        AnimatedVisibility(
            visible = skipOffer != null && !showNext, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 60.dp, bottom = if (overlay) 196.dp else 60.dp),
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(22.dp)).background(Color.White).padding(horizontal = 20.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T(skipOffer?.first ?: "Skip intro", size = 15.sp, weight = FontWeight.SemiBold, color = Color(0xFF0B0D12))
                Spacer(Modifier.width(10.dp))
                T("OK", size = 11.sp, weight = FontWeight.Bold, color = Color(0xFF0B0D12).copy(alpha = 0.55f))
            }
        }

        // Next episode, Netflix-style: counts down, OK plays now, Back keeps watching the credits.
        AnimatedVisibility(
            visible = showNext && !kids, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 60.dp, bottom = if (overlay) 196.dp else 60.dp),
        ) {
            val ep = nextEp
            Column(Modifier.widthIn(max = 380.dp).glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 18.dp, vertical = 14.dp)) {
                T("Next episode", size = 12.sp, weight = FontWeight.SemiBold, color = G.TextDim)
                if (ep != null) T("S${ep.season} E${ep.episode} · ${ep.title}", size = 16.sp, weight = FontWeight.SemiBold, maxLines = 2)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color(0xFF0B0D12), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        T("Play in ${countdown}s", size = 13.sp, weight = FontWeight.SemiBold, color = Color(0xFF0B0D12))
                    }
                    Spacer(Modifier.width(12.dp))
                    T("OK play now · Back cancel", size = 11.sp, color = G.TextDim)
                }
            }
        }

        // Paused: a quiet glass play symbol in the middle (tvOS style).
        AnimatedVisibility(
            visible = !kids && !playing && session?.status != PlayerController.Status.FAILED && session?.status != PlayerController.Status.LOADING,
            enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center),
        ) {
            Box(Modifier.size(76.dp).clip(CircleShape).glass(corner = 38.dp, tint = Color(0x55000000)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Paused", tint = Color.White, modifier = Modifier.size(40.dp))
            }
        }

        if (kids) {
            val upNext = showNext || kidsEnded
            AnimatedVisibility(visible = overlay && !upNext, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                KidsPlayerControls(
                    title = title,
                    subtitle = if (req.kind == "episode") "Series ${req.season} · Episode ${req.episode}" else null,
                    playing = playing, position = position, duration = duration,
                    subtitlesOn = if (ownSubs().isNotEmpty() || (canFindOnline && repo.hasSubtitleKey)) (cues != null || store.preferredSubtitles != null) else null,
                    playFocus = kidsPlayFr,
                    onActivity = { poke() },
                    onFocusedChange = { kidsFocused = it },
                    onPlayPause = {
                        if (session?.status == PlayerController.Status.FAILED) playback.retry() else exo.playWhenReady = !exo.playWhenReady
                    },
                    onSeek = { seekBy(it) },
                    onSubtitles = {
                        if (cues != null || store.preferredSubtitles != null) {
                            store.preferredSubtitles = null; cues = null; cueSource = null; ownTrack = null
                            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                            playback.notify("Subtitles off")
                        } else {
                            store.preferredSubtitles = repo.subtitleLanguage()
                            playback.notify("Subtitles on")
                            autoSubtitles()
                        }
                    },
                )
            }
            AnimatedVisibility(visible = upNext, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                KidsUpNext(
                    heading = if (showNext) "Up next" else "What's next?",
                    picks = kidsPicks(nav, req, if (kidsEnded) nextEp else null) { if (showNext && nextEp != null) playNext() },
                    countdown = if (showNext) countdown else null,
                    firstFocus = kidsNextFr,
                    onFocusedChange = { kidsFocused = it },
                )
            }
            SafeEffect(upNext) { if (upNext) { withFrameNanos { }; requestFocusSafely(kidsNextFr) } }
        }

        AnimatedVisibility(visible = xray, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            XRayPanel(req, nav)
        }

        AnimatedVisibility(visible = overlay && !kids && !xray, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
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
                            RoundIconButton(Icons.Filled.AspectRatio, "Picture size") { pictureOpen = true }
                            val sleepEnds by com.bscott.glasstv.player.SleepTimer.endsAt.collectAsState()
                            RoundIconButton(Icons.Filled.Bedtime, if (sleepEnds == null) "Sleep timer" else com.bscott.glasstv.player.SleepTimer.label()) {
                                GlassApp.playback.notify(com.bscott.glasstv.player.SleepTimer.cycle()); poke()
                            }
                            if (canFindOnline) RoundIconButton(Icons.Filled.People, "Cast") {
                                xrayResume = exo.playWhenReady
                                exo.pause()
                                xray = true
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    val shownAt = scrubTo ?: position
                    Scrubber(
                        shownAt, duration,
                        scrubTo?.let { (if (it >= scrubFrom) "+" else "−") + clockTime(kotlin.math.abs(it - scrubFrom)) } ?: seekLabel,
                        scrubbing = scrubTo != null,
                        active = !buttonsFocused && !iconsFocused && trackMenu == null && onlineList == null && !timingOpen && !pictureOpen,
                    )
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
        val base = trackOptions(exo, type, store)
        val options: List<Pair<String, () -> Unit>> = if (type != C.TRACK_TYPE_TEXT) base else buildList {
            // Choosing Off or one of the stream's own tracks turns online subtitles off.
            base.forEach { (label, apply) -> add(label to { apply(); cues = null; cueSource = null; ownTrack = null }) }
            cueSource?.let { s ->
                add("Online · ${s.label}  ✓" to {})
                add("Subtitle timing (${offsetLabel(subOffset)}${if (subScale != 1.0) ", drift fixed" else ""})" to { timingOpen = true })
                add("Text size: ${SUB_SIZE_NAMES[subSize]}" to { subSize = (subSize + 1) % 3; store.subtitleSize = subSize; playback.notify("Subtitle size: ${SUB_SIZE_NAMES[subSize]}") })
            }
            if (canFindOnline) add(
                (if (repo.hasSubtitleKey) "Find subtitles online…" else "Find subtitles online (needs a key)") to {
                    if (repo.hasSubtitleKey) searchOnline(auto = false)
                    else playback.notify("Add a Wyzie Subs key in Settings → Online subtitles")
                }
            )
        }
        OptionsDialog(
            title = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles",
            subtitle = if (base.size <= (if (type == C.TRACK_TYPE_TEXT) 1 else 0)) (if (type == C.TRACK_TYPE_TEXT) "This title has no subtitles of its own." else "This title doesn't offer any others.") else null,
            options = options.map { (label, apply) -> MenuOption(label, null) { apply(); trackMenu = null; poke() } },
            onDismiss = { trackMenu = null; requestFocusSafely(back) },
        )
    }

    if (pictureOpen) PictureSizeDialog { pictureOpen = false; requestFocusSafely(iconsFr) }
    onlineList?.let { list ->
        OptionsDialog(
            title = "Subtitles online",
            subtitle = "${list.size} found · best match first",
            options = list.take(6).map { sub -> MenuOption(sub.label, null) { useOnline(sub); poke() } },
            onDismiss = { onlineList = null; requestFocusSafely(iconsFr) },
        )
    }
    if (timingOpen) {
        OptionsDialog(
            title = "Subtitle timing: ${offsetLabel(subOffset)}",
            subtitle = "Lines appearing too early? Choose Later.",
            options = listOf(
                MenuOption("Earlier (−0.5s)") { subOffset -= 500; timingOpen = true },
                MenuOption("Later (+0.5s)") { subOffset += 500; timingOpen = true },
                MenuOption("Fix: lines get later and later") { subScale = 25.0 / 23.976; timingOpen = true },
                MenuOption("Fix: lines get earlier and earlier") { subScale = 23.976 / 25.0; timingOpen = true },
                MenuOption("Reset") { subOffset = 0; subScale = 1.0; timingOpen = true },
            ),
            onDismiss = { timingOpen = false },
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
private fun Scrubber(
    position: Long, duration: Long, seekLabel: String?,
    scrubbing: Boolean = false,
    active: Boolean = false,
) {
    val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val density = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth
        Column {
            if (scrubbing) {
                // The time you're on, floating above the marker (takes no space).
                val cardW = 110.dp
                val x = (w * frac - cardW / 2).coerceIn(0.dp, (w - cardW).coerceAtLeast(0.dp))
                Box(
                    Modifier.layout { m, _ ->
                        val p = m.measure(androidx.compose.ui.unit.Constraints())
                        layout(0, 0) { p.place(with(density) { x.roundToPx() }, -p.height - with(density) { 14.dp.roundToPx() }) }
                    },
                ) {
                    Box(Modifier.width(cardW), contentAlignment = Alignment.Center) {
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xE6FFFFFF)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                            T(clockTime(position), size = 14.sp, weight = FontWeight.Bold, color = Color.Black)
                        }
                    }
                }
            }
            // Selected (Left/Right scrub): thicker bar, bright fill and a round playhead.
            // Not selected (you're on the buttons): thin, dimmer, no playhead.
            val barH by androidx.compose.animation.core.animateDpAsState(if (active) 10.dp else 4.dp, label = "bar")
            Box(Modifier.fillMaxWidth().height(22.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(barH).clip(RoundedCornerShape(barH / 2)).background(Color(if (active) 0x59FFFFFF else 0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(if (active) Color.White else Color(0xB3FFFFFF)))
                }
                if (active) {
                    Box(
                        Modifier.offset(x = (w * frac - 11.dp).coerceIn(0.dp, (w - 22.dp).coerceAtLeast(0.dp)))
                            .size(22.dp).clip(CircleShape).background(Color(0x40FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(16.dp).clip(CircleShape).background(Color.White))
                    }
                }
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
private fun trackOptions(exo: androidx.media3.exoplayer.ExoPlayer, type: Int, store: com.bscott.glasstv.data.Store): List<Pair<String, () -> Unit>> {
    val out = ArrayList<Pair<String, () -> Unit>>()
    if (type == C.TRACK_TYPE_TEXT) {
        out.add("Off" to {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            store.preferredSubtitles = null // remembered for this profile
        })
    }
    for (g in exo.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val sub = if (type == C.TRACK_TYPE_TEXT) SubtitleTracks.of(f, 0, i) ?: continue else null
            val lang = f.language?.let { java.util.Locale(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != it } ?: it.uppercase() }
            val extra = when {
                sub?.partial == true -> "some lines only"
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
                // Remembered for this profile: next time this language is picked automatically.
                f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
                    if (type == C.TRACK_TYPE_AUDIO) store.preferredAudio = code else store.preferredSubtitles = code
                }
            })
        }
    }
    return out
}

/**
 * Kids "Up next": the next episode (playing it now), or the next episode after the end, then a
 * few more kid-safe shows or films (not this one, not already finished).
 */
@Composable
private fun kidsPicks(nav: Navigator, req: PlayRequest, nextAfterEnd: com.bscott.glasstv.data.Episode?, playNextNow: () -> Unit): List<KidsPick> {
    val repo = GlassApp.repo
    val cat = repo.visible.collectAsState().value
    val progress = repo.store.progress.collectAsState().value
    val tmdb = repo.tmdb.collectAsState().value
    val series = if (req.kind == "episode") cat.seriesByKey[req.refKey] else null
    val next = remember(req.progressKey) { mutableStateOf<com.bscott.glasstv.data.Episode?>(null) }
    SafeEffect(req.progressKey) {
        if (series != null) next.value = runCatching { repo.nextEpisode(series, req.season, req.episode) }.getOrNull()
    }
    return remember(cat, next.value, nextAfterEnd) {
        val out = ArrayList<KidsPick>()
        val ep = next.value ?: nextAfterEnd
        if (series != null && ep != null) {
            out.add(
                KidsPick(
                    "next", ep.image ?: series.backdrop ?: series.cover, null, ep.title.ifBlank { "Episode ${ep.episode}" },
                    "Next episode · ${ep.episode}",
                ) {
                    if (nextAfterEnd == null) playNextNow()
                    else nav.replace(
                        Route.Play(
                            PlayRequest(
                                progressKey = ep.key, kind = "episode", title = req.title,
                                subtitle = "S${ep.season} E${ep.episode} · ${ep.title}", image = ep.image ?: req.image,
                                sources = listOf(ep.source), refKey = req.refKey, season = ep.season, episode = ep.episode,
                            )
                        )
                    )
                }
            )
        }
        val watched = progress.values.filter { it.watched }.mapTo(HashSet()) { it.refKey }
        if (req.kind == "episode") {
            cat.series.asSequence().filter { it.key != req.refKey }.take(5).forEach { s ->
                out.add(KidsPick("s" + s.key, tmdb[s.key]?.backdrop ?: s.backdrop ?: s.cover, tmdb[s.key]?.logo, com.bscott.glasstv.data.ChannelMatcher.displayTitle(s.name), null) {
                    nav.replace(Route.KidsSeries(s.key))
                })
            }
        } else {
            val here = cat.movieByKey[req.refKey]
            (cat.movies.filter { it.category == here?.category } + cat.movies).asSequence()
                .filter { it.key != req.refKey && it.key !in watched }.distinctBy { it.key }.take(5).forEach { m ->
                    out.add(KidsPick("m" + m.key, tmdb[m.key]?.backdrop ?: m.backdrop ?: m.poster, tmdb[m.key]?.logo, com.bscott.glasstv.data.ChannelMatcher.displayTitle(m.name), m.year) {
                        nav.replace(Route.Play(kidsFilmRequest(m, progress["m:${m.key}"], tmdb[m.key]?.backdrop)))
                    })
                }
        }
        out
    }
}

private val SUB_SIZE_NAMES = listOf("Small", "Medium", "Large")
private val SUB_SIZES = listOf(22, 27, 33)
private val ITALIC = Regex("(?i)</?i>")

/**
 * Netflix-style subtitle: white text with a thin dark outline and a soft drop shadow, centred,
 * italics kept (off-screen voices). The outline is a stroked copy drawn underneath.
 */
@Composable
internal fun NetflixSubtitle(raw: String, size: Int, modifier: Modifier) {
    val text = remember(raw) {
        androidx.compose.ui.text.buildAnnotatedString {
            var italic = false
            var i = 0
            for (m in ITALIC.findAll(raw)) {
                val chunk = raw.substring(i, m.range.first)
                if (italic) withStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(chunk) } else append(chunk)
                italic = !m.value.startsWith("</")
                i = m.range.last + 1
            }
            val tail = raw.substring(i)
            if (italic) withStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(tail) } else append(tail)
        }
    }
    val fs = SUB_SIZES[size.coerceIn(0, 2)].sp
    val base = androidx.compose.ui.text.TextStyle(
        fontSize = fs, lineHeight = fs * 1.22f, fontWeight = FontWeight.Medium,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, letterSpacing = 0.2.sp,
    )
    Box(modifier) {
        androidx.compose.material3.Text(
            text, color = Color(0xE6000000),
            style = base.copy(drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f, join = androidx.compose.ui.graphics.StrokeJoin.Round)),
        )
        androidx.compose.material3.Text(
            text, color = Color.White,
            style = base.copy(shadow = androidx.compose.ui.graphics.Shadow(Color(0xB3000000), androidx.compose.ui.geometry.Offset(0f, 3f), blurRadius = 7f)),
        )
    }
}

private fun offsetLabel(ms: Long): String = when {
    ms == 0L -> "in sync"
    ms > 0 -> "+%.1fs later".format(ms / 1000.0)
    else -> "%.1fs earlier".format(-ms / 1000.0)
}

private fun clockTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * Match frame rate for whatever is playing: switches the TV's refresh rate to suit the video
 * (24p films at 23.976 Hz, UK TV at 50 Hz) so motion doesn't judder. The frame rate comes from
 * the file when it says; otherwise (most live TV streams) it's measured from the first frames.
 * Back to the normal mode when the screen closes.
 */
@Composable
fun MatchFrameRate(exo: androidx.media3.exoplayer.ExoPlayer, key: Any?, pauseWhileSwitching: Boolean) {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    SafeEffect(key) {
        if (key == null || activity == null || !GlassApp.repo.store.matchFrameRate || com.bscott.glasstv.PreviewMode.enabled) return@SafeEffect
        var fps = -1f
        val start = System.currentTimeMillis()
        // Wait for the video to start (up to 20s), taking the file's own frame rate if it gives one.
        while (System.currentTimeMillis() - start < 20_000) {
            fps = exo.videoFormat?.frameRate ?: -1f
            if (fps > 1f || exo.playbackState == androidx.media3.common.Player.STATE_READY && exo.isPlaying) break
            delay(250)
        }
        if (fps <= 1f && exo.videoFormat != null) fps = FrameRateMatch.measure(exo)
        if (fps <= 1f) return@SafeEffect
        if (FrameRateMatch.switchTo(activity, fps) && pauseWhileSwitching) {
            val wasPlaying = exo.playWhenReady
            exo.pause()
            delay(2_500)
            if (wasPlaying) exo.play()
        }
    }
    DisposableEffect(Unit) { onDispose { activity?.let { FrameRateMatch.reset(it) } } }
}

/** Picks the TV mode (same resolution) whose refresh rate is a whole multiple of the video's frame rate. */
object FrameRateMatch {
    private val STANDARD = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 47.952f, 48f, 50f, 59.94f, 60f)

    /** Rounds a measured rate to the broadcast/film rate it must be (within 1.5%), or -1. */
    fun snap(measured: Float): Float = STANDARD.minByOrNull { kotlin.math.abs(it - measured) }
        ?.takeIf { kotlin.math.abs(it - measured) / it < 0.015f } ?: -1f

    /** Frame rate from frame timestamps: [gapsUs] between consecutive frames (median, so stray gaps don't count). */
    fun fromGaps(gapsUs: List<Long>): Float {
        val g = gapsUs.filter { it in 8_000L..60_000L }.sorted()
        if (g.size < 20) return -1f
        return snap(1_000_000f / g[g.size / 2])
    }

    /** Watches ~2 seconds of frames for streams that don't state their frame rate (most live TV). */
    suspend fun measure(exo: androidx.media3.exoplayer.ExoPlayer): Float {
        val times = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        val listener = androidx.media3.exoplayer.video.VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
            if (times.size < 80) times.add(presentationTimeUs)
        }
        exo.setVideoFrameMetadataListener(listener)
        try {
            kotlinx.coroutines.withTimeoutOrNull(6_000) { while (times.size < 80) delay(100) }
        } finally {
            exo.clearVideoFrameMetadataListener(listener)
        }
        val sorted = times.toList().sorted()
        val fps = fromGaps(sorted.zipWithNext { a, b -> b - a })
        if (fps > 0) com.bscott.glasstv.data.Diag.log("Playback", "Measured frame rate: %.3f fps".format(fps))
        return fps
    }

    /** Whether [refresh] Hz shows [fps] video without judder (a whole multiple, within 0.05%: 24 ≠ 23.976). */
    fun matches(refresh: Float, fps: Float): Boolean {
        if (fps <= 1f || refresh <= 1f) return false
        val ratio = refresh / fps
        val n = kotlin.math.round(ratio).toInt()
        return n >= 1 && kotlin.math.abs(ratio - n) < 0.0005f * n
    }

    /**
     * The refresh rate to switch to, or null to stay. 50/60 Hz-class rates are preferred (menus
     * over the video stay smooth), else the exact rate (e.g. 23.976 Hz).
     */
    fun choose(current: Float, available: List<Float>, fps: Float): Float? {
        if (matches(current, fps)) return null
        return available.filter { matches(it, fps) }
            .sortedWith(compareBy<Float> { if (it >= 47f) 0 else 1 }.thenBy { it })
            .firstOrNull()
    }

    /** True if the TV is switching mode. */
    fun switchTo(activity: android.app.Activity, fps: Float): Boolean = runCatching {
        val display = activity.window.decorView.display ?: return false
        val cur = display.mode
        val sameSize = display.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
        val rate = choose(cur.refreshRate, sameSize.map { it.refreshRate }, fps) ?: return false
        val best = sameSize.first { it.refreshRate == rate }
        val attrs = activity.window.attributes
        if (attrs.preferredDisplayModeId == best.modeId) return false
        attrs.preferredDisplayModeId = best.modeId
        activity.window.attributes = attrs
        com.bscott.glasstv.data.Diag.log("Playback", "Frame rate %.3f fps → TV %.3f Hz".format(fps, best.refreshRate))
        true
    }.getOrDefault(false)

    fun reset(activity: android.app.Activity) {
        runCatching {
            val attrs = activity.window.attributes
            if (attrs.preferredDisplayModeId != 0) {
                attrs.preferredDisplayModeId = 0
                activity.window.attributes = attrs
            }
        }
    }
}
