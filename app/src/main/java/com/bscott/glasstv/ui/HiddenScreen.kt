package com.bscott.glasstv.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Hidden

data class MenuOption(val label: String, val icon: ImageVector? = null, val onClick: () -> Unit)

/** Small remote-friendly menu (opened with a long press of OK, or the ☰ key). */
@Composable
fun OptionsDialog(title: String, subtitle: String? = null, options: List<MenuOption>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(first) }
    Dialog(onDismissRequest = onDismiss) {
        CompositionLocalProvider(LocalFrost provides null) {
            Column(
                Modifier.width(400.dp).glass(corner = 22.dp, tint = Color(0xFF121722)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                T(title, size = 18.sp, weight = FontWeight.SemiBold, maxLines = 2)
                subtitle?.let { T(it, size = 12.sp, color = G.TextDim, maxLines = 2) }
                Spacer(Modifier.height(2.dp))
                options.forEachIndexed { i, o ->
                    PillButton(
                        o.label, o.icon,
                        onClick = { onDismiss(); o.onClick() },
                        modifier = Modifier.fillMaxWidth(),
                        focusRequester = if (i == 0) first else null,
                    )
                }
                PillButton("Cancel", null, onDismiss, Modifier.fillMaxWidth())
            }
        }
    }
}

private enum class HiddenTab(val label: String) { Live("Live TV categories"), Films("Film categories"), Series("Series categories"), Channels("Hidden channels") }

/** Settings → Hidden channels & categories. Applies to the current profile only. */
@Composable
fun HiddenScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val store = repo.store
    val cat by repo.catalogue.collectAsState()
    val hidden by store.hidden.collectAsState()
    val active by store.active.collectAsState()
    var tab by rememberSaveable { mutableStateOf(HiddenTab.Live) }

    val counts = remember(cat.channels, cat.movies, cat.series) {
        mapOf(
            Hidden.LIVE to cat.channels.groupingBy { it.group.orEmpty() }.eachCount(),
            Hidden.FILMS to cat.movies.groupingBy { it.category.orEmpty() }.eachCount(),
            Hidden.SERIES to cat.series.groupingBy { it.category.orEmpty() }.eachCount(),
        )
    }
    fun kindOf(t: HiddenTab) = when (t) {
        HiddenTab.Live -> Hidden.LIVE
        HiddenTab.Films -> Hidden.FILMS
        HiddenTab.Series -> Hidden.SERIES
        HiddenTab.Channels -> ""
    }
    fun hiddenCount(t: HiddenTab) = if (t == HiddenTab.Channels) hidden.channels.size
    else hidden.groups.count { it.startsWith(kindOf(t) + ":") }

    val tabFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(tabFr) }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH).padding(top = G.SafeV, bottom = G.SafeV - 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Hidden channels & categories", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Clock()
        }
        T(
            "For ${active.name} only. Select an item to show or hide it. You can also hold OK on a channel or category to hide it.",
            size = 13.sp, color = G.TextDim, maxLines = 2,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            items(HiddenTab.entries.toList(), key = { it.name }) { t ->
                val n = hiddenCount(t)
                FocusCard(
                    onClick = { tab = t },
                    focusRequester = if (t == HiddenTab.Live) tabFr else null,
                    corner = 16.dp,
                    tint = if (t == tab) Color(0x33FFFFFF) else G.Cell,
                    modifier = Modifier.height(32.dp),
                ) {
                    Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(t.label, size = 13.sp, weight = if (t == tab) FontWeight.SemiBold else FontWeight.Medium)
                        if (n > 0) T("  $n hidden", size = 12.sp, color = G.Live, weight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Box(Modifier.weight(1f)) {
            if (tab == HiddenTab.Channels) {
                val list = cat.channels.filter { it.key in hidden.channels }
                if (list.isEmpty()) {
                    T("No hidden channels. In Live TV, hold OK on a channel and choose “Hide this channel”.", size = 14.sp, color = G.TextDim, maxLines = 2)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(list, key = { it.key }) { ch ->
                        ToggleRow(
                            label = "${ch.number}  ${ch.name}",
                            detail = ch.group,
                            hidden = true,
                            leading = { LogoChip(ch.logo, ch.name, 28.dp) },
                        ) { store.setChannelHidden(ch.key, false) }
                    }
                }
            } else {
                val kind = kindOf(tab)
                val names = when (tab) {
                    HiddenTab.Live -> cat.channelGroups
                    HiddenTab.Films -> cat.movieCategories
                    else -> cat.seriesCategories
                }
                if (names.isEmpty()) T(if (cat.loading) "Loading…" else "No categories.", size = 14.sp, color = G.TextDim)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(names, key = { it }) { name ->
                        val isHidden = hidden.group(kind, name)
                        val lang = remember(name) { com.bscott.glasstv.data.Languages.detect(name) }
                        val byLanguage = !isHidden && hidden.langHidden(lang)
                        ToggleRow(
                            label = com.bscott.glasstv.data.ChannelMatcher.cleanLabel(name),
                            detail = counts[kind]?.get(name)?.let { "$it" },
                            hidden = isHidden || byLanguage,
                            status = if (byLanguage) "Hidden · " + com.bscott.glasstv.data.Languages.label(lang) else null,
                        ) { if (byLanguage) nav.go(Route.Languages) else store.setGroupHidden(kind, name, !isHidden) }
                    }
                }
            }
        }

        if (!hidden.isEmpty) {
            Spacer(Modifier.height(10.dp))
            PillButton("Show everything again", Icons.Outlined.Visibility, { store.unhideAll() })
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    detail: String?,
    hidden: Boolean,
    status: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onToggle: () -> Unit,
) {
    FocusCard(onClick = onToggle, focusedScale = 1.02f, corner = 12.dp, modifier = Modifier.fillMaxWidth().height(42.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            T(label, size = 14.sp, weight = FontWeight.Medium, color = if (hidden) G.TextFaint else G.Text, modifier = Modifier.weight(1f))
            detail?.let { T(it, size = 12.sp, color = G.TextFaint, modifier = Modifier.padding(end = 16.dp)) }
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (hidden) G.Live else Color(0xFF39C07A)))
            Spacer(Modifier.width(8.dp))
            T(status ?: if (hidden) "Hidden" else "Shown", size = 12.sp, weight = FontWeight.SemiBold, color = G.TextDim, modifier = Modifier.widthIn(min = 54.dp))
            Spacer(Modifier.width(6.dp))
            Icon(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null, tint = tvTint(), modifier = Modifier.size(18.dp))
        }
    }
}
