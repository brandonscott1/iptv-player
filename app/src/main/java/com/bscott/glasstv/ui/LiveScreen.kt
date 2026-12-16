package com.bscott.glasstv.ui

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
import androidx.compose.ui.graphics.Color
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
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                isFocusable = false
                isFocusableInTouchMode = false
                player = exo
                view = this
            }
        },
    )
    DisposableEffect(Unit) { onDispose { view?.player = null } }
}

@Composable
fun LiveScreen(nav: Navigator, route: Route.Live) {
    val repo = GlassApp.repo
    val playback = GlassApp.playback
    val cat by repo.catalogue.collectAsState()
    val favourites by repo.store.favourites.collectAsState()
    val session by playback.session.collectAsState()
    val now = rememberNow()

    var mode by rememberSaveable { mutableStateOf(if (route.showList) LiveMode.LIST else LiveMode.BANNER) }
    var group by rememberSaveable { mutableStateOf(ALL) }
    var currentKey by rememberSaveable { mutableStateOf(route.channelKey ?: repo.store.lastChannelKey) }
    var bannerTick by remember { mutableIntStateOf(0) }
    var rowFocused by remember { mutableStateOf(false) }

    val current: Channel? = currentKey?.let { cat.channelByKey[it] } ?: cat.channels.firstOrNull()
    val filtered: List<Channel> = remember(cat.channels, group, favourites) {
        when (group) {
            ALL -> cat.channels
            FAVS -> cat.channels.filter { it.key in favourites }
            else -> cat.channels.filter { it.group == group }
        }
    }

    LaunchedEffect(current?.key) {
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
        val list = filtered.ifEmpty { cat.channels }
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.key == current?.key }.coerceAtLeast(0)
        val next = list[(idx + delta + list.size) % list.size]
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
                        Key.DirectionLeft -> { mode = LiveMode.LIST; true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (mode == LiveMode.NONE) {
                                if (session?.status == PlayerController.Status.FAILED) playback.retry()
                                mode = LiveMode.BANNER; bannerTick++
                                true
                            } else false
                        }
                        Key.Menu -> {
                            current?.let { repo.store.toggleFavourite(it.key) }
                            mode = LiveMode.BANNER; bannerTick++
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
        AnimatedVisibility(visible = mode == LiveMode.BANNER, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = G.SafeH, vertical = G.SafeV)) {
                T("GlassTV", size = 16.sp, weight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Clock()
            }
        }
        AnimatedVisibility(visible = mode == LiveMode.LIST, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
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
                onGroup = { group = it },
                currentKey = current?.key,
                favourites = favourites,
                now = now,
                onRowFocus = { rowFocused = it },
                onWatch = { ch -> currentKey = ch.key },
                onFavourite = { ch -> repo.store.toggleFavourite(ch.key) },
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
                )
            }
        }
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
    onFavourite: (Channel) -> Unit,
) {
    val listState = rememberLazyListState()
    val rowFr = remember { FocusRequester() }
    val targetKey = channels.firstOrNull { it.key == currentKey }?.key ?: channels.firstOrNull()?.key
    val targetIndex = channels.indexOfFirst { it.key == targetKey }

    LaunchedEffect(group, channels.size) {
        if (targetIndex >= 0) {
            listState.scrollToItem((targetIndex - 3).coerceAtLeast(0))
            withFrameNanos { }
            requestFocusSafely(rowFr)
        }
    }

    Column(
        Modifier
            .padding(start = 52.dp, top = 50.dp, bottom = 50.dp)
            .width(414.dp)
            .fillMaxHeight()
            .glass(corner = 16.dp, tint = G.GlassStrong)
            .padding(top = 14.dp, bottom = 10.dp),
    ) {
        Column(Modifier.padding(horizontal = 18.dp)) {
            T("GlassTV", size = 11.sp, color = G.TextDim, weight = FontWeight.Medium)
            T("Live TV", size = 26.sp, weight = FontWeight.Bold)
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        ) {
            items(groups, key = { it }) { g ->
                FocusCard(
                    onClick = { onGroup(g) },
                    onFocus = { onRowFocus(false) },
                    corner = 14.dp,
                    focusedScale = 1.06f,
                    modifier = Modifier.height(26.dp),
                ) {
                    Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (g == group) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(G.Accent))
                            Spacer(Modifier.width(6.dp))
                        }
                        T(g, size = 12.sp)
                    }
                }
            }
        }
        if (channels.isEmpty()) {
            T(
                if (group == FAVS) "No favourites yet. Press ☰ on a channel to add it." else if (cat.loading) "Loading channels…" else "No channels here.",
                size = 13.sp, color = G.TextDim, maxLines = 2,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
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
                    onMenu = { onFavourite(ch) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(G.Edge))
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("OK", size = 11.sp); Spacer(Modifier.width(6.dp)); T("Watch", size = 12.sp)
            Spacer(Modifier.width(16.dp))
            Pill("☰", size = 11.sp); Spacer(Modifier.width(6.dp)); T("Favourite", size = 12.sp)
            Spacer(Modifier.weight(1f))
            T("→  Full screen", size = 12.sp)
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
    var focused by remember { mutableStateOf(false) }
    val (cur, next) = cat.nowNext(ch, now)
    FocusCard(
        onClick = onClick,
        onMenu = onMenu,
        onLongClick = onMenu,
        onFocus = onFocus,
        onFocusChange = { focused = it },
        focusRequester = focusRequester,
        focusedScale = 1.04f,
        corner = 12.dp,
        tint = if (playing) Color(0x991A2333) else G.Glass,
        modifier = Modifier.fillMaxWidth().height(if (focused) 52.dp else 36.dp),
    ) { isFocused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T(ch.number.toString(), size = 13.sp, weight = if (isFocused) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.width(34.dp))
            Box(Modifier.width(1.dp).height(22.dp).background(G.Edge))
            Spacer(Modifier.width(8.dp))
            LogoChip(ch.logo, ch.name, 30.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(ch.name, size = 13.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                    if (favourite) T("  ★", size = 11.sp, color = Color(0xFFFFC857))
                }
                T(cur?.title ?: "No guide data", size = 11.sp, color = G.TextDim)
                if (cur != null) {
                    Spacer(Modifier.height(2.dp))
                    ProgressLine((now - cur.start).toFloat() / (cur.end - cur.start), Modifier.fillMaxWidth(0.75f), height = 2.dp)
                }
                if (isFocused && next != null) {
                    Spacer(Modifier.height(2.dp))
                    T("Next ${hhmm(next.start)} · ${next.title}", size = 11.sp, color = G.TextDim)
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ch.quality?.let { Pill(it) }
                    if (ch.sources.size > 1) Pill("${ch.sources.size} src")
                }
                if (ch.catchup && isFocused) Pill("Catch-up")
            }
        }
    }
}

@Composable
private fun ChannelBanner(
    cat: Catalogue,
    channel: Channel,
    session: PlayerController.Session?,
    favourite: Boolean,
    now: Long,
    chipFocus: FocusRequester,
    onChip: () -> Unit,
) {
    val (cur, next) = cat.nowNext(channel, now)
    Row(
        Modifier
            .padding(start = 54.dp, end = 54.dp, bottom = 50.dp)
            .fillMaxWidth()
            .height(88.dp)
            .glass(corner = 16.dp, tint = G.GlassStrong)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The channel identity is the one focus target: OK opens the channel picker.
        FocusCard(onClick = onChip, focusRequester = chipFocus, corner = 12.dp, modifier = Modifier.width(150.dp).height(62.dp)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                LogoChip(channel.logo, channel.name, 38.dp)
                Spacer(Modifier.width(10.dp))
                Column {
                    T(channel.number.toString(), size = 14.sp, weight = FontWeight.SemiBold)
                    T(channel.name, size = 13.sp, weight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.width(1.dp).height(56.dp).background(G.Edge))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(cur?.title ?: channel.name, size = 19.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (favourite) T("★  ", size = 13.sp, color = Color(0xFFFFC857))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    channel.quality?.let { Pill(it, size = 11.sp) }
                    if (channel.catchup) Pill("Catch-up", size = 11.sp)
                    Pill("LIVE", dot = G.Live, size = 11.sp)
                }
            }
            val nowLine = cur?.desc?.takeIf { it.isNotBlank() }?.let { "NOW · $it" } ?: if (cur != null) "NOW · ${hhmm(cur.start)} – ${hhmm(cur.end)}" else "No guide data"
            T(nowLine, size = 11.sp, color = G.TextDim)
            Row {
                T(next?.let { "NEXT  ${hhmm(it.start)} · ${it.title}" } ?: "", size = 11.sp, color = G.TextDim, modifier = Modifier.weight(1f))
                session?.current?.let { src ->
                    val idx = session.index + 1
                    val count = if (session.sources.size > 1) "  ($idx/${session.sources.size})" else ""
                    T("via ${src.providerName}$count", size = 11.sp, color = G.TextFaint)
                }
            }
            Spacer(Modifier.height(4.dp))
            if (cur != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(hhmm(cur.start), size = 11.sp, color = G.TextDim)
                    Spacer(Modifier.width(8.dp))
                    ProgressLine((now - cur.start).toFloat() / (cur.end - cur.start), Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    T(hhmm(cur.end), size = 11.sp, color = G.TextDim)
                }
            }
        }
    }
}
