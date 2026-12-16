package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.data.SeriesItem
import com.bscott.glasstv.data.WatchProgress

private data class Tile(val label: String, val icon: ImageVector, val route: Route)

private val tiles = listOf(
    Tile("Live TV", Icons.Outlined.LiveTv, Route.Live()),
    Tile("Guide", Icons.Outlined.CalendarViewWeek, Route.Guide),
    Tile("Films", Icons.Outlined.Movie, Route.Films),
    Tile("Series", Icons.Outlined.VideoLibrary, Route.SeriesList),
    Tile("Search", Icons.Outlined.Search, Route.Search),
    Tile("Settings", Icons.Outlined.Settings, Route.Settings),
)

@Composable
fun HomeScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val cat by repo.catalogue.collectAsState()
    val progress by repo.store.progress.collectAsState()
    val favourites by repo.store.favourites.collectAsState()
    val now = rememberNow()

    LaunchedEffect(Unit) { GlassApp.playback.stop() }

    val continueList = remember(progress) { repo.store.continueWatching() }
    val featured: SeriesItem? = remember(cat.series, continueList) {
        val fromProgress = continueList.firstOrNull { it.kind == "episode" }?.let { cat.seriesByKey[it.refKey] }
        fromProgress ?: cat.series.firstOrNull { it.backdrop != null } ?: cat.series.firstOrNull()
    }
    val favChannels: List<Channel> = remember(cat.channels, favourites) {
        val favs = cat.channels.filter { it.key in favourites }
        favs.ifEmpty { cat.channels.take(12) }
    }

    var focusedTile by rememberSaveable { mutableIntStateOf(0) }
    val tileRequesters = remember { List(tiles.size) { FocusRequester() } }
    LaunchedEffect(Unit) { requestFocusSafely(tileRequesters[focusedTile.coerceIn(0, tiles.lastIndex)]) }

    val resumeLabel = continueList.firstOrNull { it.kind == "episode" && it.refKey == featured?.key }
        ?.let { "Resume S${it.season}E${it.episode}" }

    // Hero artwork in the top half, fading into solid dark so the rails sit on calm ground.
    FrostedBackdrop(featured?.backdrop ?: featured?.cover, scrims = homeScrims) {

        Column(Modifier.fillMaxSize().padding(horizontal = G.SafeH, vertical = G.SafeV)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                T("GlassTV", size = 17.sp, weight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (cat.loading || cat.epgLoading) {
                    T(cat.status, size = 11.sp, color = G.TextFaint, modifier = Modifier.padding(end = 16.dp))
                }
                ProfileSwitcher { nav.go(Route.Profiles) }
                Spacer(Modifier.width(16.dp))
                Clock()
            }
            Spacer(Modifier.height(6.dp))

            FeaturedPanel(featured, cat, resumeLabel, onOpen = { featured?.let { nav.go(Route.SeriesInfo(it.key)) } })

            Spacer(Modifier.weight(1f).heightIn(min = 12.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                tiles.forEachIndexed { i, tile ->
                    FocusCard(
                        onClick = { nav.go(tile.route) },
                        onFocus = { focusedTile = i },
                        focusRequester = tileRequesters[i],
                        corner = 14.dp,
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(tile.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.height(3.dp))
                            T(tile.label, size = 12.sp, weight = FontWeight.Medium)
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            if (continueList.isNotEmpty()) {
                RailTitle("Continue Watching")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 5.dp)) {
                    items(continueList, key = { it.key }) { w -> ContinueCard(w) { openProgress(nav, cat, w) } }
                }
            } else if (cat.series.isNotEmpty()) {
                RailTitle("Series to start")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 5.dp)) {
                    items(cat.series.take(20), key = { it.key }) { s ->
                        ArtCard(s.backdrop ?: s.cover, s.name, listOfNotNull(s.year, s.genre).joinToString(" · "), null) {
                            nav.go(Route.SeriesInfo(s.key))
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            if (favChannels.isNotEmpty()) {
                RailTitle(if (favourites.isEmpty()) "Channels – on now" else "Favourite channels – on now")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 5.dp)) {
                    items(favChannels, key = { it.key }) { ch ->
                        val (cur, _) = cat.nowNext(ch, now)
                        FocusCard(
                            onClick = { nav.go(Route.Live(ch.key, showList = false)) },
                            modifier = Modifier.width(188.dp).height(46.dp),
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                LogoChip(ch.logo, ch.name, 32.dp)
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    T(ch.name, size = 12.sp, weight = FontWeight.SemiBold)
                                    T(cur?.title ?: "No guide data", size = 11.sp, color = G.TextDim)
                                    if (cur != null) {
                                        Spacer(Modifier.height(3.dp))
                                        ProgressLine(((now - cur.start).toFloat() / (cur.end - cur.start)), Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (!cat.loading && cat.channels.isEmpty()) {
                T(cat.status.ifBlank { "No channels yet — add a provider in Settings." }, size = 13.sp, color = G.TextDim)
                cat.errors.take(2).forEach { T(it, size = 11.sp, color = G.TextFaint, maxLines = 2) }
            }
        }
    }
}

private val homeScrims = listOf(
    Brush.horizontalGradient(0f to Color(0xD90B0D12), 0.45f to Color(0x4D0B0D12), 1f to Color.Transparent),
    Brush.verticalGradient(0f to Color(0x260B0D12), 0.30f to Color(0x330B0D12), 0.50f to Color(0xE60B0D12), 0.60f to G.Bg, 1f to G.Bg),
)

@Composable
private fun FeaturedPanel(item: SeriesItem?, cat: Catalogue, resumeLabel: String?, onOpen: () -> Unit) {
    if (item == null) {
        Box(Modifier.glass(corner = 16.dp).padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 300.dp)) {
            T(if (cat.loading) "Loading your library…" else "Welcome", size = 24.sp, weight = FontWeight.SemiBold)
        }
        return
    }
    Column(Modifier.width(420.dp).glass(corner = 16.dp).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 11.dp)) {
        T("FEATURED SERIES", size = 10.sp, color = G.TextDim, weight = FontWeight.SemiBold)
        T(item.name, size = 26.sp, weight = FontWeight.Bold)
        val meta = listOfNotNull(item.year, item.genre?.split(',')?.firstOrNull()?.trim(), item.rating?.let { "★ $it" }).joinToString("  ·  ")
        if (meta.isNotBlank()) T(meta, size = 12.sp, color = G.TextDim)
        item.plot?.let {
            Spacer(Modifier.height(3.dp))
            T(it, size = 12.sp, color = G.Text, maxLines = 2)
        }
        Spacer(Modifier.height(7.dp))
        FocusCard(onClick = onOpen, corner = 16.dp, focusedScale = 1.06f, tint = Color(0x33FFFFFF), modifier = Modifier.height(28.dp)) {
            Row(Modifier.fillMaxHeight().padding(start = 10.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                T(resumeLabel ?: "Watch now", size = 12.sp, weight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun RailTitle(text: String) {
    T(text, size = 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp, bottom = 1.dp))
}

@Composable
private fun ContinueCard(w: WatchProgress, onClick: () -> Unit) {
    ArtCard(
        image = w.image,
        title = w.title,
        meta = w.subtitle,
        right = formatMsLeft(w.positionMs, w.durationMs),
        progress = w.fraction,
        onClick = onClick,
    )
}

/** Artwork card with title, metadata and optional progress on a dark caption strip. */
@Composable
fun ArtCard(
    image: String?,
    title: String,
    meta: String,
    progress: Float?,
    right: String? = null,
    width: androidx.compose.ui.unit.Dp = 188.dp,
    height: androidx.compose.ui.unit.Dp = 66.dp,
    onClick: () -> Unit,
) {
    FocusCard(onClick = onClick, modifier = Modifier.width(width).height(height)) {
        AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color(0x660B0D12), 1f to Color(0xE60B0D12))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)) {
            T(title, size = 12.sp, weight = FontWeight.SemiBold)
            if (meta.isNotBlank()) T(meta, size = 10.sp, color = G.TextDim)
            if (progress != null || right != null) {
                Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (progress != null) ProgressLine(progress, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    if (right != null) {
                        Spacer(Modifier.width(7.dp))
                        T(right, size = 10.sp, color = G.TextDim)
                    }
                }
            }
        }
    }
}

private fun openProgress(nav: Navigator, cat: Catalogue, w: WatchProgress) {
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
