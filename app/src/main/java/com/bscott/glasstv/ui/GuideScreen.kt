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
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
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
    val cat by repo.visible.collectAsState()
    val now = rememberNow()
    val favourites by repo.store.favourites.collectAsState()
    var group by rememberSaveable { mutableStateOf("All") }
    val channels = remember(cat.channels, group, favourites) {
        when (group) {
            "All" -> cat.channels
            "Favourites" -> cat.channels.filter { it.key in favourites }
            else -> cat.channelsByGroup[group].orEmpty()
        }
    }

    var windowStart by rememberSaveable { mutableLongStateOf(floorHalfHour(System.currentTimeMillis())) }
    val windowEnd = windowStart + WINDOW
    // A day back: past programmes on catch-up channels can be watched from the start.
    val minStart = floorHalfHour(now) - 48 * HALF_HOUR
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

    val chipFr = remember { FocusRequester() }
    var chipsFocused by remember { mutableStateOf(false) }
    val awayFromTop by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
    BackToTop(enabled = !chipsFocused && awayFromTop) {
        listState.scrollToItem(0)
        withFrameNanos { }
        requestFocusSafely(chipFr)
    }

    fun shift(dir: Int) {
        windowStart = (windowStart + dir * HALF_HOUR).coerceIn(minStart, maxStart)
    }

    val scope = rememberCoroutineScope()
    val reminderList by repo.store.reminders.collectAsState()
    val reminderIds = remember(reminderList) { reminderList.mapTo(HashSet()) { it.id } }
    fun open(ch: Channel, p: Programme?) {
        val t = System.currentTimeMillis()
        when {
            p == null || (p.start <= t && p.end > t) -> nav.go(Route.Live(ch.key, showList = false))
            p.end <= t && !ch.catchup -> notice = "Catch-up isn't available on ${ch.name}"
            p.end <= t -> scope.launch {
                val sources = repo.catchupSources(ch, p)
                if (sources.isEmpty()) { notice = "Catch-up isn't available on ${ch.name}"; return@launch }
                nav.go(
                    Route.Play(
                        PlayRequest(
                            progressKey = "cu:${ch.key}:${p.start}", kind = "catchup", title = p.title,
                            subtitle = "Catch-up · ${ch.name} · ${dayLabel(p.start)} ${hhmm(p.start)}",
                            image = ch.logo, sources = sources, refKey = ch.key,
                        )
                    )
                )
            }
            else -> {
                val set = repo.store.toggleReminder(com.bscott.glasstv.data.Store.Reminder(ch.key, ch.name, p.start, p.title))
                notice = if (set) "Reminder set – Halo will let you know when ${p.title} starts (${hhmm(p.start)})" else "Reminder removed"
            }
        }
    }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = 52.dp).padding(top = G.SafeV - 12.dp, bottom = G.SafeV)) {
        TabBar(Tab.Guide, nav)
        Spacer(Modifier.height(14.dp))

        DetailsPanel(selected, notice, now, reminderIds)

        CategoryChips(
            listOf("All", "Favourites") + cat.channelGroups.filter { it != "All" && it != "Favourites" },
            group,
            horizontalPadding = 0.dp,
            selectedFocus = chipFr,
            onFocusedChange = { chipsFocused = it },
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

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val channelCol = 150.dp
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
                    modifier = Modifier.fillMaxSize().pageKeys(rows = 6),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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
private fun DetailsPanel(selected: Pair<Channel, Programme?>?, notice: String?, now: Long, reminderIds: Set<String> = emptySet()) {
    Row(
        Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ch = selected?.first
        val p = selected?.second
        Column(Modifier.weight(1f)) {
            T(p?.title ?: ch?.name ?: "Guide", size = 30.sp, weight = FontWeight.Bold)
            if (ch != null) {
                val time = p?.let { "${hhmm(it.start)} – ${hhmm(it.end)}  ·  " } ?: ""
                T("$time${ch.number}  ${ch.name}", size = 13.sp, color = G.TextDim)
            }
            T(notice ?: p?.desc ?: "", size = 12.sp, color = if (notice != null) G.Accent else G.Text, maxLines = 2)
            if (notice == null && ch != null && p != null && p.end <= now) {
                T(if (ch.catchup) "OK  Watch from the start (catch-up)" else "Catch-up isn't available on this channel", size = 11.sp, color = G.TextDim)
            }
            if (notice == null && ch != null && p != null && p.start > now) {
                val has = reminderIds.contains("${ch.key}|${p.start}")
                T(if (has) "OK  Remove reminder" else "OK  Remind me when it starts", size = 11.sp, color = G.TextDim)
            }
        }
        if (ch != null) {
            Spacer(Modifier.width(16.dp))
            LogoChip(ch.logo, ch.name, 60.dp)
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
    LaunchedEffect(ch.key) { com.bscott.glasstv.GlassApp.repo.requestShortEpg(ch) }
    val visible = remember(programmes, windowStart) { programmes.filter { it.end > windowStart && it.start < windowEnd } }
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(channelCol).padding(start = 2.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoChip(ch.logo, ch.name, 32.dp)
            Spacer(Modifier.width(9.dp))
            Column {
                T(ch.name, size = 12.sp, weight = FontWeight.SemiBold)
                T(ch.number.toString(), size = 10.sp, color = G.TextFaint)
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
    val width = (((e - s) * dpPerMs).dp - 5.dp).coerceAtLeast(6.dp)
    FocusCard(
        onClick = onClick,
        onFocus = onFocus,
        focusRequester = focusRequester,
        focusedScale = 1.05f,
        corner = 10.dp,
        tint = if (live) Color(0x2BFFFFFF) else G.Cell,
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
        Row(Modifier.fillMaxSize().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            val prefix = if (start < windowStart) "‹ " else ""
            T(
                prefix + title,
                size = 13.sp,
                weight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (past && !focused) G.TextFaint else G.Text,
            )
        }
    }
}

/** "Today", "Yesterday" or a short weekday, for catch-up subtitles. */
private fun dayLabel(t: Long): String {
    val cal = java.util.Calendar.getInstance()
    val today = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    cal.timeInMillis = t
    val day = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    cal.timeInMillis = System.currentTimeMillis(); cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
    val yest = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    return when (day) { today -> "Today"; yest -> "Yesterday"; else -> java.text.SimpleDateFormat("EEE", java.util.Locale.UK).format(java.util.Date(t)) }
}
