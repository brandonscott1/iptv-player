package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.data.Programme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val HALF_HOUR = 30 * 60 * 1000L
private const val WINDOW = 5 * HALF_HOUR // 2.5 hours visible

private fun floorHalfHour(t: Long) = t - t % HALF_HOUR

@Composable
fun GuideScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val cat by repo.catalogue.collectAsState()
    val now = rememberNow()
    val favourites by repo.store.favourites.collectAsState()
    var group by rememberSaveable { mutableStateOf("All") }
    val channels = remember(cat.channels, group, favourites) {
        when (group) {
            "All" -> cat.channels
            "Favourites" -> cat.channels.filter { it.key in favourites }
            else -> cat.channels.filter { it.group == group }
        }
    }

    var windowStart by rememberSaveable { mutableLongStateOf(floorHalfHour(System.currentTimeMillis())) }
    val windowEnd = windowStart + WINDOW
    val minStart = floorHalfHour(now) - 4 * HALF_HOUR
    val maxStart = floorHalfHour(now) + 44 * HALF_HOUR

    var selectedKey by rememberSaveable { mutableStateOf(repo.store.lastChannelKey) }
    var selected by remember { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(3_000); notice = null } }

    val listState = rememberLazyListState()
    val initialFr = remember { FocusRequester() }
    val initialKey = channels.firstOrNull { it.key == selectedKey }?.key ?: channels.firstOrNull()?.key
    LaunchedEffect(channels.size) {
        val idx = channels.indexOfFirst { it.key == initialKey }
        if (idx >= 0) {
            listState.scrollToItem((idx - 3).coerceAtLeast(0))
            withFrameNanos { }
            requestFocusSafely(initialFr)
        }
    }

    fun shift(dir: Int) {
        windowStart = (windowStart + dir * HALF_HOUR).coerceIn(minStart, maxStart)
    }

    fun open(ch: Channel, p: Programme?) {
        val t = System.currentTimeMillis()
        if (p == null || (p.start <= t && p.end > t) || p.end <= t) {
            nav.go(Route.Live(ch.key, showList = false))
        } else {
            notice = "${p.title} starts at ${hhmm(p.start)}"
        }
    }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = 52.dp, vertical = G.SafeV)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("GlassTV · Guide", size = 15.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            T(SimpleDateFormat("EEE d MMM", Locale.UK).format(Date(now)) + "  ·  " + hhmm(now), size = 15.sp, weight = FontWeight.Medium)
        }
        Spacer(Modifier.height(10.dp))

        DetailsPanel(selected, notice, now)

        CategoryChips(
            listOf("All", "Favourites") + cat.channelGroups.filter { it != "All" && it != "Favourites" },
            group,
            horizontalPadding = 0.dp,
        ) { group = it }

        if (channels.isEmpty()) {
            T(
                when {
                    cat.loading -> "Loading channels…"
                    cat.channels.isEmpty() -> "No channels. Add a provider in Settings."
                    group == "Favourites" -> "No favourites yet. Press ☰ on a channel in Live TV to add it."
                    else -> "No channels in $group."
                },
                size = 14.sp, color = G.TextDim,
            )
            return@Column
        }
        if (cat.epg.isEmpty()) {
            T(if (cat.epgLoading) "Loading the guide…" else "No guide data from your providers.", size = 12.sp, color = G.TextFaint)
        }

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).glass(corner = 16.dp, tint = G.Glass)) {
            val channelCol = 120.dp
            val timelineW: Dp = maxWidth - channelCol - 10.dp
            val dpPerMs = timelineW.value / WINDOW
            fun x(t: Long): Dp = ((t - windowStart) * dpPerMs).dp

            Column(Modifier.fillMaxSize()) {
                // Timeline header
                Box(Modifier.fillMaxWidth().height(24.dp)) {
                    for (i in 0 until 5) {
                        val t = windowStart + i * HALF_HOUR
                        // Hide a label the red "now" marker would cover.
                        val coveredByNow = now in windowStart until windowEnd && kotlin.math.abs((x(t) - x(now)).value) < 44f && x(now) >= x(t)
                        if (!coveredByNow) T(hhmm(t), size = 12.sp, color = G.TextDim, modifier = Modifier.offset(x = channelCol + x(t) + 4.dp, y = 5.dp))
                        Box(Modifier.offset(x = channelCol + x(t), y = 16.dp).width(1.dp).height(8.dp).background(G.Edge))
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(bottom = 8.dp, top = 2.dp),
                ) {
                    items(channels, key = { it.key }) { ch ->
                        GuideRow(
                            ch = ch,
                            programmes = cat.programmes(ch),
                            windowStart = windowStart,
                            windowEnd = windowEnd,
                            now = now,
                            channelCol = channelCol,
                            x = ::x,
                            dpPerMs = dpPerMs,
                            initialFocus = if (ch.key == initialKey) initialFr else null,
                            onFocus = { p -> selected = ch to p; selectedKey = ch.key },
                            onShift = ::shift,
                            canShiftBack = windowStart > minStart,
                            onClick = { p -> open(ch, p) },
                        )
                    }
                }
            }
            // Red now-line across the grid.
            if (now in windowStart until windowEnd) {
                val nx = channelCol + x(now)
                Box(Modifier.offset(x = nx).width(2.dp).fillMaxHeight().background(G.Live))
                Box(
                    Modifier.offset(x = nx - 18.dp, y = 2.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(G.Live)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) { T(hhmm(now), size = 10.sp, weight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun DetailsPanel(selected: Pair<Channel, Programme?>?, notice: String?, now: Long) {
    Row(
        Modifier.fillMaxWidth().height(94.dp).glass(corner = 16.dp, tint = G.Glass).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ch = selected?.first
        val p = selected?.second
        Column(Modifier.weight(1f)) {
            T(p?.title ?: ch?.name ?: "Guide", size = 24.sp, weight = FontWeight.Bold)
            if (ch != null) {
                val time = p?.let { "${hhmm(it.start)} – ${hhmm(it.end)}  ·  " } ?: ""
                T("$time${ch.number}  ${ch.name}", size = 13.sp, color = G.TextDim)
            }
            T(notice ?: p?.desc ?: "", size = 12.sp, color = if (notice != null) G.Accent else G.Text, maxLines = 2)
            Spacer(Modifier.height(2.dp))
            val live = p != null && p.start <= now && p.end > now
            T(if (p == null || live) "OK  Watch" else "Starts ${hhmm(p.start)}", size = 11.sp, color = G.TextFaint)
        }
        if (ch != null) {
            Spacer(Modifier.width(16.dp))
            LogoChip(ch.logo, ch.name, 64.dp)
        }
    }
}

@Composable
private fun GuideRow(
    ch: Channel,
    programmes: List<Programme>,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    channelCol: Dp,
    x: (Long) -> Dp,
    dpPerMs: Float,
    initialFocus: FocusRequester?,
    onFocus: (Programme?) -> Unit,
    onShift: (Int) -> Unit,
    canShiftBack: Boolean,
    onClick: (Programme?) -> Unit,
) {
    val visible = remember(programmes, windowStart) { programmes.filter { it.end > windowStart && it.start < windowEnd } }
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(channelCol).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoChip(ch.logo, ch.name, 26.dp)
            Spacer(Modifier.width(7.dp))
            Column {
                T(ch.number.toString(), size = 10.sp, color = G.TextDim)
                T(ch.name, size = 11.sp, weight = FontWeight.Medium)
            }
        }
        Box(Modifier.fillMaxHeight().weight(1f)) {
            if (visible.isEmpty()) {
                GuideCell(
                    title = "No information",
                    start = windowStart, end = windowEnd, windowStart = windowStart, windowEnd = windowEnd,
                    x = x, dpPerMs = dpPerMs, live = false, past = false,
                    focusRequester = initialFocus,
                    onFocus = { onFocus(null) },
                    onClick = { onClick(null) },
                    onRightEdge = { onShift(+1) },
                    onLeftEdge = if (canShiftBack) ({ onShift(-1) }) else null,
                )
            } else {
                val focusIndex = visible.indexOfFirst { it.start <= now && it.end > now }.let { if (it < 0) 0 else it }
                visible.forEachIndexed { i, p ->
                    key(p.start) {
                        val nextVisible = visible.getOrNull(i + 1)
                        val prevVisible = visible.getOrNull(i - 1)
                        GuideCell(
                            title = p.title,
                            start = p.start, end = p.end, windowStart = windowStart, windowEnd = windowEnd,
                            x = x, dpPerMs = dpPerMs,
                            live = p.start <= now && p.end > now,
                            past = p.end <= now,
                            focusRequester = if (i == focusIndex) initialFocus else null,
                            onFocus = { onFocus(p) },
                            onClick = { onClick(p) },
                            onRightEdge = if (nextVisible == null) ({ onShift(+1) }) else null,
                            onLeftEdge = if (prevVisible == null && canShiftBack) ({ onShift(-1) }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideCell(
    title: String,
    start: Long,
    end: Long,
    windowStart: Long,
    windowEnd: Long,
    x: (Long) -> Dp,
    dpPerMs: Float,
    live: Boolean,
    past: Boolean,
    focusRequester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onRightEdge: (() -> Unit)?,
    onLeftEdge: (() -> Unit)?,
) {
    val s = maxOf(start, windowStart)
    val e = minOf(end, windowEnd)
    val width = (((e - s) * dpPerMs).dp - 3.dp).coerceAtLeast(6.dp)
    FocusCard(
        onClick = onClick,
        onFocus = onFocus,
        focusRequester = focusRequester,
        focusedScale = 1.05f,
        corner = 8.dp,
        tint = if (live) Color(0xB31A2232) else G.Glass,
        modifier = Modifier
            .offset(x = x(s))
            .width(width)
            .fillMaxHeight()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionRight -> onRightEdge?.let { it(); true } ?: false
                    Key.DirectionLeft -> onLeftEdge?.let { it(); true } ?: false
                    else -> false
                }
            },
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val prefix = if (start < windowStart) "‹ " else ""
            T(
                prefix + title,
                size = if (focused) 13.sp else 12.sp,
                weight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (past && !focused) G.TextFaint else G.Text,
            )
        }
    }
}
