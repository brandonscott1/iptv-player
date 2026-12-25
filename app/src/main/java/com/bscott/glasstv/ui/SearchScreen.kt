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
import androidx.compose.runtime.produceState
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
import kotlinx.coroutines.asCoroutineDispatcher

@Composable
fun SearchScreen(nav: Navigator) {
    val cat by GlassApp.repo.visible.collectAsState()
    val now = rememberNow()
    var query by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(true) }
    val boxFr = remember { FocusRequester() }
    LaunchedEffect(typing) { if (!typing) { withFrameNanos { }; requestFocusSafely(boxFr) } }

    val q = com.bscott.glasstv.data.ChannelMatcher.searchKey(query)
    // Searched in the background after a short pause in typing, against pre-lowercased names.
    val results by produceState(SearchResults(), q, cat) {
        if (q.length < 2) { value = SearchResults(); return@produceState }
        kotlinx.coroutines.delay(220)
        // One low-priority search thread: a new letter cancels the previous scan, scans never pile
        // up, and the interface always wins the CPU.
        value = kotlinx.coroutines.withContext(SearchThread.dispatcher) {
            val repo = GlassApp.repo
            val job = coroutineContext[kotlinx.coroutines.Job]
            val active = { job?.isActive != false }
            fun <T> find(items: List<T>, name: (T) -> String, pop: (T) -> Double): List<T> =
                com.bscott.glasstv.data.ChannelMatcher.rankMatches(items.size, { name(items[it]) }, q, { pop(items[it]) }, active = active)
                    .map { items[it] }
            SearchResults(
                find(cat.channels, { it.name }) { 0.0 },
                find(cat.movies, { it.name }) { repo.popularityOf(it.key) },
                find(cat.series, { it.name }) { repo.popularityOf(it.key) },
            )
        }
    }
    // Actor search (TMDB): titles in your library with the person named, after the plain matches.
    val person by produceState<com.bscott.glasstv.data.Repository.PersonResults?>(null, q, cat) {
        value = null
        if (q.length < 4) return@produceState
        kotlinx.coroutines.delay(400)
        value = runCatching { GlassApp.repo.searchPerson(query.trim(), cat) }.getOrNull()
    }
    var recentVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val recent = remember(recentVersion) { GlassApp.repo.store.recentSearches() }
    val channels = results.channels
    val films = results.films
    val series = results.series

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        TabBar(Tab.Search, nav)
        Spacer(Modifier.height(12.dp))
        FocusCard(onClick = { typing = true }, focusRequester = boxFr, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().height(46.dp)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = tvTint(), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                T(query.ifBlank { "Channels, films, series and actors" }, size = 15.sp, color = if (query.isBlank()) G.TextFaint else G.Text)
            }
        }
        Spacer(Modifier.height(16.dp))

        if (q.length < 2 && recent.isNotEmpty()) {
            RailTitle("Recent searches")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(recent, key = { it }) { r -> PillButton(r, onClick = { query = r; typing = false }) }
                item(key = "clear") {
                    PillButton("Clear", onClick = { GlassApp.repo.store.clearRecentSearches(); recentVersion++ })
                }
            }
        }
        if (q.length >= 2 && channels.isEmpty() && films.isEmpty() && series.isEmpty() && person == null) {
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
                    ArtCard(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), m.name, listOfNotNull(m.year, rememberAgeRating(false, m.key, m.tmdbId, m.name, m.year)).joinToString(" · "), null, width = 96.dp, height = 144.dp) { nav.go(Route.Film(m.key)) }
                }
            }
        }
        if (series.isNotEmpty()) {
            RailTitle("Series")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(series, key = { it.key }) { s ->
                    ArtCard(tmdbPoster(s.key, true, s.tmdbId, s.name, s.year, s.cover), s.name, listOfNotNull(s.year, rememberAgeRating(true, s.key, s.tmdbId, s.name, s.year)).joinToString(" · "), null, width = 96.dp, height = 144.dp) { nav.go(Route.SeriesInfo(s.key)) }
                }
            }
        }
        person?.let { p ->
            if (p.films.isNotEmpty()) {
                RailTitle("Films with ${p.name}")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(p.films, key = { "p" + it.key }) { m ->
                        ArtCard(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), m.name, listOfNotNull(m.year, rememberAgeRating(false, m.key, m.tmdbId, m.name, m.year)).joinToString(" · "), null, width = 96.dp, height = 144.dp) { nav.go(Route.Film(m.key)) }
                    }
                }
            }
            if (p.series.isNotEmpty()) {
                RailTitle("Series with ${p.name}")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(p.series, key = { "p" + it.key }) { s ->
                        ArtCard(tmdbPoster(s.key, true, s.tmdbId, s.name, s.year, s.cover), s.name, listOfNotNull(s.year, rememberAgeRating(true, s.key, s.tmdbId, s.name, s.year)).joinToString(" · "), null, width = 96.dp, height = 144.dp) { nav.go(Route.SeriesInfo(s.key)) }
                    }
                }
            }
        }
    }

    // Remember searches that found something.
    LaunchedEffect(results, person) {
        if (q.length >= 2 && (channels.isNotEmpty() || films.isNotEmpty() || series.isNotEmpty() || person != null)) {
            GlassApp.repo.store.addRecentSearch(query)
            recentVersion++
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

private data class SearchResults(
    val channels: List<com.bscott.glasstv.data.Channel> = emptyList(),
    val films: List<com.bscott.glasstv.data.VodItem> = emptyList(),
    val series: List<com.bscott.glasstv.data.SeriesItem> = emptyList(),
)

/** The single, low-priority thread searches run on. */
private object SearchThread {
    val dispatcher: kotlinx.coroutines.CoroutineDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "halo-search")
            .apply { isDaemon = true }
    }.asCoroutineDispatcher()
}
