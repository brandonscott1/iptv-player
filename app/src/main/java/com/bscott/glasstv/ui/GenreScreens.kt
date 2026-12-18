package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.MOVIE_GENRES
import com.bscott.glasstv.data.TV_GENRES

/** Each genre gets its own pair of colours for its tile. */
private val GenrePalette = listOf(
    Color(0xFF5B3FD6) to Color(0xFF2A1B6E), Color(0xFFD6453F) to Color(0xFF6E1B1B), Color(0xFF1E9E8F) to Color(0xFF0D4A43),
    Color(0xFFE08A1E) to Color(0xFF6B3A06), Color(0xFF2F6FE0) to Color(0xFF13306B), Color(0xFFC23E86) to Color(0xFF5C1640),
    Color(0xFF4E9A2E) to Color(0xFF214512), Color(0xFF8B5CF6) to Color(0xFF3B1F7A), Color(0xFF0EA5C6) to Color(0xFF07495A),
)

fun genreName(tv: Boolean, id: Int): String =
    (if (tv) TV_GENRES else MOVIE_GENRES).firstOrNull { it.first == id }?.second ?: "Genre"

/** Films/Series → Genres: a colourful tile per genre, with how many titles you have in it. */
@Composable
fun GenresGrid(tv: Boolean, state: LazyGridState, nav: Navigator) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val counts by produceState(emptyMap<Int, Int>(), tv, if (tv) cat.series else cat.movies) {
        value = runCatching { repo.genreCounts(tv, cat) }.getOrDefault(emptyMap())
    }
    val art by produceState(emptyMap<Int, String>(), tv, if (tv) cat.series else cat.movies) {
        value = runCatching { repo.genreArt(tv, cat) }.getOrDefault(emptyMap())
    }
    val genres = if (tv) TV_GENRES else MOVIE_GENRES
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        state = state,
        contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 16.dp, bottom = G.SafeV),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier.fillMaxSize().pageKeys(rows = 2),
    ) {
        items(genres, key = { it.first }) { (id, name) ->
            val (a, b) = GenrePalette[(genres.indexOfFirst { it.first == id }) % GenrePalette.size]
            FocusCard(
                onClick = { nav.go(Route.Genre(tv, id)) }, style = FocusStyle.Lift, corner = 14.dp, tint = b,
                modifier = Modifier.fillMaxWidth().aspectRatio(2.1f),
            ) {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(a, b)))) {
                    art[id]?.let { url ->
                        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        // The genre's colour washes in from the bottom-left so the name stays readable.
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.linearGradient(
                                    0f to a.copy(alpha = 0.92f), 0.45f to b.copy(alpha = 0.6f), 1f to Color.Transparent,
                                    start = Offset(0f, Float.POSITIVE_INFINITY), end = Offset(Float.POSITIVE_INFINITY, 0f),
                                ),
                            ),
                        )
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0x99000000))))
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                        T(name, size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
                        counts[id]?.takeIf { it > 0 }?.let { n ->
                            T("$n ${if (tv) "series" else if (n == 1) "film" else "films"}", size = 12.sp, color = Color(0xCCFFFFFF))
                        }
                    }
                }
            }
        }
    }
}

private enum class GenreSort(val label: String) { POPULAR("Popular"), NEWEST("Newest"), AZ("A–Z") }

/** One genre: everything you have in it, most popular first (or newest / A–Z). */
@Composable
fun GenreScreen(nav: Navigator, tv: Boolean, id: Int) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val keys by produceState<List<String>?>(null, tv, id, if (tv) cat.series else cat.movies) {
        value = runCatching { repo.genreTitles(tv, id, cat) }.getOrDefault(emptyList())
    }
    var sort by rememberSaveable { mutableStateOf(GenreSort.POPULAR) }
    val sorted = remember(keys, sort, cat) {
        val list = keys.orEmpty()
        fun yearOf(k: String) = (if (tv) cat.seriesByKey[k]?.year else cat.movieByKey[k]?.year)?.toIntOrNull() ?: 0
        fun nameOf(k: String) = (if (tv) cat.seriesByKey[k]?.name else cat.movieByKey[k]?.name).orEmpty().lowercase()
        when (sort) {
            GenreSort.POPULAR -> list
            GenreSort.NEWEST -> list.sortedByDescending { yearOf(it) }
            GenreSort.AZ -> list.sortedBy { nameOf(it) }
        }
    }
    val grid = rememberLazyGridState()
    val sortFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(sortFr) }
    LaunchedEffect(sort) { grid.scrollToItem(0) }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(top = G.SafeV)) {
        Row(Modifier.padding(horizontal = G.SafeH), verticalAlignment = Alignment.CenterVertically) {
            Column {
                T(genreName(tv, id), size = 30.sp, weight = FontWeight.Bold)
                T(
                    when {
                        keys == null -> "Finding ${if (tv) "series" else "films"}…"
                        else -> "${keys!!.size} ${if (tv) "series" else "films"} in your library"
                    },
                    size = 13.sp, color = G.TextDim,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GenreSort.values().forEach { s ->
                    SortChip(s.label, s == sort, if (s == GenreSort.POPULAR) sortFr else null) { sort = s }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (keys != null && sorted.isEmpty()) {
            T(
                "Nothing here yet. Halo is still looking up genres for your library in the background (Settings → Diagnostics shows progress).",
                size = 13.sp, color = G.TextDim, maxLines = 3, modifier = Modifier.padding(horizontal = G.SafeH).width(720.dp),
            )
        }
        val fast = rememberFastScroll()
        Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            state = grid,
            contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 8.dp, bottom = G.SafeV),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize().pageKeys(rows = 2).fastScroll(fast),
        ) {
            items(sorted, key = { it }) { k ->
                if (tv) {
                    val s = cat.seriesByKey[k] ?: return@items
                    ArtCard(tmdbPoster(s.key, true, s.tmdbId, s.name, s.year, s.cover), s.name, s.year ?: "", null, width = 104.dp, height = 156.dp) { nav.go(Route.SeriesInfo(s.key)) }
                } else {
                    val m = cat.movieByKey[k] ?: return@items
                    ArtCard(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), m.name, m.year ?: "", null, width = 104.dp, height = 156.dp) { nav.go(Route.Film(m.key)) }
                }
            }
        }
        FastScrollBubble(fast, grid) { i ->
            sorted.getOrNull(i)?.let { key ->
                when (sort) {
                    GenreSort.AZ -> initialOf((if (tv) cat.seriesByKey[key]?.name else cat.movieByKey[key]?.name).orEmpty())
                    GenreSort.NEWEST -> (if (tv) cat.seriesByKey[key]?.year else cat.movieByKey[key]?.year) ?: positionLabel(i, sorted.size)
                    GenreSort.POPULAR -> positionLabel(i, sorted.size)
                }
            }
        }
        }
    }
}

@Composable
private fun SortChip(label: String, selected: Boolean, focusRequester: FocusRequester?, onClick: () -> Unit) {
    FocusCard(
        onClick = onClick, corner = 17.dp, focusedScale = 1.06f, focusRequester = focusRequester,
        tint = if (selected) Color(0x40FFFFFF) else G.Chip,
        modifier = Modifier.height(34.dp),
    ) {
        Box(Modifier.fillMaxHeight().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            T(label, size = 13.sp, weight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
        }
    }
}
