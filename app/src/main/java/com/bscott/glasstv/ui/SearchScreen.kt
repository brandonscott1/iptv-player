package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp

@Composable
fun SearchScreen(nav: Navigator) {
    val cat by GlassApp.repo.catalogue.collectAsState()
    val now = rememberNow()
    var query by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(true) }
    val boxFr = remember { FocusRequester() }
    LaunchedEffect(typing) { if (!typing) { withFrameNanos { }; requestFocusSafely(boxFr) } }

    val q = query.trim().lowercase()
    val channels = remember(q, cat.channels) { if (q.length < 2) emptyList() else cat.channels.filter { it.name.lowercase().contains(q) }.take(30) }
    val films = remember(q, cat.movies) { if (q.length < 2) emptyList() else cat.movies.filter { it.name.lowercase().contains(q) }.take(30) }
    val series = remember(q, cat.series) { if (q.length < 2) emptyList() else cat.series.filter { it.name.lowercase().contains(q) }.take(30) }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Search", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Clock()
        }
        Spacer(Modifier.height(12.dp))
        FocusCard(onClick = { typing = true }, focusRequester = boxFr, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().height(46.dp)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                T(query.ifBlank { "Channels, films and series" }, size = 15.sp, color = if (query.isBlank()) G.TextFaint else G.Text)
            }
        }
        Spacer(Modifier.height(16.dp))

        if (q.length >= 2 && channels.isEmpty() && films.isEmpty() && series.isEmpty()) {
            T("Nothing matches \"$query\".", size = 14.sp, color = G.TextDim)
        }
        if (channels.isNotEmpty()) {
            RailTitle("Channels")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(channels, key = { it.key }) { ch ->
                    val (cur, _) = cat.nowNext(ch, now)
                    FocusCard(onClick = { nav.go(Route.Live(ch.key, showList = false)) }, modifier = Modifier.width(200.dp).height(48.dp)) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LogoChip(ch.logo, ch.name, 32.dp)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                T("${ch.number}  ${ch.name}", size = 12.sp, weight = FontWeight.SemiBold)
                                T(cur?.title ?: "", size = 11.sp, color = G.TextDim)
                            }
                        }
                    }
                }
            }
        }
        if (films.isNotEmpty()) {
            RailTitle("Films")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(films, key = { it.key }) { m ->
                    ArtCard(m.poster, m.name, m.year ?: "", null, width = 96.dp, height = 144.dp) { nav.go(Route.Film(m.key)) }
                }
            }
        }
        if (series.isNotEmpty()) {
            RailTitle("Series")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(series, key = { it.key }) { s ->
                    ArtCard(s.cover, s.name, s.year ?: "", null, width = 96.dp, height = 144.dp) { nav.go(Route.SeriesInfo(s.key)) }
                }
            }
        }
    }

    if (typing) {
        TextInputDialog(
            label = "Search",
            initial = query,
            keyboardType = KeyboardType.Text,
            onDone = { query = it; typing = false },
            onCancel = { typing = false },
        )
    }
}
