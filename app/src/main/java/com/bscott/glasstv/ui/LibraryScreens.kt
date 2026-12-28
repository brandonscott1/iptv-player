package com.bscott.glasstv.ui

import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.itemsIndexed
import com.bscott.glasstv.data.TmdbRow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Episode
import com.bscott.glasstv.data.Hidden
import com.bscott.glasstv.data.MovieDetail
import com.bscott.glasstv.data.SeriesDetail
import com.bscott.glasstv.data.TmdbEpisode
import com.bscott.glasstv.data.SeriesItem
import com.bscott.glasstv.data.VodItem
import com.bscott.glasstv.data.WatchProgress

// ---------------------------------------------------------------- grids

data class PosterEntry(
    val key: String, val title: String, val image: String?, val meta: String?, val category: String?,
    val tv: Boolean = false, val tmdbId: Int? = null, val year: String? = null,
)

const val DISCOVER = "Discover"
const val MY_LIST = "My List"
const val COLLECTIONS = "Collections"
const val GENRES = "Genres"

@Composable
fun PosterGridScreen(
    title: String,
    entries: List<PosterEntry>,
    byCategory: (String) -> List<PosterEntry>,
    categories: List<String>,
    rows: List<TmdbRow>,
    loading: Boolean,
    nav: Navigator,
    tab: Tab,
    kind: String,
    onOpenKey: (String) -> Unit,
    myList: List<PosterEntry> = emptyList(),
    collections: List<com.bscott.glasstv.data.FilmCollection> = emptyList(),
    onOpen: (PosterEntry) -> Unit,
) {
    var hideAsk by remember { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf(if (rows.isNotEmpty()) DISCOVER else "All") }
    var lastIndex by rememberSaveable { mutableIntStateOf(0) }
    // A remembered category may since have been hidden or removed by the provider.
    if (category == DISCOVER && rows.isEmpty() && !loading) category = "All"
    if (category == MY_LIST && myList.isEmpty()) category = "All"
    if (category == COLLECTIONS && collections.isEmpty() && !loading) category = "All"
    if (category != "All" && category != DISCOVER && category != MY_LIST && category != COLLECTIONS && category != GENRES && categories.isNotEmpty() && category !in categories) category = "All"
    val shown = remember(entries, category, if (category == MY_LIST) myList else null) {
        when (category) {
            "All" -> entries
            DISCOVER, COLLECTIONS, GENRES -> emptyList()
            MY_LIST -> myList
            else -> byCategory(category)
        }
    }
    val gridState = rememberLazyGridState()
    val discoverState = rememberLazyListState()
    val collectionsState = rememberLazyGridState()
    val genresState = rememberLazyGridState()
    val restoreFr = remember { FocusRequester() }
    val chipFr = remember { FocusRequester() }
    var chipsFocused by remember { mutableStateOf(false) }
    // Back from anywhere down the grid/rows: back to the top and onto the category chips.
    BackToTop(enabled = !chipsFocused) {
        if (category == DISCOVER) discoverState.scrollToItem(0) else if (category == COLLECTIONS) collectionsState.scrollToItem(0)
        else if (category == GENRES) genresState.scrollToItem(0) else gridState.scrollToItem(0)
        lastIndex = 0
        withFrameNanos { }
        requestFocusSafely(chipFr)
    }
    SafeEffect(shown.size, category) {
        if (category != DISCOVER && shown.isNotEmpty()) {
            val idx = lastIndex.coerceIn(0, shown.lastIndex.coerceAtLeast(0))
            if (idx > 0) gridState.scrollToItem(idx)
            withFrameNanos { }
            requestFocusSafely(restoreFr)
        }
    }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(top = G.SafeV - 12.dp)) {
        TabBar(tab, nav, Modifier.padding(horizontal = G.SafeH))
        Spacer(Modifier.height(4.dp))
        val chips = (if (rows.isNotEmpty()) listOf(DISCOVER) else emptyList()) + (if (myList.isNotEmpty()) listOf(MY_LIST) else emptyList()) +
            (if (collections.isNotEmpty()) listOf(COLLECTIONS) else emptyList()) +
            listOf(GENRES) +
            "All" + categories.filter { it != "All" && it != DISCOVER && it != MY_LIST && it != COLLECTIONS && it != GENRES }
        CategoryChips(
            chips, category,
            onLongPress = { if (it != "All" && it != DISCOVER && it != MY_LIST && it != COLLECTIONS && it != GENRES) hideAsk = it },
            selectedFocus = chipFr, onFocusedChange = { chipsFocused = it },
        ) { category = it; lastIndex = 0 }
        if (category == DISCOVER) {
            DiscoverRows(rows, discoverState) { onOpenKey(it) }
            return@Column
        }
        if (category == GENRES) {
            GenresGrid(tv = tab == Tab.Series, state = genresState, nav = nav)
            return@Column
        }
        if (category == COLLECTIONS) {
            CollectionsGrid(collections, collectionsState, null, nav)
            return@Column
        }
        if (shown.isEmpty()) {
            T(if (loading) "Loading…" else "Nothing here yet.", size = 14.sp, color = G.TextDim, modifier = Modifier.padding(horizontal = G.SafeH, vertical = 20.dp))
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            state = gridState,
            contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 16.dp, bottom = G.SafeV),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier.fillMaxSize().pageKeys(rows = 3),
        ) {
            itemsIndexed(shown, key = { _, e -> e.key }) { i, e ->
                PosterCard(
                    e,
                    focusRequester = if (i == lastIndex.coerceIn(0, shown.lastIndex.coerceAtLeast(0))) restoreFr else null,
                    onFocus = { lastIndex = i },
                    onClick = { onOpen(e) },
                )
            }
        }

    }

    hideAsk?.let { name ->
        OptionsDialog(
            title = com.bscott.glasstv.data.ChannelMatcher.cleanLabel(name),
            subtitle = "Hidden categories disappear for this profile. Bring them back in Settings → Hidden channels & categories.",
            options = listOf(MenuOption("Hide this category", Icons.Outlined.VisibilityOff) {
                GlassApp.repo.store.setGroupHidden(kind, name, true)
                if (category == name) { category = "All"; lastIndex = 0 }
            }),
            onDismiss = { hideAsk = null },
        )
    }
}

@Composable
fun CategoryChips(
    options: List<String>,
    selected: String,
    horizontalPadding: Dp = G.SafeH,
    onLongPress: ((String) -> Unit)? = null,
    selectedFocus: FocusRequester? = null,
    onFocusedChange: ((Boolean) -> Unit)? = null,
    onSelect: (String) -> Unit,
) {
    LazyRow(
        modifier = if (onFocusedChange != null) Modifier.onFocusChanged { onFocusedChange(it.hasFocus) } else Modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 10.dp),
    ) {
        items(options.distinct(), key = { it }) { c ->
            FocusCard(
                onClick = { onSelect(c) },
                onLongClick = onLongPress?.let { f -> { f(c) } },
                onMenu = onLongPress?.let { f -> { f(c) } },
                focusRequester = if (c == selected) selectedFocus else null,
                corner = 14.dp, focusedScale = 1.06f, modifier = Modifier.height(28.dp),
            ) {
                Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (c == selected) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(G.Accent))
                        Spacer(Modifier.width(6.dp))
                    }
                    T(com.bscott.glasstv.data.ChannelMatcher.cleanLabel(c), size = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PosterCard(e: PosterEntry, focusRequester: FocusRequester?, onFocus: () -> Unit, onClick: () -> Unit) {
    Column {
        FocusCard(
            onClick = onClick,
            onFocus = onFocus,
            focusRequester = focusRequester,
            corner = 10.dp,
            style = FocusStyle.Lift,
            tint = G.Chip,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
        ) {
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                T(e.title, size = 12.sp, color = G.TextDim, maxLines = 4)
            }
            val img = tmdbPoster(e.key, e.tv, e.tmdbId, e.title, e.year, e.image)
            AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(5.dp))
        T(e.title, size = 11.sp, weight = FontWeight.Medium)
        e.meta?.let { T(it, size = 10.sp, color = G.TextFaint) }
    }
}

private fun filmCard(m: VodItem) = PosterEntry(
    m.key, m.name, m.poster, listOfNotNull(m.year, m.rating?.let { r -> "★ $r" }).joinToString("  ·  ").ifBlank { null },
    m.category, false, m.tmdbId, m.year,
)

private fun seriesCard(s: SeriesItem) = PosterEntry(
    s.key, s.name, s.cover, listOfNotNull(s.year, s.genre?.split(',')?.firstOrNull()?.trim()).joinToString("  ·  ").ifBlank { null },
    s.category, true, s.tmdbId, s.year,
)

@Composable
fun FilmsScreen(nav: Navigator) {
    val cat by GlassApp.repo.visible.collectAsState()
    val loaded by GlassApp.repo.libraryLoaded.collectAsState()
    val saved by GlassApp.repo.store.myList.collectAsState()
    val rows by GlassApp.repo.tmdbRows.collectAsState()
    // Cards are made as they scroll into view, so this opens straight away however big the library.
    val all = remember(cat.movies) { MappedList(cat.movies, ::filmCard) }
    val mine = remember(cat.movies, saved) {
        saved.filter { it.startsWith("f:") }.mapNotNull { cat.movieByKey[it.removePrefix("f:")] }.uniqueBy { it.key }.map(::filmCard)
    }
    PosterGridScreen(
        "Films", all, { c -> MappedList(cat.moviesByCategory[c].orEmpty(), ::filmCard) }, cat.movieCategories, rows.films,
        cat.loading || (!loaded && cat.movies.isEmpty()), nav, Tab.Films, Hidden.FILMS, { nav.go(Route.Film(it)) }, mine, rememberVisibleCollections(cat),
    ) { nav.go(Route.Film(it.key)) }
}

@Composable
fun SeriesListScreen(nav: Navigator) {
    val cat by GlassApp.repo.visible.collectAsState()
    val loaded by GlassApp.repo.libraryLoaded.collectAsState()
    val saved by GlassApp.repo.store.myList.collectAsState()
    val rows by GlassApp.repo.tmdbRows.collectAsState()
    val all = remember(cat.series) { MappedList(cat.series, ::seriesCard) }
    val mine = remember(cat.series, saved) {
        saved.filter { it.startsWith("s:") }.mapNotNull { cat.seriesByKey[it.removePrefix("s:")] }.uniqueBy { it.key }.map(::seriesCard)
    }
    PosterGridScreen(
        "Series", all, { c -> MappedList(cat.seriesByCategory[c].orEmpty(), ::seriesCard) }, cat.seriesCategories, rows.series,
        cat.loading || (!loaded && cat.series.isEmpty()), nav, Tab.Series, Hidden.SERIES, { nav.go(Route.SeriesInfo(it)) }, mine,
    ) { nav.go(Route.SeriesInfo(it.key)) }
}

// ---------------------------------------------------------------- shared detail layout

private val detailScrims = listOf(
    Brush.horizontalGradient(0f to Color(0xEB0B0D12), 0.35f to Color(0xA60B0D12), 0.62f to Color(0x330B0D12), 1f to Color.Transparent),
    Brush.verticalGradient(0f to Color(0x4D0B0D12), 0.25f to Color.Transparent, 0.55f to Color(0x4D0B0D12), 0.78f to Color(0xF20B0D12), 1f to G.Bg),
)
private val posterOnlyScrims = detailScrims + androidx.compose.ui.graphics.SolidColor(Color(0xB30B0D12))

@Composable
fun ActionButton(label: String, icon: ImageVector?, onClick: () -> Unit, focusRequester: FocusRequester? = null, modifier: Modifier = Modifier) {
    PillButton(label, icon, onClick, modifier, focusRequester, height = 42.dp)
}

@Composable
private fun OutlineBadge(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Transparent)
            .padding(0.dp)
    ) {
        Box(Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0x22FFFFFF)).padding(horizontal = 6.dp, vertical = 1.dp)) {
            T(text, size = 11.sp, weight = FontWeight.Medium)
        }
    }
}

// ---------------------------------------------------------------- film detail

@Composable
fun FilmDetailScreen(nav: Navigator, key: String) {
    val repo = GlassApp.repo
    val cat by repo.catalogue.collectAsState()
    val progressMap by repo.store.progress.collectAsState()
    val item = cat.movieByKey[key]
    val libraryLoaded by repo.libraryLoaded.collectAsState()
    if (item == null) {
        // Opened from Continue Watching straight after start-up: wait for the library, then show it.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            T(if (libraryLoaded) "This film is no longer available." else "Loading your library…", size = 16.sp)
        }
        return
    }
    val detail by safeState<MovieDetail?>(null, item.key) { value = repo.movieDetail(item) }
    val progress: WatchProgress? = progressMap["m:${item.key}"]
    val playFr = remember { FocusRequester() }
    SafeEffect(Unit) { withFrameNanos { }; requestFocusSafely(playFr) }

    var versionsOpen by remember { mutableStateOf(false) }
    var firstSource by remember { mutableStateOf<com.bscott.glasstv.data.StreamSource?>(null) }
    fun play(fromStart: Boolean) {
        val sources = firstSource?.let { f -> listOf(f) + item.sources.filter { it != f } } ?: item.sources
        nav.go(
            Route.Play(
                PlayRequest(
                    progressKey = "m:${item.key}", kind = "movie", title = item.name,
                    subtitle = listOfNotNull(item.year, detail?.genre?.split(',')?.firstOrNull()?.trim()).joinToString(" · "),
                    image = repo.tmdb.value[item.key]?.backdrop ?: detail?.backdrop ?: item.backdrop ?: item.poster, sources = sources, refKey = item.key,
                    startMs = if (fromStart || progress == null || progress.watched) 0 else progress.positionMs,
                )
            )
        )
    }

    val tmdb by safeState(repo.tmdb.value[item.key], item.key) { value = repo.tmdbForMovie(item) }
    val wide = tmdb?.backdrop ?: detail?.backdrop ?: item.backdrop
    val posterImg = tmdb?.poster ?: repo.knownArt(item.key)?.poster ?: item.poster
    val runtimeSecs = detail?.durationSecs ?: tmdb?.runtimeMins?.times(60)
    val shownCat by repo.visible.collectAsState()
    val collection = rememberVisibleCollections(shownCat).firstOrNull { item.key in it.filmKeys }
    val similar by safeState(emptyList<VodItem>(), shownCat.movies, item.key) {
        value = withContext(Dispatchers.Default) {
            // Same category first (pre-indexed), topped up from the rest; capped at 16.
            val out = ArrayList<VodItem>(16)
            for (m in shownCat.moviesByCategory[item.category].orEmpty()) { if (out.size >= 16) break; if (m.key != item.key && out.none { it.key == m.key }) out.add(m) }
            if (out.size < 16) {
                val taken = out.mapTo(HashSet()) { it.key }
                for (m in shownCat.movies) { if (out.size >= 16) break; if (m.key != item.key && m.key !in taken) out.add(m) }
            }
            out
        }
    }
    val posterOnly = wide == null && posterImg != null
    val genre = detail?.genre?.split(',')?.firstOrNull()?.trim() ?: tmdb?.genres?.firstOrNull()
    val resumable = progress != null && !progress.watched && progress.positionMs > 0

    val detailList = rememberLazyListState()
    // Coming back up to Play: Android's own "bring into view" scroll only nudges the list far
    // enough to show the button (and would cancel an immediate scroll of ours), so wait for it
    // to start, then take over and show the whole hero, title included.
    var heroFocused by remember { mutableStateOf(false) }
    SafeEffect(heroFocused) {
        if (heroFocused) {
            kotlinx.coroutines.delay(120)
            detailList.animateScrollToItem(0)
            if (detailList.firstVisibleItemIndex != 0 || detailList.firstVisibleItemScrollOffset != 0) detailList.scrollToItem(0)
        }
    }
    FrostedBackdrop(wide ?: posterImg, scrims = if (posterOnly) posterOnlyScrims else detailScrims) {
        LazyColumn(Modifier.fillMaxSize(), state = detailList) {
            item(key = "hero") {
                // Whenever Play/Resume is focused, show the whole hero (title included), not just the button.
                Box(Modifier.fillMaxWidth().height(410.dp).onFocusChanged { heroFocused = it.hasFocus }) {
                    if (posterOnly) {
                        // Only a portrait poster: show it as a card on the right rather than stretched.
                        AsyncImage(
                            model = posterImg,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = G.SafeH + 24.dp, top = 30.dp)
                                .height(280.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }
                    Clock(Modifier.align(Alignment.TopEnd).padding(top = G.SafeV, end = G.SafeH))
                    Column(Modifier.align(Alignment.BottomStart).padding(start = G.SafeH, bottom = 22.dp)) {
                        TitleOrLogo(item.name, tmdb?.logo)
                        Spacer(Modifier.height(4.dp))
                        val meta = listOfNotNull(
                            item.year ?: detail?.year ?: tmdb?.year,
                            genre,
                            formatDuration(runtimeSecs),
                            (item.rating ?: tmdb?.rating)?.let { "★ $it" },
                        ).joinToString("  ·  ")
                        val age = rememberAgeRating(false, item.key, item.tmdbId ?: tmdb?.id, item.name, item.year)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (age != null) { AgeBadge(age); Spacer(Modifier.width(10.dp)) }
                            if (meta.isNotBlank()) T(meta, size = 14.sp, color = G.TextDim, weight = FontWeight.Medium, shadow = ArtShadow)
                        }
                        Spacer(Modifier.height(6.dp))
                        T(
                            com.bscott.glasstv.data.Languages.englishFirst(detail?.plot, tmdb?.overview, item.plot) ?: if (detail == null) "Loading details…" else "",
                            size = 14.sp, maxLines = 3, modifier = Modifier.widthIn(max = 540.dp), shadow = ArtShadow,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            PillButton(
                                if (resumable) "Resume" else "Play",
                                Icons.Filled.PlayArrow, { play(false) }, focusRequester = playFr,
                            )
                            if (resumable) PillButton("Start over", Icons.Filled.Replay, { play(true) })
                            MyListButton(com.bscott.glasstv.data.myListFilm(item.key), pill = true)
                            RateButton(com.bscott.glasstv.data.myListFilm(item.key), item.name, pill = true)
                            if (item.sources.size > 1) PillButton("Versions (${item.sources.size})", Icons.Filled.Layers, { versionsOpen = true })
                            if (resumable) {
                                Spacer(Modifier.width(6.dp))
                                ProgressLine(progress?.fraction ?: 0f, Modifier.width(110.dp), height = 4.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                T(formatMsLeft(progress.positionMs, progress.durationMs), size = 12.sp, color = G.TextDim)
                            }
                        }
                    }
                }
            }
            collection?.let { col ->
                shelf("collection", col.name) {
                    itemsIndexed(col.filmKeys.uniqueBy { it }, key = { _, k -> "c$k" }) { i, k ->
                        val m = shownCat.movieByKey[k] ?: return@itemsIndexed
                        PosterTile(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), "${i + 1}. ${m.name}", if (k == item.key) "You're here" else m.year) {
                            if (k != item.key) nav.go(Route.Film(k))
                        }
                    }
                }
            }
            if (similar.isNotEmpty()) shelf("similar", "More like this") {
                items(similar, key = { it.key }) { m -> PosterTile(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), m.name, m.year) { nav.go(Route.Film(m.key)) } }
            }
            item(key = "about") {
                Column(Modifier.padding(horizontal = G.SafeH).padding(top = 8.dp, bottom = G.SafeV)) {
                    T("About", size = 16.sp, weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        InfoColumn("Genre", detail?.genre ?: tmdb?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", "))
                        InfoColumn("Released", item.year ?: detail?.year ?: tmdb?.year)
                        InfoColumn("Runtime", formatDuration(runtimeSecs))
                        InfoColumn("Rating", (item.rating ?: tmdb?.rating)?.let { "★ $it" })
                        InfoColumn("Director", detail?.director ?: tmdb?.director)
                    }
                    (detail?.cast ?: tmdb?.cast?.takeIf { it.isNotEmpty() }?.joinToString(", "))?.let {
                        Spacer(Modifier.height(12.dp))
                        InfoColumn("Cast", it, maxLines = 2)
                    }
                }
            }
        }
    }
    if (versionsOpen) {
        OptionsDialog(
            title = "Versions",
            subtitle = "Play picks the first one; if a version fails, the next is tried automatically.",
            options = item.sources.mapIndexed { i, src ->
                MenuOption((src.label ?: src.providerName) + if (i == 0 && firstSource == null || src == firstSource) "  ✓" else "", Icons.Filled.PlayArrow) {
                    firstSource = src; versionsOpen = false; play(fromStart = false)
                }
            },
            onDismiss = { versionsOpen = false },
        )
    }
}

@Composable
private fun InfoColumn(label: String, value: String?, maxLines: Int = 1) {
    if (value.isNullOrBlank()) return
    Column(Modifier.widthIn(max = 520.dp)) {
        T(label.uppercase(), size = 10.sp, color = G.TextFaint, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        T(value, size = 13.sp, color = G.Text, maxLines = maxLines)
    }
}

// ---------------------------------------------------------------- series detail

@Composable
fun SeriesDetailScreen(nav: Navigator, key: String) {
    val repo = GlassApp.repo
    val cat by repo.catalogue.collectAsState()
    val progressMap by repo.store.progress.collectAsState()
    val item = cat.seriesByKey[key]
    val libraryLoaded by repo.libraryLoaded.collectAsState()
    if (item == null) {
        // Opened from Continue Watching straight after start-up: wait for the library, then show it.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            T(if (libraryLoaded) "This series is no longer available." else "Loading your library…", size = 16.sp)
        }
        return
    }
    var error by remember { mutableStateOf<String?>(null) }
    // Merged duplicates: the copies still shown for this profile; each has its own episode list.
    val shownVersions = remember(item) { (repo.visible.value.seriesByKey[key]?.versions ?: item.versions) }
    var versionId by rememberSaveable { mutableStateOf(repo.seriesVersionChoice[key] ?: shownVersions.firstOrNull()?.seriesId) }
    val detail by safeState<SeriesDetail?>(null, item.key, versionId) {
        value = null
        versionId?.let { repo.seriesVersionChoice[key] = it }
        value = try { repo.seriesDetail(repo.seriesAsChosen(item)) } catch (e: Exception) { error = e.message ?: "Couldn't load episodes"; null }
    }

    val seasons = detail?.seasons.orEmpty()
    val allEpisodes = remember(detail) { seasons.values.flatten() }

    // Resume target: the latest episode touched; if finished, the one after it.
    val resume: Pair<Episode, WatchProgress?>? = remember(detail, progressMap) {
        val latest = progressMap.values.filter { it.kind == "episode" && it.refKey == item.key }.maxByOrNull { it.updatedAt }
        val ep = latest?.let { l -> allEpisodes.firstOrNull { it.season == l.season && it.episode == l.episode } }
        when {
            ep == null -> allEpisodes.firstOrNull()?.let { it to null }
            latest != null && latest.watched -> allEpisodes.getOrNull(allEpisodes.indexOf(ep) + 1)?.let { it to null } ?: (ep to latest)
            else -> ep to latest
        }
    }

    var season by rememberSaveable { mutableIntStateOf(-1) }
    SafeEffect(detail) {
        if (detail != null && (season == -1 || season !in seasons.keys)) {
            season = resume?.first?.season ?: seasons.keys.firstOrNull() ?: 1
        }
    }
    val episodes = seasons[season].orEmpty()
    val tmdb by safeState(repo.tmdb.value[item.key], item.key) { value = repo.tmdbForSeries(item) }
    val tmdbEps by safeState<Map<Int, TmdbEpisode>>(emptyMap(), tmdb?.id, season) {
        val t = tmdb
        value = if (t != null && season > 0) repo.tmdbSeason(t, season).associateBy { it.episode } else emptyMap()
    }

    val resumeFr = remember { FocusRequester() }
    SafeEffect(detail != null) { withFrameNanos { }; requestFocusSafely(resumeFr) }

    fun play(ep: Episode, startMs: Long) {
        nav.go(
            Route.Play(
                PlayRequest(
                    progressKey = ep.key, kind = "episode", title = item.name,
                    subtitle = "S${ep.season} E${ep.episode} · ${ep.title}",
                    image = ep.image ?: detail?.backdrop ?: item.cover,
                    sources = listOf(ep.source), refKey = item.key,
                    season = ep.season, episode = ep.episode, startMs = startMs,
                )
            )
        )
    }

    FrostedBackdrop(tmdb?.backdrop ?: detail?.backdrop ?: item.backdrop ?: item.cover, scrims = detailScrims) {
        Column(Modifier.fillMaxSize().padding(horizontal = G.SafeH, vertical = G.SafeV)) {
            Row { Spacer(Modifier.weight(1f)); Clock() }
            Spacer(Modifier.height(16.dp))
            TitleOrLogo(item.name, tmdb?.logo, logoHeight = 72.dp, textSize = 40.sp)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rememberAgeRating(true, item.key, item.tmdbId ?: tmdb?.id, item.name, item.year)?.let { AgeBadge(it) }
                val meta = listOfNotNull(
                    item.year ?: detail?.year,
                    if (seasons.isNotEmpty()) "${seasons.size} season${if (seasons.size == 1) "" else "s"}" else null,
                    (detail?.genre ?: item.genre)?.split(',')?.firstOrNull()?.trim(),
                ).joinToString("  ·  ")
                if (meta.isNotBlank()) T(meta, size = 13.sp, color = G.TextDim)
                item.rating?.let { OutlineBadge("★ $it") }
            }
            Spacer(Modifier.height(8.dp))
            T(com.bscott.glasstv.data.Languages.englishFirst(detail?.plot, item.plot, tmdb?.overview) ?: "", size = 14.sp, maxLines = 2, modifier = Modifier.widthIn(max = 540.dp), shadow = ArtShadow)
            Spacer(Modifier.height(16.dp))

            when {
                detail == null && error == null -> T("Loading episodes…", size = 13.sp, color = G.TextDim)
                error != null -> T("Couldn't load episodes: $error", size = 13.sp, color = G.TextDim)
                resume == null -> T("No episodes found.", size = 13.sp, color = G.TextDim)
                else -> {
                    val (ep, prog) = resume
                    val resuming = prog != null && !prog.watched && prog.positionMs > 0
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ActionButton(
                            (if (resuming) "Resume" else "Play") + " S${ep.season}E${ep.episode}",
                            Icons.Filled.PlayArrow,
                            { play(ep, if (resuming) prog?.positionMs ?: 0L else 0L) },
                            resumeFr,
                        )
                        MyListButton(com.bscott.glasstv.data.myListSeries(key), pill = false)
                        RateButton(com.bscott.glasstv.data.myListSeries(key), item.name, pill = false)
                    }
                }
            }

            if (shownVersions.size > 1) {
                Spacer(Modifier.height(10.dp))
                // Unique labels (two copies can sit in identically named categories).
                val labels = shownVersions.mapIndexed { i, v ->
                    if (shownVersions.count { it.label == v.label } > 1) "${v.label} (${i + 1})" else v.label
                }
                val selected = labels.getOrNull(shownVersions.indexOfFirst { it.seriesId == versionId }.coerceAtLeast(0)).orEmpty()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Version", size = 12.sp, color = G.TextDim)
                    CategoryChips(labels, selected, horizontalPadding = 10.dp) { l ->
                        versionId = shownVersions.getOrNull(labels.indexOf(l))?.seriesId ?: versionId
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (seasons.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 6.dp), modifier = Modifier.weight(1f, fill = false)) {
                        items(seasons.keys.toList(), key = { it }) { s ->
                            FocusCard(onClick = { season = s }, corner = 14.dp, focusedScale = 1.06f, modifier = Modifier.height(28.dp)) {
                                Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (s == season) {
                                        Box(Modifier.size(6.dp).clip(CircleShape).background(G.Accent))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    T("Season $s", size = 12.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    val note = com.bscott.glasstv.data.gapNote(detail?.gaps?.get(season).orEmpty(), shownVersions.size)
                    T(listOfNotNull("${episodes.size} episodes", note).joinToString("  ·  "), size = 12.sp, color = G.TextDim, maxLines = 1)
                }
                Spacer(Modifier.height(6.dp))
                val epListState = rememberLazyListState()
                LazyRow(state = epListState, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(episodes.uniqueBy { it.key }, key = { it.key }) { ep ->
                        val p = progressMap[ep.key]
                        EpisodeCard(ep, p, tmdbEps[ep.episode], detail?.backdrop ?: item.cover, 200.dp) {
                            play(ep, if (p != null && !p.watched) p.positionMs else 0L)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeCard(ep: Episode, p: WatchProgress?, extra: TmdbEpisode?, fallbackImage: String?, width: Dp, onClick: () -> Unit) {
    // Providers often have no stills and titles like "Episode 3": fill both in from TMDB.
    val title = if (extra?.name != null && Regex("""^(episode|ep\.?)\s*\d+$""", RegexOption.IGNORE_CASE).matches(ep.title)) extra.name else ep.title
    val secs = ep.durationSecs ?: extra?.runtimeMins?.times(60)
    FocusCard(onClick = onClick, corner = 10.dp, style = FocusStyle.Lift, tint = G.Chip, modifier = Modifier.width(width).height(96.dp)) {
        AsyncImage(model = ep.image ?: extra?.still ?: fallbackImage, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Color(0xB30B0D12))
                .padding(horizontal = 9.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("E${ep.episode} · $title", size = 12.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                formatDuration(secs)?.let { T(it, size = 11.sp, color = G.TextDim) }
            }
            when {
                p?.watched == true -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = tvTint(), modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    T("Watched", size = 11.sp, color = G.TextDim)
                }
                p != null && p.positionMs > 0 -> {
                    Spacer(Modifier.height(4.dp))
                    ProgressLine(p.fraction, Modifier.fillMaxWidth())
                }
            }
        }
    }
}


/** Films/Series → Discover: TMDB rows (trending, popular, genres) of titles you have. */
@Composable
private fun DiscoverRows(rows: List<TmdbRow>, listState: androidx.compose.foundation.lazy.LazyListState, onOpen: (String) -> Unit) {
    var focusedRow by rememberSaveable { mutableIntStateOf(0) }
    var focusedItem by rememberSaveable { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    SafeEffect(rows.isNotEmpty()) {
        if (rows.isEmpty()) return@SafeEffect
        val r = focusedRow.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
        if (r > 0) listState.scrollToItem(r)
        withFrameNanos { }
        requestFocusSafely(fr)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 10.dp, bottom = G.SafeV)) {
        rows.forEachIndexed { r, row ->
            item(key = row.id) {
                val start = if (r == focusedRow) (focusedItem - 1).coerceAtLeast(0) else 0
                val rowState = rememberLazyListState(initialFirstVisibleItemIndex = start)
                val ranked = row.id.endsWith("-trending")
                Column {
                    T(if (ranked) (if (row.tv) "Top 10 Series" else "Top 10 Films") else row.title, size = 16.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = G.SafeH, top = 6.dp))
                    LazyRow(
                        state = rowState,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 14.dp, bottom = 10.dp),
                    ) {
                        itemsIndexed(if (ranked) row.items.take(10) else row.items, key = { _, it -> it.key }) { i, it ->
                            val fr0 = if (r == focusedRow.coerceIn(0, rows.lastIndex.coerceAtLeast(0)) && i == focusedItem.coerceIn(0, row.items.lastIndex.coerceAtLeast(0))) fr else null
                            if (ranked) {
                                RankedPosterCard(i + 1, it, focusRequester = fr0, onFocus = { focusedRow = r; focusedItem = i }) { onOpen(it.key) }
                                return@itemsIndexed
                            }
                            val art = rememberCardArt(it)
                            WideCard(
                                image = art.image, logo = art.logo, titleOnArt = art.needsTitle,
                                title = it.title,
                                subtitle = listOfNotNull(it.year, it.rating?.let { r -> "★ $r" }).joinToString("  ·  "),
                                focusRequester = if (r == focusedRow.coerceIn(0, rows.lastIndex.coerceAtLeast(0)) && i == focusedItem.coerceIn(0, row.items.lastIndex.coerceAtLeast(0))) fr else null,
                                onFocus = { focusedRow = r; focusedItem = i },
                            ) { onOpen(it.key) }
                        }
                    }
                }
            }
        }
    }
}


/** Thumbs up / down for a film or series (this profile only). */
@Composable
private fun RateButton(id: String, title: String, pill: Boolean) {
    val store = GlassApp.repo.store
    val ratings by store.ratings.collectAsState()
    val r = ratings[id]?.first ?: 0
    var open by remember { mutableStateOf(false) }
    val label = when { r > 0 -> "Liked"; r < 0 -> "Not for me"; else -> "Rate" }
    val icon = if (r < 0) Icons.Filled.ThumbDown else if (r > 0) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp
    if (pill) PillButton(label, icon, { open = true }) else ActionButton(label, icon, { open = true })
    if (open) {
        OptionsDialog(
            title = "Rate ${com.bscott.glasstv.data.ChannelMatcher.displayTitle(title)}",
            subtitle = "Ratings shape your recommendations. Only this profile sees them.",
            options = listOfNotNull(
                MenuOption(if (r > 0) "I like this  ✓" else "I like this", Icons.Filled.ThumbUp) { store.rate(id, 1) },
                MenuOption(if (r < 0) "Not for me  ✓" else "Not for me", Icons.Filled.ThumbDown) { store.rate(id, -1) },
                if (r != 0) MenuOption("Remove rating", Icons.Filled.Close) { store.rate(id, 0) } else null,
            ),
            onDismiss = { open = false },
        )
    }
}

/** "My List" / "In My List" toggle for film and series pages. */
@Composable
private fun MyListButton(id: String, pill: Boolean) {
    val store = GlassApp.repo.store
    val list by store.myList.collectAsState()
    val inList = id in list
    val label = if (inList) "In My List" else "My List"
    val icon = if (inList) Icons.Filled.Check else Icons.Filled.Add
    if (pill) PillButton(label, icon, { store.toggleMyList(id) })
    else ActionButton(label, icon, { store.toggleMyList(id) })
}
