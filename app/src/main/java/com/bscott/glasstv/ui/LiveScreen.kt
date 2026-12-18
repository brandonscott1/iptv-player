package com.bscott.glasstv.ui

import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.VisibilityOff
import com.bscott.glasstv.data.Hidden
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.player.PlayerController
import kotlinx.coroutines.delay

private enum class LiveMode { LIST, BANNER, NONE }

private const val ALL = "All"
private const val FAVS = "Favourites"

/** Small pictures copied from the video on screen (for scrubbing thumbnails). No second connection. */
object VideoFrames {
    @Volatile var view: PlayerView? = null

    /** The frame showing now, 320px wide; null if the device won't copy video frames, or it's black. */
    suspend fun grab(): android.graphics.Bitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        val sv = view?.videoSurfaceView as? android.view.SurfaceView ?: return@withContext null
        if (sv.width <= 0 || sv.height <= 0 || !sv.holder.surface.isValid) return@withContext null
        val w = 320
        val h = (w.toFloat() * sv.height / sv.width).toInt().coerceIn(90, 320)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val code = kotlinx.coroutines.suspendCancellableCoroutine<Int> { cont ->
            try {
                android.view.PixelCopy.request(sv, bmp, { r -> if (cont.isActive) cont.resumeWith(Result.success(r)) }, android.os.Handler(android.os.Looper.getMainLooper()))
            } catch (t: Throwable) { if (cont.isActive) cont.resumeWith(Result.success(-1)) }
        }
        if (code != android.view.PixelCopy.SUCCESS) { bmp.recycle(); lastError = true; return@withContext null }
        lastError = false
        if (isBlack(bmp)) { bmp.recycle(); null } else bmp
    }

    /** Whether the last grab failed outright (not just a black frame). */
    @Volatile var lastError = false

    private fun isBlack(b: android.graphics.Bitmap): Boolean {
        for (yi in 1..5) for (xi in 1..5) {
            val p = b.getPixel(b.width * xi / 6, b.height * yi / 6)
            if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > 36) return false
        }
        return true
    }
}

@Composable
fun VideoSurface(modifier: Modifier = Modifier) {
    if (com.bscott.glasstv.PreviewMode.enabled) {
        coil.compose.AsyncImage(
            model = com.bscott.glasstv.PreviewMode.video,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = modifier,
        )
        return
    }
    val exo = GlassApp.playback.player
    var view by remember { mutableStateOf<PlayerView?>(null) }
    val aspect = PictureSize.mode
    AndroidView(
        modifier = modifier,
        update = { it.resizeMode = aspect.resizeMode },
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                isFocusable = false
                isFocusableInTouchMode = false
                keepScreenOn = true // only while a video surface is showing
                player = exo
                view = this
                VideoFrames.view = this
            }
        },
    )
    DisposableEffect(Unit) { onDispose { view?.player = null; if (VideoFrames.view === view) VideoFrames.view = null } }
}

@Composable
fun LiveScreen(nav: Navigator, route: Route.Live) {
    val repo = GlassApp.repo
    val playback = GlassApp.playback
    val cat by repo.visible.collectAsState()
    val favourites by repo.store.favourites.collectAsState()
    val session by playback.session.collectAsState()
    val now = rememberNow()

    var mode by rememberSaveable { mutableStateOf(if (route.showList) LiveMode.LIST else LiveMode.BANNER) }
    var group by rememberSaveable { mutableStateOf(ALL) }
    // Until a category is picked in the list, Up/Down stay within the channel's own category.
    var groupChosen by rememberSaveable { mutableStateOf(false) }
    var lastZapAt by remember { mutableLongStateOf(0L) }
    var previousKey by rememberSaveable { mutableStateOf<String?>(null) }
    var currentKey by rememberSaveable { mutableStateOf(route.channelKey ?: repo.store.lastChannelKey) }
    var bannerTick by remember { mutableIntStateOf(0) }
    var rowFocused by remember { mutableStateOf(false) }
    var optionsFor by remember { mutableStateOf<Channel?>(null) }
    var pictureOpen by remember { mutableStateOf(false) }
    // Every channel starts on Best fit.
    LaunchedEffect(currentKey) { PictureSize.mode = PictureSize.Mode.FIT }
    var groupOptions by remember { mutableStateOf<String?>(null) }
    // A selected category that has since been hidden falls back to All.
    if (group != ALL && group != FAVS && cat.channelGroups.isNotEmpty() && group !in cat.channelGroups) group = ALL

    val current: Channel? = currentKey?.let { cat.channelByKey[it] } ?: cat.channels.firstOrNull()
    val filtered: List<Channel> = remember(cat.channels, group, favourites) {
        when (group) {
            ALL -> cat.channels
            FAVS -> cat.channels.filter { it.key in favourites }
            else -> cat.channelsByGroup[group].orEmpty()
        }
    }

    LaunchedEffect(current?.key) {
        current?.let { repo.requestShortEpg(it) }
        // While flicking through channels, only start the one you stop on.
        if (System.currentTimeMillis() - lastZapAt < 1_000) delay(450)
        current?.let {
            playback.playLive(it.key, it.name, it.sources)
            repo.store.lastChannelKey = it.key
        }
    }
    LaunchedEffect(mode, bannerTick) {
        if (mode == LiveMode.BANNER && !com.bscott.glasstv.PreviewMode.enabled) {
            delay(6_000)
            mode = LiveMode.NONE
        }
    }

    fun zap(delta: Int) {
        val list = (if (!groupChosen && group == ALL) current?.group?.let { cat.channelsByGroup[it] } else null)
            ?.takeIf { it.size > 1 } ?: filtered.ifEmpty { cat.channels }
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.key == current?.key }.coerceAtLeast(0)
        val next = list[(idx + delta + list.size) % list.size]
        previousKey = current?.key
        lastZapAt = System.currentTimeMillis()
        currentKey = next.key
        mode = LiveMode.BANNER
        bannerTick++
    }

    BackHandler(enabled = mode != LiveMode.LIST) {
        mode = if (mode == LiveMode.BANNER) LiveMode.NONE else LiveMode.LIST
    }

    val rootFr = remember { FocusRequester() }
    val chipFr = remember { FocusRequester() }
    LaunchedEffect(mode) {
        withFrameNanos { }
        when (mode) {
            LiveMode.NONE -> requestFocusSafely(rootFr)
            LiveMode.BANNER -> requestFocusSafely(chipFr)
            LiveMode.LIST -> Unit // the list focuses its current row itself
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (mode) {
                    LiveMode.LIST -> if (e.key == Key.DirectionRight && rowFocused) {
                        mode = LiveMode.BANNER; bannerTick++; true
                    } else false
                    else -> when (e.key) {
                        Key.DirectionUp, Key.ChannelUp -> { zap(+1); true }
                        Key.DirectionDown, Key.ChannelDown -> { zap(-1); true }
                        Key.LastChannel -> {
                            previousKey?.takeIf { it in cat.channelByKey }?.let { prev ->
                                previousKey = current?.key; currentKey = prev; mode = LiveMode.BANNER; bannerTick++
                            }
                            true
                        }
                        Key.DirectionLeft -> if (mode == LiveMode.NONE) { mode = LiveMode.LIST; true } else false
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (mode == LiveMode.NONE) {
                                if (session?.status == PlayerController.Status.FAILED) playback.retry()
                                mode = LiveMode.BANNER; bannerTick++
                                true
                            } else false
                        }
                        Key.Menu -> {
                            optionsFor = current
                            true
                        }
                        else -> false
                    }
                }
            }
            .focusRequester(rootFr)
            .focusable(),
    ) {
        VideoSurface(Modifier.fillMaxSize())

        StatusOverlay(session, current, Modifier.align(Alignment.Center))

        // Top bar (name + clock) whenever an overlay is up.
        AnimatedVisibility(visible = mode != LiveMode.NONE, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
            Clock(Modifier.padding(horizontal = G.SafeH, vertical = G.SafeV))
        }

        AnimatedVisibility(
            visible = mode == LiveMode.LIST,
            enter = fadeIn() + slideInHorizontally { -it / 6 },
            exit = fadeOut() + slideOutHorizontally { -it / 6 },
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            ChannelListPanel(
                cat = cat,
                channels = filtered,
                groups = listOf(ALL, FAVS) + cat.channelGroups.filter { it != ALL && it != FAVS },
                group = group,
                onGroup = { group = it; groupChosen = true },
                currentKey = current?.key,
                favourites = favourites,
                now = now,
                onRowFocus = { rowFocused = it },
                onWatch = { ch ->
                    // Re-selecting a channel that failed retries it.
                    if (ch.key == current?.key && session?.status == PlayerController.Status.FAILED) playback.retry()
                    currentKey = ch.key
                },
                onOptions = { ch -> optionsFor = ch },
                onGroupOptions = { g -> groupOptions = g },
            )
        }

        AnimatedVisibility(
            visible = mode == LiveMode.BANNER && current != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            current?.let { ch ->
                ChannelBanner(
                    cat = cat,
                    channel = ch,
                    session = session,
                    favourite = ch.key in favourites,
                    now = now,
                    chipFocus = chipFr,
                    onChip = { mode = LiveMode.LIST },
                    onGuide = { nav.go(Route.Guide) },
                    onFavourite = { repo.store.toggleFavourite(ch.key); bannerTick++ },
                )
            }
        }
    }

    optionsFor?.let { ch ->
        val fav = ch.key in favourites
        OptionsDialog(
            title = "${ch.number}  ${ch.name}",
            subtitle = ch.group?.let { com.bscott.glasstv.data.ChannelMatcher.cleanLabel(it) },
            options = listOfNotNull(
                if (ch.key == current?.key) MenuOption("Picture size: ${PictureSize.mode.label}", Icons.Filled.AspectRatio) { pictureOpen = true } else null,
                MenuOption(if (fav) "Remove from favourites" else "Add to favourites", if (fav) Icons.Outlined.StarBorder else Icons.Filled.Star) {
                    repo.store.toggleFavourite(ch.key)
                },
                MenuOption("Hide this channel", Icons.Outlined.VisibilityOff) {
                    repo.store.setChannelHidden(ch.key, true)
                    if (ch.key == current?.key) currentKey = null
                },
                ch.group?.let { g ->
                    MenuOption("Hide category “${com.bscott.glasstv.data.ChannelMatcher.cleanLabel(g)}”", Icons.Outlined.VisibilityOff) {
                        repo.store.setGroupHidden(Hidden.LIVE, g, true)
                        if (group == g) group = ALL
                        if (ch.group == current?.group) currentKey = null
                    }
                },
            ),
            onDismiss = { optionsFor = null },
        )
    }
    if (pictureOpen) PictureSizeDialog { pictureOpen = false }
    groupOptions?.let { g ->
        OptionsDialog(
            title = com.bscott.glasstv.data.ChannelMatcher.cleanLabel(g),
            subtitle = "Hidden categories disappear for this profile. Bring them back in Settings → Hidden channels & categories.",
            options = listOf(MenuOption("Hide this category", Icons.Outlined.VisibilityOff) {
                repo.store.setGroupHidden(Hidden.LIVE, g, true)
                if (group == g) group = ALL
                if (current?.group == g) currentKey = null
            }),
            onDismiss = { groupOptions = null },
        )
    }
}

@Composable
private fun StatusOverlay(session: PlayerController.Session?, current: Channel?, modifier: Modifier) {
    val s = session ?: return
    when (s.status) {
        PlayerController.Status.LOADING -> Box(modifier.glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 18.dp, vertical = 10.dp)) {
            T("Tuning ${current?.name ?: s.title}… (${s.current?.providerName ?: ""})", size = 13.sp, color = G.TextDim)
        }
        PlayerController.Status.FAILED -> Column(
            modifier.glass(corner = 18.dp, tint = G.GlassStrong).padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T("${current?.name ?: s.title} isn't playing", size = 18.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            T("Tried ${s.sources.size} source${if (s.sources.size == 1) "" else "s"} across your providers.", size = 12.sp, color = G.TextDim)
            s.lastError?.let { T(it, size = 12.sp, color = Color(0xFFFFB4A8), maxLines = 2, modifier = Modifier.widthIn(max = 520.dp)) }
            T("Press OK to retry, or ← for the channel list.", size = 12.sp, color = G.TextDim)
        }
        PlayerController.Status.PLAYING -> Unit
    }
}

@Composable
private fun ChannelListPanel(
    cat: Catalogue,
    channels: List<Channel>,
    groups: List<String>,
    group: String,
    onGroup: (String) -> Unit,
    currentKey: String?,
    favourites: Set<String>,
    now: Long,
    onRowFocus: (Boolean) -> Unit,
    onWatch: (Channel) -> Unit,
    onOptions: (Channel) -> Unit,
    onGroupOptions: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val rowFr = remember { FocusRequester() }
    val targetKey = channels.firstOrNull { it.key == currentKey }?.key ?: channels.firstOrNull()?.key
    val targetIndex = channels.indexOfFirst { it.key == targetKey }

    val groupFr = remember { FocusRequester() }
    var groupsFocused by remember { mutableStateOf(false) }
    // Back while down the list: jump to the top (onto the category chips). Back again leaves.
    BackToTop(enabled = !groupsFocused && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
        listState.scrollToItem(0)
        withFrameNanos { }
        requestFocusSafely(groupFr)
    }

    LaunchedEffect(group, channels.size) {
        if (targetIndex >= 0) {
            listState.scrollToItem((targetIndex - 3).coerceAtLeast(0))
            withFrameNanos { }
            requestFocusSafely(rowFr)
        }
    }

    // No panel box: a deep gradient from the left keeps text readable over the video.
    Box(
        Modifier
            .fillMaxHeight()
            .width(560.dp)
            .background(Brush.horizontalGradient(0f to Color(0xF50B0D12), 0.62f to Color(0xD90B0D12), 1f to Color.Transparent))
    ) {
        Column(Modifier.fillMaxHeight().width(470.dp).padding(start = G.SafeH - 6.dp, top = G.SafeV - 6.dp, bottom = G.SafeV - 10.dp)) {
            T("Live TV", size = 30.sp, weight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
            LazyRow(
                modifier = Modifier.onFocusChanged { groupsFocused = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
            ) {
                items(groups, key = { it }) { g ->
                    val custom = g != ALL && g != FAVS
                    FocusCard(
                        focusRequester = if (g == group) groupFr else null,
                        onClick = { onGroup(g) },
                        onLongClick = if (custom) ({ onGroupOptions(g) }) else null,
                        onMenu = if (custom) ({ onGroupOptions(g) }) else null,
                        onFocus = { onRowFocus(false) },
                        corner = 15.dp,
                        tint = if (g == group) Color(0x33FFFFFF) else Color.Transparent,
                        modifier = Modifier.height(30.dp),
                    ) {
                        Box(Modifier.fillMaxHeight().padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                            T(com.bscott.glasstv.data.ChannelMatcher.cleanLabel(g), size = 13.sp, weight = if (g == group) FontWeight.SemiBold else FontWeight.Medium, color = if (g == group) G.Text else G.TextDim)
                        }
                    }
                }
            }
            if (channels.isEmpty()) {
                T(
                    if (group == FAVS) "No favourites yet. Hold OK on a channel to add it." else if (cat.loading) "Loading channels…" else "No channels here.",
                    size = 14.sp, color = G.TextDim, maxLines = 2,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).pageKeys(rows = 8),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            ) {
                itemsIndexed(channels, key = { _, ch -> ch.key }) { _, ch ->
                    ChannelRow(
                        cat = cat,
                        ch = ch,
                        playing = ch.key == currentKey,
                        favourite = ch.key in favourites,
                        now = now,
                        focusRequester = if (ch.key == targetKey) rowFr else null,
                        onFocus = { onRowFocus(true) },
                        onClick = { onWatch(ch) },
                        onMenu = { onOptions(ch) },
                    )
                }
            }
            T("OK  Watch     Hold OK  Options     Rewind / Fast-forward  Page     Back  Top", size = 11.sp, color = G.TextFaint, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
        }
    }
}

@Composable
private fun ChannelRow(
    cat: Catalogue,
    ch: Channel,
    playing: Boolean,
    favourite: Boolean,
    now: Long,
    focusRequester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onMenu: () -> Unit,
) {
    LaunchedEffect(ch.key) {
        kotlinx.coroutines.delay(450) // rows scrolled straight past never ask the server
        GlassApp.repo.requestShortEpg(ch)
    }
    val (cur, next) = cat.nowNext(ch, now)
    FocusCard(
        onClick = onClick,
        onMenu = onMenu,
        onLongClick = onMenu,
        onFocus = onFocus,
        focusRequester = focusRequester,
        focusedScale = 1.03f,
        corner = 12.dp,
        tint = if (playing) Color(0x1FFFFFFF) else Color.Transparent,
        // Same height whether focused or not: growing rows shoved the whole list on every press.
        modifier = Modifier.fillMaxWidth().height(58.dp),
    ) { isFocused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            T(ch.number.toString(), size = 13.sp, color = G.TextDim, weight = FontWeight.Medium, modifier = Modifier.width(34.dp))
            LogoChip(ch.logo, ch.name, 32.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(ch.name, size = 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                    if (favourite) T("  ★", size = 11.sp, color = Color(0xFFFFC857))
                    if (playing) T("  ● Playing", size = 10.sp, color = G.Live, weight = FontWeight.SemiBold)
                }
                T(cur?.title ?: "No guide data", size = 12.sp, color = G.TextDim)
                if (isFocused && cur != null) {
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProgressLine((now - cur.start).toFloat() / (cur.end - cur.start), Modifier.width(120.dp), height = 3.dp)
                        if (next != null) {
                            Spacer(Modifier.width(8.dp))
                            T("Next ${hhmm(next.start)} · ${next.title}", size = 11.sp, color = G.TextDim)
                        }
                    }
                }
            }
            ch.quality?.let { T(it, size = 10.sp, color = G.TextFaint, weight = FontWeight.SemiBold) }
        }
    }
}

/**
 * tvOS-style info panel: no box, just a deep gradient rising from the bottom of the
 * video, big title, progress, and a row of pill buttons.
 */
@Composable
private fun ChannelBanner(
    cat: Catalogue,
    channel: Channel,
    session: PlayerController.Session?,
    favourite: Boolean,
    now: Long,
    chipFocus: FocusRequester,
    onChip: () -> Unit,
    onGuide: () -> Unit,
    onFavourite: () -> Unit,
) {
    val (cur, next) = cat.nowNext(channel, now)
    Box(
        Modifier
            .fillMaxWidth()
            .height(300.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color(0x990B0D12), 1f to Color(0xF20B0D12)))
    ) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = G.SafeH, vertical = G.SafeV - 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoChip(channel.logo, channel.name, 52.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    T("${channel.number}  ${channel.name}", size = 13.sp, color = G.TextDim, weight = FontWeight.SemiBold)
                    T(cur?.title ?: channel.name, size = 30.sp, weight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    channel.quality?.let { Pill(it, size = 11.sp) }
                    if (channel.catchup) Pill("Catch-up", size = 11.sp)
                    Pill("LIVE", dot = G.Live, size = 11.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            cur?.desc?.takeIf { it.isNotBlank() }?.let { T(it, size = 13.sp, color = G.TextDim, modifier = Modifier.padding(start = 68.dp)) }
            Spacer(Modifier.height(12.dp))
            if (cur != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(hhmm(cur.start), size = 12.sp, color = G.TextDim)
                    Spacer(Modifier.width(10.dp))
                    ProgressLine((now - cur.start).toFloat() / (cur.end - cur.start), Modifier.weight(1f), height = 5.dp, color = Color.White)
                    Spacer(Modifier.width(10.dp))
                    T(hhmm(cur.end), size = 12.sp, color = G.TextDim)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Channels", Icons.AutoMirrored.Filled.List, onChip, focusRequester = chipFocus, height = 36.dp)
                PillButton("Guide", Icons.Outlined.CalendarViewWeek, onGuide, height = 36.dp)
                PillButton(if (favourite) "Favourite" else "Add to favourites", if (favourite) Icons.Filled.Star else Icons.Outlined.StarBorder, onFavourite, height = 36.dp)
                Spacer(Modifier.weight(1f))
                next?.let { T("Next  ${hhmm(it.start)}  ${it.title}", size = 12.sp, color = G.TextDim) }
                session?.current?.takeIf { session.index > 0 }?.let { src ->
                    Spacer(Modifier.width(14.dp))
                    T("Backup source · ${src.providerName}", size = 12.sp, color = G.Accent, weight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Picture size for the video: Best fit (the whole picture, black bars if needed), Fill screen
 * (zoomed, edges cropped) or Stretch. Every new video or channel starts on Best fit.
 */
object PictureSize {
    enum class Mode(val label: String, val detail: String, val resizeMode: Int) {
        FIT("Best fit", "The whole picture, with black bars if needed", AspectRatioFrameLayout.RESIZE_MODE_FIT),
        ZOOM("Fill screen", "Zoomed to fill the screen; edges cropped", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
        STRETCH("Stretch", "Fills the screen by stretching the picture", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    }
    var mode by androidx.compose.runtime.mutableStateOf(Mode.FIT)
}

@Composable
fun PictureSizeDialog(onDismiss: () -> Unit) {
    OptionsDialog(
        title = "Picture size",
        subtitle = PictureSize.mode.detail,
        options = PictureSize.Mode.values().map { m ->
            MenuOption(if (m == PictureSize.mode) "${m.label}  ✓" else m.label, Icons.Filled.AspectRatio) { PictureSize.mode = m }
        },
        onDismiss = onDismiss,
    )
}
