package com.bscott.glasstv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.R
import com.bscott.glasstv.data.ChannelMatcher
import com.bscott.glasstv.data.Episode
import com.bscott.glasstv.data.SeriesDetail
import com.bscott.glasstv.data.VodItem
import com.bscott.glasstv.data.WatchProgress

/*
 * Kids profiles: a bright, chunky, YouTube Kids-style space. Big colourful category bubbles,
 * large rounded picture tiles that bounce when chosen, a rounded friendly font, and nothing
 * grown-up within reach (no Settings, Search or tab bar). Leaving needs the profile's PIN.
 */

private val KidsFont = FontFamily(
    Font(R.font.fredoka_500, FontWeight.Medium),
    Font(R.font.fredoka_600, FontWeight.SemiBold),
    Font(R.font.fredoka_700, FontWeight.Bold),
)
private val Navy = Color(0xFF1B2A4A)
private val Bouncy = spring<Float>(dampingRatio = 0.48f, stiffness = 380f)

private enum class KidsTab(val label: String, val icon: ImageVector, val colour: Color) {
    SHOWS("Shows", Icons.Filled.Tv, Color(0xFFFF5F98)),
    FILMS("Films", Icons.Filled.Movie, Color(0xFFFF9F1C)),
    LIVE("Live TV", Icons.Filled.LiveTv, Color(0xFF18B9A8)),
    AGAIN("Watch again", Icons.Filled.Replay, Color(0xFF8B78FF)),
}

private val TileColours = listOf(Color(0xFFFF5F98), Color(0xFFFF9F1C), Color(0xFF18B9A8), Color(0xFF8B78FF), Color(0xFF3D9BFF), Color(0xFF7BC74D))

@Composable
private fun KidsText(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Bold,
    color: Color = Navy,
    maxLines: Int = 1,
    align: TextAlign? = null,
) {
    Text(
        text, modifier = modifier, fontFamily = KidsFont, fontSize = size, fontWeight = weight, color = color,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = align, lineHeight = size * 1.15f,
    )
}

/** Sky, sun, clouds and soft bubbles. */
@Composable
fun KidsBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF63C6FF), Color(0xFFA9E3FF), Color(0xFFFFF2C7)))
        )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun cloud(cx: Float, cy: Float, r: Float, a: Float) {
                val c = Color.White.copy(alpha = a)
                drawCircle(c, r, Offset(cx, cy))
                drawCircle(c, r * 0.74f, Offset(cx - r * 0.95f, cy + r * 0.28f))
                drawCircle(c, r * 0.68f, Offset(cx + r * 0.98f, cy + r * 0.32f))
                drawCircle(c, r * 0.6f, Offset(cx + r * 0.2f, cy + r * 0.45f))
            }
            drawCircle(Color(0x55FFE066), h * 0.13f, Offset(w * 0.95f, h * 0.02f))
            drawCircle(Color(0x88FFE066), h * 0.085f, Offset(w * 0.95f, h * 0.02f))
            cloud(w * 0.70f, h * 0.10f, h * 0.045f, 0.55f)
            cloud(w * 0.33f, h * 0.06f, h * 0.03f, 0.40f)
            cloud(w * 0.08f, h * 0.93f, h * 0.07f, 0.45f)
            cloud(w * 0.90f, h * 0.88f, h * 0.06f, 0.40f)
            drawCircle(Color(0x22FF5F98), h * 0.20f, Offset(w * 1.02f, h * 0.62f))
            drawCircle(Color(0x228B78FF), h * 0.15f, Offset(-h * 0.03f, h * 0.45f))
        }
        content()
    }
}

/** A big round category button that bounces and gets a white ring when focused. */
@Composable
private fun Bubble(tab: KidsTab, selected: Boolean, focusRequester: FocusRequester, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.14f else if (selected) 1.04f else 1f, Bouncy, label = "bubble")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(120.dp)) {
        FocusCard(
            onClick = onSelect, corner = 46.dp, style = FocusStyle.Lift, focusedScale = 1f, tint = Color.Transparent,
            focusRequester = focusRequester,
            onFocusChange = { focused = it; if (it) onSelect() },
            modifier = Modifier.size(92.dp).graphicsLayer { scaleX = scale; scaleY = scale },
        ) { f ->
            Box(
                Modifier.fillMaxSize().clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(tab.colour.copy(alpha = 0.85f), tab.colour)))
                    .border(if (f) 6.dp else if (selected) 3.dp else 0.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(tab.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp)) }
        }
        Spacer(Modifier.height(10.dp))
        KidsText(tab.label, 18.sp, color = if (selected || focused) Navy else Navy.copy(alpha = 0.7f))
    }
}

/** A large rounded picture tile with a bouncy focus and a thick white border. */
@Composable
private fun KidsTile(
    image: String?,
    logo: String?,
    title: String,
    colour: Color,
    subtitle: String? = null,
    progress: Float? = null,
    contain: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, Bouncy, label = "tile")
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        FocusCard(
            onClick = onClick, corner = 24.dp, style = FocusStyle.Lift, focusedScale = 1f, tint = colour,
            onFocusChange = { focused = it },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        ) { f ->
            Box(Modifier.fillMaxSize().clip(shape).background(if (contain) Color.White else colour)) {
                if (image != null) {
                    AsyncImage(
                        model = image, contentDescription = title,
                        contentScale = if (contain) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().padding(if (contain) 26.dp else 0.dp),
                    )
                } else {
                    KidsText(title, 22.sp, color = Color.White, maxLines = 3, align = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(18.dp))
                }
                if (logo != null && image != null && !contain) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)), startY = 120f)))
                    AsyncImage(
                        model = logo, contentDescription = title, contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 26.dp, vertical = 14.dp).fillMaxWidth(0.8f).height(52.dp),
                    )
                }
                if (progress != null && progress > 0.02f) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(8.dp)
                            .clip(CircleShape).background(Color(0x66FFFFFF))
                    ) { Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Color(0xFFFFD43B))) }
                }
                Box(Modifier.fillMaxSize().border(if (f) 6.dp else 0.dp, Color.White, shape))
            }
        }
        Spacer(Modifier.height(10.dp))
        KidsText(title, 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp))
        if (subtitle != null) KidsText(subtitle, 14.sp, weight = FontWeight.Medium, color = Navy.copy(alpha = 0.65f), modifier = Modifier.padding(horizontal = 6.dp))
    }
}

/** Chunky rounded pill (Grown-ups, seasons). */
@Composable
private fun KidsPill(label: String, icon: ImageVector?, colour: Color, selected: Boolean = false, focusRequester: FocusRequester? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, Bouncy, label = "pill")
    FocusCard(
        onClick = onClick, corner = 24.dp, style = FocusStyle.Lift, focusedScale = 1f,
        tint = if (selected) colour else Color(0xB3FFFFFF), focusedTint = if (selected) colour else Color.White,
        onFocusChange = { focused = it }, focusRequester = focusRequester,
        modifier = Modifier.height(48.dp).graphicsLayer { scaleX = scale; scaleY = scale },
    ) { f ->
        Row(
            Modifier.fillMaxHeight().border(if (f) 4.dp else 0.dp, Color.White, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (selected) Color.White else Navy, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            KidsText(label, 18.sp, color = if (selected) Color.White else Navy)
        }
    }
}

@Composable
private fun ReadyingMessage(text: String) {
    val t = rememberInfiniteTransition(label = "dots")
    val bounce by t.animateFloat(0f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "b")
    Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(KidsTab.SHOWS, KidsTab.FILMS, KidsTab.LIVE).forEachIndexed { i, tab ->
                Box(
                    Modifier.size(22.dp).graphicsLayer { translationY = -18f * (if (i % 2 == 0) bounce else 1f - bounce) }
                        .clip(CircleShape).background(tab.colour)
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        KidsText(text, 24.sp, align = TextAlign.Center)
    }
}

private fun kidsFilmRequest(m: VodItem, p: WatchProgress?, backdrop: String?) = PlayRequest(
    progressKey = "m:${m.key}", kind = "movie", title = m.name, subtitle = m.year ?: "",
    image = backdrop ?: m.backdrop ?: m.poster, sources = m.sources, refKey = m.key,
    startMs = if (p == null || p.watched) 0 else p.positionMs,
)

@Composable
fun KidsHomeScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val store = repo.store
    val profile by store.active.collectAsState()
    val cat by repo.visible.collectAsState()
    val kidsSet by repo.kids.collectAsState()
    val progress by store.progress.collectAsState()
    val tmdb by repo.tmdb.collectAsState()
    val now = rememberNow()

    // Watch again: kid-safe things already started, newest first.
    val again = remember(progress, cat.movies, cat.series) {
        progress.values.asSequence()
            .filter { (it.kind == "movie" && it.refKey in cat.movieByKey) || (it.kind == "episode" && it.refKey in cat.seriesByKey) }
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.refKey }.take(30).toList()
    }
    val tabs = remember(again.isEmpty()) { KidsTab.values().filter { it != KidsTab.AGAIN || again.isNotEmpty() } }
    var tab by rememberSaveable { mutableStateOf(KidsTab.SHOWS) }
    if (tab !in tabs) tab = KidsTab.SHOWS
    val bubbleFr = remember { KidsTab.values().associateWith { FocusRequester() } }
    var askPin by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    var gridFocused by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(bubbleFr.getValue(tab)) }
    BackToTop(enabled = gridFocused) {
        grid.scrollToItem(0)
        withFrameNanos { }
        requestFocusSafely(bubbleFr.getValue(tab))
    }

    fun leave() {
        if (profile.locked) { pinError = null; askPin = true } else nav.toProfiles()
    }

    KidsBackground {
        Column(Modifier.fillMaxSize().padding(start = G.SafeH, end = G.SafeH, top = G.SafeV - 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(54.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)) { Avatar(profile, 54.dp) }
                Spacer(Modifier.width(14.dp))
                KidsText("Hi ${profile.name}!", 30.sp)
                Spacer(Modifier.weight(1f))
                KidsPill("Grown-ups", Icons.Filled.Lock, Navy) { leave() }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                tabs.forEach { t -> Bubble(t, t == tab, bubbleFr.getValue(t)) { tab = t } }
            }
            Spacer(Modifier.height(18.dp))

            val readying = kidsSet == null && (tab == KidsTab.SHOWS || tab == KidsTab.FILMS)
            val empty = when (tab) {
                KidsTab.SHOWS -> cat.series.isEmpty()
                KidsTab.FILMS -> cat.movies.isEmpty()
                KidsTab.LIVE -> cat.channels.isEmpty()
                KidsTab.AGAIN -> again.isEmpty()
            }
            when {
                readying -> ReadyingMessage("Getting your shows ready…")
                empty -> ReadyingMessage(
                    when (tab) {
                        KidsTab.LIVE -> "No children's channels found"
                        else -> if (cat.loading) "Getting your shows ready…" else "Nothing here yet"
                    }
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = grid,
                    contentPadding = PaddingValues(top = 10.dp, bottom = 50.dp, start = 6.dp, end = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalArrangement = Arrangement.spacedBy(26.dp),
                    modifier = Modifier.fillMaxSize().onFocusChanged { gridFocused = it.hasFocus }.pageKeys(rows = 2),
                ) {
                    kidsTabItems(tab, nav, cat, again, progress, tmdb, now)
                }
            }
        }
    }

    if (askPin) {
        PinPad(
            title = "Grown-ups only",
            subtitle = "Enter ${profile.name}'s PIN to leave",
            error = pinError,
            onPin = { pin ->
                if (store.checkPin(profile, pin)) { askPin = false; nav.toProfiles() } else pinError = "That's not right – try again"
            },
            onCancel = { askPin = false },
        )
    }
}

private fun LazyGridScope.kidsTabItems(
    tab: KidsTab,
    nav: Navigator,
    cat: com.bscott.glasstv.data.Catalogue,
    again: List<WatchProgress>,
    progress: Map<String, WatchProgress>,
    tmdb: Map<String, com.bscott.glasstv.data.TmdbInfo>,
    now: Long,
) {
    when (tab) {
        KidsTab.SHOWS -> items(cat.series, key = { "s" + it.key }) { s ->
            val art = wideArt(rememberTitled(true, s.tmdbId ?: tmdb[s.key]?.id), s.backdrop ?: s.cover)
            KidsTile(art.image ?: s.cover, art.logo, ChannelMatcher.cleanVodTitle(s.name), TileColours[(s.key.hashCode() and 0x7fffffff) % TileColours.size]) {
                nav.go(Route.KidsSeries(s.key))
            }
        }
        KidsTab.FILMS -> items(cat.movies, key = { "m" + it.key }) { m ->
            val art = wideArt(rememberTitled(false, m.tmdbId ?: tmdb[m.key]?.id), m.backdrop ?: m.poster)
            val p = progress["m:${m.key}"]
            KidsTile(
                art.image ?: m.poster, art.logo, ChannelMatcher.cleanVodTitle(m.name),
                TileColours[(m.key.hashCode() and 0x7fffffff) % TileColours.size],
                progress = p?.takeIf { !it.watched }?.fraction,
            ) { nav.go(Route.Play(kidsFilmRequest(m, p, tmdb[m.key]?.backdrop))) }
        }
        KidsTab.LIVE -> items(cat.channels, key = { "c" + it.key }) { ch ->
            val on = cat.nowNext(ch, now).first
            KidsTile(
                ch.logo, null, ch.name.replace(Regex("(?i)^\\s*[a-z]{2,3}\\s*[:|]\\s*"), ""), TileColours[(ch.key.hashCode() and 0x7fffffff) % TileColours.size],
                subtitle = on?.title, contain = true,
            ) { nav.go(Route.Live(ch.key, showList = false)) }
        }
        KidsTab.AGAIN -> items(again, key = { "a" + it.key }) { w ->
            KidsTile(
                w.image, null, ChannelMatcher.cleanVodTitle(w.title), TileColours[(w.refKey.hashCode() and 0x7fffffff) % TileColours.size],
                subtitle = if (w.kind == "episode") "Series ${w.season} · Episode ${w.episode}" else null,
                progress = w.fraction.takeIf { !w.watched },
            ) {
                if (w.kind == "movie") cat.movieByKey[w.refKey]?.let { m -> nav.go(Route.Play(kidsFilmRequest(m, w, null))) }
                else nav.go(Route.KidsSeries(w.refKey))
            }
        }
    }
}

/** A show: big title, chunky season pills, then episode tiles. */
@Composable
fun KidsSeriesScreen(nav: Navigator, key: String) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val progress by repo.store.progress.collectAsState()
    val tmdb by repo.tmdb.collectAsState()
    val item = cat.seriesByKey[key]
    val detail by produceState<SeriesDetail?>(null, item?.key) {
        value = item?.let { runCatching { repo.seriesDetail(repo.seriesAsChosen(it)) }.getOrNull() }
    }
    val seasons = detail?.seasons?.keys?.sorted().orEmpty()
    // Start on the season of the last episode watched.
    val lastSeason = remember(progress, item?.key) {
        progress.values.filter { it.kind == "episode" && it.refKey == key }.maxByOrNull { it.updatedAt }?.season
    }
    var season by rememberSaveable { mutableStateOf<Int?>(null) }
    val shownSeason = season ?: lastSeason?.takeIf { it in seasons } ?: seasons.firstOrNull()
    val episodes: List<Episode> = shownSeason?.let { detail?.seasons?.get(it) }.orEmpty()
    val firstFr = remember { FocusRequester() }
    LaunchedEffect(episodes.isNotEmpty()) { if (episodes.isNotEmpty()) { withFrameNanos { }; requestFocusSafely(firstFr) } }

    KidsBackground {
        if (item == null) {
            ReadyingMessage("This show isn't here any more")
            return@KidsBackground
        }
        val titled = rememberTitled(true, item.tmdbId ?: tmdb[item.key]?.id)
        Column(Modifier.fillMaxSize().padding(start = G.SafeH, end = G.SafeH, top = G.SafeV - 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(90.dp)) {
                val logo = titled.art?.logo
                if (logo != null) {
                    AsyncImage(model = logo, contentDescription = item.name, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart, modifier = Modifier.height(84.dp).width(420.dp))
                } else {
                    KidsText(ChannelMatcher.cleanVodTitle(item.name), 36.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (seasons.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
                    items(seasons, key = { it }) { s ->
                        KidsPill("Series $s", null, KidsTab.SHOWS.colour, selected = s == shownSeason) { season = s }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (detail == null) {
                ReadyingMessage("Finding the episodes…")
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 50.dp, start = 6.dp, end = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalArrangement = Arrangement.spacedBy(26.dp),
                    modifier = Modifier.fillMaxSize().pageKeys(rows = 2),
                ) {
                    items(episodes, key = { it.key }) { ep ->
                        val p = progress[ep.key]
                        run {
                            KidsEpisodeTile(ep, p, detail?.backdrop ?: item.cover, if (ep == episodes.first()) firstFr else null) {
                                nav.go(
                                    Route.Play(
                                        PlayRequest(
                                            progressKey = ep.key, kind = "episode", title = item.name,
                                            subtitle = "S${ep.season} E${ep.episode} · ${ep.title}",
                                            image = ep.image ?: detail?.backdrop ?: item.cover,
                                            sources = listOf(ep.source), refKey = item.key,
                                            season = ep.season, episode = ep.episode,
                                            startMs = if (p == null || p.watched) 0 else p.positionMs,
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KidsEpisodeTile(ep: Episode, p: WatchProgress?, fallback: String?, focusRequester: FocusRequester?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, Bouncy, label = "ep")
    val shape = RoundedCornerShape(24.dp)
    val colour = TileColours[ep.episode % TileColours.size]
    Column(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        FocusCard(
            onClick = onClick, corner = 24.dp, style = FocusStyle.Lift, focusedScale = 1f, tint = colour,
            onFocusChange = { focused = it }, focusRequester = focusRequester,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        ) { f ->
            Box(Modifier.fillMaxSize().clip(shape).background(colour)) {
                val img = ep.image ?: fallback
                if (img != null) AsyncImage(model = img, contentDescription = ep.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                // Episode number badge.
                Box(
                    Modifier.padding(12.dp).size(46.dp).clip(CircleShape).background(colour).border(3.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { KidsText("${ep.episode}", 20.sp, color = Color.White) }
                if (focused) {
                    Box(Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Color(0xE6FFFFFF)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Navy, modifier = Modifier.size(42.dp))
                    }
                }
                if (p != null && !p.watched && p.fraction > 0.02f) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(8.dp)
                            .clip(CircleShape).background(Color(0x66FFFFFF))
                    ) { Box(Modifier.fillMaxWidth(p.fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Color(0xFFFFD43B))) }
                }
                Box(Modifier.fillMaxSize().border(if (f) 6.dp else 0.dp, Color.White, shape))
            }
        }
        Spacer(Modifier.height(10.dp))
        KidsText(ep.title.ifBlank { "Episode ${ep.episode}" }, 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp))
        if (p?.watched == true) KidsText("Watched ✓", 14.sp, weight = FontWeight.Medium, color = Color(0xFF2F9E44), modifier = Modifier.padding(horizontal = 6.dp))
    }
}
