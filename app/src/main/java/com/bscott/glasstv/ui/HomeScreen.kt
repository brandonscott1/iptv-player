package com.bscott.glasstv.ui

import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.bscott.glasstv.PreviewMode
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.data.SeriesItem
import com.bscott.glasstv.data.TmdbInfo
import com.bscott.glasstv.data.WatchProgress
import kotlinx.coroutines.delay

/** One page of the Home "top shelf". */
private data class Hero(
    val key: String,
    val title: String,
    val backdrop: String?,
    val logo: String?,
    val meta: String,
    val plot: String?,
    val primary: String,
    val onPrimary: () -> Unit,
    val onInfo: () -> Unit,
    val tv: Boolean = false,
)

/**
 * The Home carousel from last time, shown straight away at start-up while the (large) library
 * loads, so Home is never an empty screen. Selecting one waits for the library, then opens it.
 */
private object HeroCache {
    private fun prefs() = GlassApp.instance.getSharedPreferences("halo-cache", android.content.Context.MODE_PRIVATE)

    fun load(nav: Navigator): List<Hero> = runCatching {
        val arr = org.json.JSONArray(prefs().getString("heroes", null) ?: return emptyList())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val key = o.getString("key")
            val tv = o.optBoolean("tv")
            val open = { if (tv) nav.go(Route.SeriesInfo(key)) else nav.go(Route.Film(key)) }
            Hero(
                key, o.getString("title"), o.optString("backdrop").ifEmpty { null }, o.optString("logo").ifEmpty { null },
                o.optString("meta"), o.optString("plot").ifEmpty { null }, if (tv) "Watch now" else "Play",
                onPrimary = open, onInfo = open, tv = tv,
            )
        }
    }.getOrDefault(emptyList())

    fun save(heroes: List<Hero>) {
        val arr = org.json.JSONArray()
        heroes.take(6).forEach { h ->
            arr.put(org.json.JSONObject().apply {
                put("key", h.key); put("tv", h.tv); put("title", h.title); put("backdrop", h.backdrop ?: "")
                put("logo", h.logo ?: ""); put("meta", h.meta); put("plot", h.plot ?: "")
            })
        }
        prefs().edit().putString("heroes", arr.toString()).apply()
    }
}

private val homeScrims = listOf(
    Brush.horizontalGradient(0f to Color(0xEB0B0D12), 0.32f to Color(0xA60B0D12), 0.58f to Color(0x330B0D12), 1f to Color.Transparent),
    Brush.verticalGradient(0f to Color(0x4D0B0D12), 0.22f to Color.Transparent, 0.55f to Color(0x330B0D12), 0.78f to Color(0xE60B0D12), 1f to G.Bg),
)

@Composable
fun HomeScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val progress by repo.store.progress.collectAsState()
    val continueHidden by repo.store.continueHidden.collectAsState()
    val ratings by repo.store.ratings.collectAsState()
    var cwOptions by remember { mutableStateOf<WatchProgress?>(null) }
    var upOptions by remember { mutableStateOf<com.bscott.glasstv.data.Repository.UpNextItem?>(null) }
    val favourites by repo.store.favourites.collectAsState()
    val now = rememberNow()

    LaunchedEffect(Unit) { GlassApp.playback.stop() }

    val tmdb by repo.tmdb.collectAsState()
    val continueList = remember(progress, continueHidden) { repo.store.continueWatching() }
    val myList by repo.store.myList.collectAsState()
    // My List entries that are still in the (visible) library: (id, film?, series?).
    val myListItems = remember(myList, cat.movies, cat.series) {
        myList.mapNotNull { id ->
            when {
                id.startsWith("f:") -> cat.movieByKey[id.removePrefix("f:")]?.let { Triple(id, it, null) }
                id.startsWith("s:") -> cat.seriesByKey[id.removePrefix("s:")]?.let { Triple(id, null, it) }
                else -> null
            }
        }
    }
    val rows by repo.tmdbRows.collectAsState()
    val built: List<Hero> = remember(cat.series, cat.movies, continueList, tmdb, rows) { buildHeroes(nav, cat, continueList, tmdb, rows) }
    val cachedHeroes = remember { HeroCache.load(nav) }
    // Only real backdrops are worth remembering (not the plain-poster fallbacks of a half-loaded Home).
    LaunchedEffect(built) {
        if (built.size >= 3 && built.count { it.logo != null } >= 2) withContext(Dispatchers.IO) { HeroCache.save(built) }
    }
    val libraryLoaded by repo.libraryLoaded.collectAsState()
    val heroes: List<Hero> = if (built.isNotEmpty() || libraryLoaded) built else cachedHeroes
    // Logos, plots and full-size backdrops for the trending titles shown in the hero.
    LaunchedEffect(rows.updatedAt, cat.movies, cat.series) {
        rows.row("s-trending")?.items?.take(3)?.forEach { cat.seriesByKey[it.key]?.let { s -> repo.tmdbForSeries(s) } }
        rows.row("f-trending")?.items?.take(4)?.forEach { cat.movieByKey[it.key]?.let { m -> repo.tmdbForMovie(m) } }
    }
    val homeRows = remember(rows, ratings) {
        // Titles given a thumbs down don't show up in suggestions.
        val disliked = ratings.filterValues { it.first < 0 }.keys
        listOf("f-popular", "s-popular", "f-cinema", "f-top").mapNotNull { rows.row(it) }
            .map { r -> r.copy(items = r.items.filter { (if (it.tv) "s:" else "f:") + it.key !in disliked }) }
    }
    val top10 = remember(rows) {
        listOfNotNull(rows.row("f-trending")?.let { "Top 10 Films" to it.items.take(10) }, rows.row("s-trending")?.let { "Top 10 Series" to it.items.take(10) })
    }
    var heroIndex by rememberSaveable { mutableIntStateOf(0) }
    val hero = heroes.getOrNull(heroIndex.coerceIn(0, (heroes.size - 1).coerceAtLeast(0)))
    LaunchedEffect(heroIndex, heroes.size) {
        if (heroes.size > 1 && !PreviewMode.enabled) {
            delay(9_000)
            heroIndex = (heroIndex + 1) % heroes.size
        }
    }

    // Favourites first, then the last channel watched, then channels with something in the guide
    // right now (so cards have programme info/artwork), then the rest — up to 16.
    val liveRow: List<Channel> by produceState(emptyList<Channel>(), cat.channels, cat.epg, favourites) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val out = LinkedHashMap<String, Channel>()
            cat.channels.forEach { if (it.key in favourites) out[it.key] = it }
            repo.store.lastChannelKey?.let { k -> cat.channelByKey[k]?.let { out.putIfAbsent(it.key, it) } }
            val t = System.currentTimeMillis()
            for (ch in cat.channels) {
                if (out.size >= 16) break
                if (cat.epg[ch.key]?.any { it.start <= t && it.end > t } == true) out.putIfAbsent(ch.key, ch)
            }
            for (ch in cat.channels) { if (out.size >= 16) break; out.putIfAbsent(ch.key, ch) }
            out.values.toList()
        }
    }

    // Personal rows: the next episode of what you're watching, sport on now, recommendations.
    val upNext by produceState(emptyList<com.bscott.glasstv.data.Repository.UpNextItem>(), progress, cat.series, continueHidden) {
        value = runCatching { repo.upNext(cat, progress) }.getOrDefault(emptyList())
    }
    val sportRow: List<Channel> by produceState(emptyList<Channel>(), cat.channels, cat.epg, favourites, now / 60_000) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { repo.liveSport(cat, favourites, now) }
    }
    val becauseRows by produceState(emptyList<com.bscott.glasstv.data.TmdbRow>(), progress.size, cat.movies, cat.series, ratings) {
        value = runCatching { repo.becauseYouWatched(cat, progress) }.getOrDefault(emptyList())
    }

    val collections = rememberVisibleCollections(cat)

    val listState = rememberLazyListState()
    var heroFocused by remember { mutableStateOf(false) }
    LaunchedEffect(heroFocused) {
        if (heroFocused) {
            delay(120)
            listState.animateScrollToItem(0)
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) listState.scrollToItem(0)
        }
    }
    // derivedStateOf: Home recomposes when "scrolled" flips, not on every pixel of scrolling.
    val scrolled by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 } }
    val dim by animateFloatAsState(if (scrolled) 0.55f else 0f, label = "dim")

    val primaryFr = remember { FocusRequester() }
    LaunchedEffect(hero != null) { withFrameNanos { }; requestFocusSafely(primaryFr) }
    // Back from further down Home: straight back to the top (Watch now). From there, Back exits.
    BackToTop(enabled = !heroFocused) {
        listState.scrollToItem(0)
        withFrameNanos { }
        requestFocusSafely(primaryFr)
    }

    FrostedBackdrop(hero?.backdrop, scrims = homeScrims) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            item(key = "hero") {
                Box(Modifier.onFocusChanged { heroFocused = it.hasFocus }) {
                HeroBlock(
                    nav = nav,
                    hero = hero,
                    count = heroes.size,
                    index = heroIndex,
                    loading = cat.loading,
                    status = cat.status,
                    problem = cat.errors.firstOrNull(),
                    primaryFr = primaryFr,
                    onNext = { if (heroes.isNotEmpty()) heroIndex = (heroIndex + 1) % heroes.size },
                )
                }
            }
            if (myListItems.isNotEmpty()) shelf("mylist", "My List") {
                items(myListItems, key = { it.first }) { (id, film, show) ->
                    if (film != null) PosterTile(tmdbPoster(film.key, false, film.tmdbId, film.name, film.year, film.poster), film.name, film.year) { nav.go(Route.Film(film.key)) }
                    else if (show != null) PosterTile(tmdbPoster(show.key, true, show.tmdbId, show.name, show.year, show.cover), show.name, show.year) { nav.go(Route.SeriesInfo(show.key)) }
                }
            }
            if (continueList.isNotEmpty()) shelf("continue", "Continue Watching") {
                items(continueList, key = { it.key }) { w ->
                    // Apple-style: clean scene + title logo, and "S1, E2 · 35m" with progress inside the card.
                    val tv = w.kind == "episode"
                    val id = (if (tv) cat.seriesByKey[w.refKey]?.tmdbId else cat.movieByKey[w.refKey]?.tmdbId) ?: tmdb[w.refKey]?.id
                    val art = wideArt(rememberTitled(tv, id), (if (tv) null else tmdb[w.refKey]?.backdrop) ?: w.image)
                    val left = shortLeft(w.positionMs, w.durationMs)
                    WideCard(
                        image = art.image ?: w.image, logo = art.logo, titleOnArt = art.needsTitle || !art.resolved,
                        title = (if (tv) cat.seriesByKey[w.refKey]?.name else cat.movieByKey[w.refKey]?.name)
                            ?: com.bscott.glasstv.data.ChannelMatcher.displayTitle(w.title), subtitle = "",
                        progress = w.fraction, right = if (tv && w.season > 0) "S${w.season}, E${w.episode} · $left" else left,
                        caption = false, onLongClick = { cwOptions = w },
                    ) { openProgress(nav, cat, w) }
                }
            }
            if (upNext.isNotEmpty()) shelf("upnext", "Up Next") {
                items(upNext, key = { it.episode.key }) { u ->
                    val s = u.series
                    val ep = u.episode
                    val art = wideArt(rememberTitled(true, s.tmdbId ?: tmdb[s.key]?.id), ep.image ?: s.backdrop ?: s.cover)
                    WideCard(
                        image = art.image ?: ep.image ?: s.backdrop, logo = art.logo, titleOnArt = art.needsTitle || !art.resolved,
                        title = s.name, subtitle = "",
                        right = "S${ep.season}, E${ep.episode}", caption = false, onLongClick = { upOptions = u },
                    ) {
                        nav.go(
                            Route.Play(
                                PlayRequest(
                                    progressKey = ep.key, kind = "episode", title = s.name,
                                    subtitle = "S${ep.season} E${ep.episode} · ${ep.title}",
                                    image = ep.image ?: s.backdrop ?: s.cover, sources = listOf(ep.source), refKey = s.key,
                                    season = ep.season, episode = ep.episode,
                                )
                            )
                        )
                    }
                }
            }
            if (sportRow.isNotEmpty()) shelf("sport", "Live Sport Now") {
                items(sportRow, key = { it.key }) { ch -> LiveCard(cat, ch, now) { nav.go(Route.Live(ch.key, showList = false)) } }
            }
            if (liveRow.isNotEmpty()) shelf("live", "On Now") {
                items(liveRow, key = { it.key }) { ch -> LiveCard(cat, ch, now) { nav.go(Route.Live(ch.key, showList = false)) } }
            }
            top10.forEach { (title, list) ->
                shelf("top-$title", title) {
                    itemsIndexed(list, key = { _, it -> it.key }) { i, it ->
                        RankedPosterCard(i + 1, it) { nav.go(if (it.tv) Route.SeriesInfo(it.key) else Route.Film(it.key)) }
                    }
                }
            }
            if (collections.isNotEmpty()) shelf("collections", "Film Collections") {
                items(collections.take(20), key = { it.id }) { c ->
                    CollectionCard(c, modifier = Modifier.width(250.dp)) { nav.go(Route.Collection(c.id)) }
                }
            }
            (becauseRows.take(1) + homeRows.take(2) + becauseRows.drop(1) + homeRows.drop(2)).forEach { row ->
                shelf("tmdb-${row.id}", row.title) {
                    items(row.items, key = { it.key }) { it ->
                        val art = rememberCardArt(it)
                        WideCard(
                            image = art.image, logo = art.logo, titleOnArt = art.needsTitle, title = it.title,
                            subtitle = listOfNotNull(it.year, it.rating?.let { r -> "★ $r" }).joinToString("  ·  "),
                        ) { nav.go(if (it.tv) Route.SeriesInfo(it.key) else Route.Film(it.key)) }
                    }
                }
            }
            if (homeRows.isEmpty() && cat.movies.isNotEmpty()) shelf("films", "Films") {
                items(cat.movies.take(24), key = { it.key }) { m ->
                    PosterTile(tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), m.name, m.year) { nav.go(Route.Film(m.key)) }
                }
            }
            if (homeRows.isEmpty() && cat.series.isNotEmpty()) shelf("series", "Series") {
                items(cat.series.take(24), key = { it.key }) { s ->
                    WideCard(
                        image = tmdb[s.key]?.backdrop ?: s.backdrop ?: s.cover, title = s.name,
                        subtitle = listOfNotNull(s.year, s.genre?.split(',')?.firstOrNull()?.trim()).joinToString(" · "),
                    ) { nav.go(Route.SeriesInfo(s.key)) }
                }
            }
            item(key = "end") { Spacer(Modifier.height(G.SafeV)) }
        }
    }
    cwOptions?.let { w ->
        OptionsDialog(
            title = com.bscott.glasstv.data.ChannelMatcher.displayTitle(w.title),
            subtitle = if (w.kind == "episode" && w.season > 0) "Series ${w.season}, episode ${w.episode}" else null,
            options = listOf(
                MenuOption("Remove from Continue Watching", androidx.compose.material.icons.Icons.Outlined.VisibilityOff) {
                    repo.store.hideFromContinue(w.refKey)
                },
                MenuOption("Mark as watched", androidx.compose.material.icons.Icons.Filled.Check) {
                    repo.store.saveProgress(w.copy(positionMs = w.durationMs, updatedAt = System.currentTimeMillis()))
                },
            ),
            onDismiss = { cwOptions = null },
        )
    }
    upOptions?.let { u ->
        OptionsDialog(
            title = com.bscott.glasstv.data.ChannelMatcher.displayTitle(u.series.name),
            subtitle = "Up next: series ${u.episode.season}, episode ${u.episode.episode}",
            options = listOf(
                MenuOption("Remove from Up Next", androidx.compose.material.icons.Icons.Outlined.VisibilityOff) {
                    repo.store.hideFromContinue(u.series.key)
                },
                MenuOption("Mark this episode as watched", androidx.compose.material.icons.Icons.Filled.Check) {
                    val ep = u.episode
                    repo.store.saveProgress(
                        WatchProgress(
                            key = ep.key, kind = "episode", title = u.series.name, subtitle = "S${ep.season} E${ep.episode} · ${ep.title}",
                            image = ep.image, positionMs = 1, durationMs = 1, updatedAt = System.currentTimeMillis(),
                            refKey = u.series.key, season = ep.season, episode = ep.episode,
                        )
                    )
                },
            ),
            onDismiss = { upOptions = null },
        )
    }
}

private fun buildHeroes(nav: Navigator, cat: Catalogue, continueList: List<WatchProgress>, tmdb: Map<String, TmdbInfo>, rows: com.bscott.glasstv.data.TmdbRows): List<Hero> {
    // Trending titles you have come first; otherwise the library order.
    val trendingSeries = rows.row("s-trending")?.items?.mapNotNull { cat.seriesByKey[it.key] }.orEmpty()
    val trendingFilms = rows.row("f-trending")?.items?.mapNotNull { cat.movieByKey[it.key] }.orEmpty()
    val seriesPool = (trendingSeries.asSequence() + cat.series.asSequence())
    val filmPool = (trendingFilms.asSequence() + cat.movies.asSequence())
    fun wide(key: String, provider: String?) = tmdb[key]?.backdrop ?: rows.art[key]?.backdrop ?: provider
    val out = ArrayList<Hero>()
    val used = HashSet<String>()
    fun seriesHero(s: SeriesItem, primary: String): Hero {
        val t = tmdb[s.key]
        return Hero(
            s.key, s.name, wide(s.key, s.backdrop) ?: s.cover, t?.logo,
            listOfNotNull(s.year ?: t?.year, (s.genre?.split(',')?.firstOrNull()?.trim() ?: t?.genres?.firstOrNull()), t?.seasons?.let { "$it season${if (it == 1) "" else "s"}" }, (s.rating ?: t?.rating)?.let { "★ $it" }).joinToString("  ·  "),
            com.bscott.glasstv.data.Languages.englishFirst(s.plot, t?.overview), primary,
            onPrimary = { nav.go(Route.SeriesInfo(s.key)) }, onInfo = { nav.go(Route.SeriesInfo(s.key)) }, tv = true,
        )
    }
    continueList.firstOrNull { it.kind == "episode" }?.let { w ->
        cat.seriesByKey[w.refKey]?.let { s ->
            used.add(s.key)
            out.add(seriesHero(s, "Resume S${w.season} E${w.episode}"))
        }
    }
    seriesPool.filter { wide(it.key, it.backdrop) != null && it.key !in used && used.add(it.key) }.take(3).forEach { s ->
        out.add(seriesHero(s, "Watch now"))
    }
    filmPool.filter { wide(it.key, it.backdrop) != null && used.add(it.key) }.take((6 - out.size).coerceAtLeast(0)).forEach { m ->
        val t = tmdb[m.key]
        out.add(
            Hero(
                m.key, m.name, wide(m.key, m.backdrop), t?.logo,
                listOfNotNull("Film", m.year ?: t?.year, t?.genres?.firstOrNull(), t?.runtimeMins?.let { formatDuration(it * 60) }, (m.rating ?: t?.rating)?.let { "★ $it" }).joinToString("  ·  "),
                com.bscott.glasstv.data.Languages.englishFirst(m.plot, t?.overview), "Play",
                onPrimary = { nav.go(Route.Film(m.key)) }, onInfo = { nav.go(Route.Film(m.key)) },
            )
        )
    }
    return out
}

@Composable
private fun HeroBlock(
    nav: Navigator,
    hero: Hero?,
    count: Int,
    index: Int,
    loading: Boolean,
    status: String,
    problem: String?,
    primaryFr: FocusRequester,
    onNext: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().height(386.dp).padding(horizontal = G.SafeH)) {
        Spacer(Modifier.height(G.SafeV - 12.dp))
        TabBar(Tab.Home, nav)
        Spacer(Modifier.weight(1f))
        if (hero == null) {
            T(if (loading) "Loading your library…" else status.ifBlank { "Welcome to Halo" }, size = 40.sp, weight = FontWeight.Bold)
            // What it's doing (or what went wrong), so a long wait is never a blank mystery.
            val detail = problem ?: status.takeIf { loading && it.isNotBlank() }
            detail?.let {
                Spacer(Modifier.height(8.dp))
                T(it, size = 15.sp, color = if (problem != null) Color(0xFFFFB4A8) else G.TextDim, maxLines = 3, modifier = Modifier.widthIn(max = 900.dp))
            }
            return@Column
        }
        TitleOrLogo(hero.title, hero.logo)
        if (hero.meta.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            T(hero.meta, size = 14.sp, color = G.TextDim, weight = FontWeight.Medium, shadow = ArtShadow)
        }
        hero.plot?.let {
            Spacer(Modifier.height(6.dp))
            T(it, size = 14.sp, color = G.Text, maxLines = 2, modifier = Modifier.widthIn(max = 520.dp), shadow = ArtShadow)
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(hero.primary, Icons.Filled.PlayArrow, hero.onPrimary, focusRequester = primaryFr)
            PillButton(
                "More info", Icons.Outlined.Info, hero.onInfo,
                modifier = Modifier.onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && count > 1) { onNext(); true } else false
                },
            )
            if (count > 1) {
                Spacer(Modifier.width(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(count) { i ->
                        Box(
                            Modifier.size(if (i == index) 8.dp else 6.dp).clip(CircleShape)
                                .background(if (i == index) Color.White else Color(0x66FFFFFF))
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

/** The film's own title logo from TMDB when there is one, otherwise big bold text. */
@Composable
fun TitleOrLogo(title: String, logo: String?, logoHeight: Dp = 96.dp, textSize: androidx.compose.ui.unit.TextUnit = 46.sp) {
    if (logo != null) {
        AsyncImage(
            model = logo,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            modifier = Modifier.height(logoHeight).widthIn(max = 420.dp).fillMaxWidth(),
        )
    } else {
        T(title, size = textSize, weight = FontWeight.Bold, maxLines = 2, modifier = Modifier.widthIn(max = 600.dp), shadow = ArtShadow)
    }

}

/** A titled horizontal shelf of cards, padded so lifted cards are never clipped. */
internal fun LazyListScope.shelf(key: String, title: String, content: LazyListScope.() -> Unit) {
    item(key = key) {
        Column {
            T(title, size = 16.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = G.SafeH, top = 6.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 14.dp, bottom = 10.dp),
                content = content,
            )
        }
    }
}

@Composable
fun RailTitle(text: String) {
    T(text, size = 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
}

/** 16:9 artwork card with progress on the image and the title underneath (tvOS style). */
@Composable
fun WideCard(
    image: String?,
    title: String,
    subtitle: String,
    progress: Float? = null,
    right: String? = null,
    width: Dp = 208.dp,
    focusRequester: FocusRequester? = null,
    onFocus: () -> Unit = {},
    logo: String? = null,
    /** Write the title on the artwork (no logo, no titled art). */
    titleOnArt: Boolean = false,
    /** Caption under the card (off for Apple-style cards that carry everything inside). */
    caption: Boolean = true,
    /** Hold OK / Menu: card options. */
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Column(Modifier.width(width)) {
        FocusCard(onClick = onClick, onFocus = onFocus, focusRequester = focusRequester, onLongClick = onLongClick, onMenu = onLongClick, style = FocusStyle.Lift, corner = 12.dp, tint = G.Chip, modifier = Modifier.fillMaxWidth().height(width * 9f / 16f)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                T(title, size = 13.sp, color = G.TextFaint, maxLines = 2, modifier = Modifier.padding(10.dp))
            }
            AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (logo != null || (titleOnArt && image != null)) {
                // Title logo top-left on a soft shade, like Apple TV's cards.
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0x8C000000), Color.Transparent), start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(700f, 420f))))
                if (logo != null) {
                    AsyncImage(
                        model = logo, contentDescription = title, contentScale = ContentScale.Fit, alignment = Alignment.TopStart,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp).fillMaxWidth(0.5f).fillMaxHeight(0.34f),
                    )
                } else {
                    T(title.uppercase(), size = 13.sp, weight = FontWeight.Bold, maxLines = 2, shadow = ArtShadow, modifier = Modifier.align(Alignment.TopStart).padding(12.dp).fillMaxWidth(0.6f))
                }
            }
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(44.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))))
                Row(Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    ProgressLine(progress, Modifier.width(34.dp), height = 3.dp, color = Color.White)
                    if (right != null) { Spacer(Modifier.width(7.dp)); T(right, size = 11.sp, weight = FontWeight.Medium, shadow = ArtShadow) }
                }
            }
        }
        if (caption) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(title, size = 12.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (right != null && progress == null) T(right, size = 11.sp, color = G.TextFaint)
            }
            if (subtitle.isNotBlank()) T(subtitle, size = 11.sp, color = G.TextDim)
        }
    }
}

/** Apple-style "Top 10" card: text-free poster, big rank number, logo and genre at the bottom. */
@Composable
fun RankedPosterCard(rank: Int, item: com.bscott.glasstv.data.TmdbRowItem, focusRequester: FocusRequester? = null, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val art = posterArt(rememberTitled(item.tv, item.tmdbId), item.poster)
    FocusCard(onClick = onClick, onFocus = onFocus, focusRequester = focusRequester, style = FocusStyle.Lift, corner = 12.dp, tint = G.Chip, modifier = Modifier.width(140.dp).height(210.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            T(item.title, size = 13.sp, color = G.TextFaint, maxLines = 3, modifier = Modifier.padding(10.dp))
        }
        AsyncImage(model = art.image, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(100.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
        T(rank.toString(), size = 40.sp, weight = FontWeight.Bold, shadow = ArtShadow, modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 2.dp))
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (art.logo != null) {
                AsyncImage(model = art.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth(0.9f).height(40.dp))
            } else if (art.resolved && art.image == item.poster) {
                Unit // provider/titled poster already carries its title
            }
            item.genre?.let { Spacer(Modifier.height(4.dp)); T(it, size = 11.sp, weight = FontWeight.Medium, color = Color(0xCCFFFFFF), shadow = ArtShadow) }
        }
    }
}

/** Kept for Search: artwork card with caption on the image. */
@Composable
fun ArtCard(
    image: String?,
    title: String,
    meta: String,
    progress: Float?,
    right: String? = null,
    width: Dp = 188.dp,
    height: Dp = 66.dp,
    onClick: () -> Unit,
) {
    FocusCard(onClick = onClick, style = FocusStyle.Lift, tint = G.Chip, modifier = Modifier.width(width).height(height)) {
        AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0x4D0B0D12), 1f to Color(0xE60B0D12))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp)) {
            T(title, size = 12.sp, weight = FontWeight.SemiBold, maxLines = 2)
            if (meta.isNotBlank()) T(meta, size = 10.sp, color = G.TextDim)
            if (progress != null) ProgressLine(progress, Modifier.fillMaxWidth().padding(top = 3.dp))
        }
    }
}

@Composable
internal fun PosterTile(image: String?, title: String, year: String?, onClick: () -> Unit) {
    Column(Modifier.width(116.dp)) {
        FocusCard(onClick = onClick, style = FocusStyle.Lift, corner = 10.dp, tint = G.Chip, modifier = Modifier.fillMaxWidth().height(174.dp)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                T(title, size = 12.sp, color = G.TextFaint, maxLines = 4, modifier = Modifier.padding(8.dp))
            }
            AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(10.dp))
        T(title, size = 12.sp, weight = FontWeight.SemiBold)
        year?.let { T(it, size = 11.sp, color = G.TextFaint) }
    }
}

private val liveTints = listOf(
    Color(0xFF1C2B45) to Color(0xFF0E1524),
    Color(0xFF243A36) to Color(0xFF0F1A19),
    Color(0xFF3A2A3E) to Color(0xFF171019),
    Color(0xFF3B2F22) to Color(0xFF19130D),
    Color(0xFF22303F) to Color(0xFF0E141B),
)

/** Live channel card: logo on a deep tinted card, LIVE badge, programme progress. */
@Composable
private fun LiveCard(cat: Catalogue, ch: Channel, now: Long, onClick: () -> Unit) {
    LaunchedEffect(ch.key) { GlassApp.repo.requestShortEpg(ch) }
    val (cur, _) = cat.nowNext(ch, now)
    val (a, b) = liveTints[ch.number.mod(liveTints.size)]
    // What's on, filling the card (TMDB artwork for the programme); channel logo in the corner.
    val repo = GlassApp.repo
    val title = cur?.title
    val art by produceState(title?.let { repo.knownProgrammeArt(it) }, title) {
        if (value == null && title != null && !repo.programmeArtMissing(title)) value = repo.programmeArt(title)
    }
    val backdrop = art?.backdrop
    Column(Modifier.width(208.dp)) {
        FocusCard(onClick = onClick, style = FocusStyle.Lift, corner = 12.dp, tint = b, modifier = Modifier.fillMaxWidth().height(117.dp)) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(a, b))))
            if (backdrop != null) {
                AsyncImage(model = backdrop, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x59000000), 0.35f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color(0xB3000000))))
                if (ch.logo != null) {
                    AsyncImage(
                        model = ch.logo, contentDescription = ch.name, contentScale = ContentScale.Fit, alignment = Alignment.TopEnd,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(width = 64.dp, height = 22.dp),
                    )
                }
            } else {
                Box(Modifier.align(Alignment.Center)) {
                    if (ch.logo != null) {
                        AsyncImage(model = ch.logo, contentDescription = ch.name, contentScale = ContentScale.Fit, modifier = Modifier.size(width = 120.dp, height = 56.dp))
                    } else {
                        T(ch.name, size = 18.sp, weight = FontWeight.Bold)
                    }
                }
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xCC000000)).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(G.Live))
                Spacer(Modifier.width(4.dp))
                T("LIVE", size = 9.sp, weight = FontWeight.Bold)
            }
            if (cur != null) {
                ProgressLine(
                    (now - cur.start).toFloat() / (cur.end - cur.start),
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp), height = 4.dp, color = Color.White,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        T(cur?.title ?: ch.name, size = 12.sp, weight = FontWeight.SemiBold)
        T("${ch.number}  ${ch.name}" + (cur?.let { "  ·  until ${hhmm(it.end)}" } ?: ""), size = 11.sp, color = G.TextDim)
    }
}

internal fun openProgress(nav: Navigator, cat: Catalogue, w: WatchProgress) {
    if (w.kind == "movie") {
        val movie = cat.movieByKey[w.refKey]
        if (movie != null) {
            nav.go(
                Route.Play(
                    PlayRequest(
                        progressKey = w.key, kind = "movie", title = w.title, subtitle = w.subtitle,
                        image = w.image, sources = movie.sources, refKey = w.refKey, startMs = w.positionMs,
                    )
                )
            )
        } else nav.go(Route.Film(w.refKey))
    } else {
        nav.go(Route.SeriesInfo(w.refKey))
    }
}

/** "35m" / "1h 12m" left. */
internal fun shortLeft(positionMs: Long, durationMs: Long): String {
    val m = ((durationMs - positionMs) / 60_000).coerceAtLeast(1)
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}
