package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.FilmCollection

/** Collections this profile can see: only films it can see, and at least two of them. */
@Composable
fun rememberVisibleCollections(cat: Catalogue): List<FilmCollection> {
    val all by GlassApp.repo.collections.collectAsState()
    return remember(all, cat.movies) {
        all.mapNotNull { c ->
            val keys = c.filmKeys.filter { it in cat.movieByKey }
            if (keys.size >= 2) c.copy(filmKeys = keys) else null
        }
    }
}

/** Films → Collections: a grid of film series. */
@Composable
fun CollectionsGrid(collections: List<FilmCollection>, state: LazyGridState, firstFocus: FocusRequester?, nav: Navigator) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        state = state,
        contentPadding = PaddingValues(start = G.SafeH, end = G.SafeH, top = 16.dp, bottom = G.SafeV),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        modifier = Modifier.fillMaxSize().pageKeys(rows = 2),
    ) {
        itemsIndexed(collections, key = { _, c -> c.id }) { i, c ->
            CollectionCard(c, if (i == 0) firstFocus else null) { nav.go(Route.Collection(c.id)) }
        }
    }
}

@Composable
fun CollectionCard(c: FilmCollection, focusRequester: FocusRequester? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier) {
        FocusCard(
            onClick = onClick, style = FocusStyle.Lift, corner = 12.dp, tint = G.Chip, focusRequester = focusRequester,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        ) {
            Box(Modifier.fillMaxSize()) {
                AsyncImage(model = c.backdrop ?: c.poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)), startY = 90f)))
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    T(c.name.removeSuffix(" Collection"), size = 15.sp, weight = FontWeight.SemiBold, shadow = ArtShadow, maxLines = 2)
                    T("${c.filmKeys.size} films", size = 11.sp, color = G.TextDim, shadow = ArtShadow)
                }
            }
        }
    }
}

/** One collection: backdrop header, then its films in release order, numbered. */
@Composable
fun CollectionScreen(nav: Navigator, id: Int) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val visible = rememberVisibleCollections(cat)
    val c = visible.firstOrNull { it.id == id }
    val progress by repo.store.progress.collectAsState()
    val fr = remember { FocusRequester() }
    LaunchedEffect(c != null) { if (c != null) { withFrameNanos { }; requestFocusSafely(fr) } }

    Box(Modifier.fillMaxSize().background(G.Bg)) {
        if (c == null) {
            T("This collection isn't available.", size = 14.sp, color = G.TextDim, modifier = Modifier.padding(G.SafeH))
            return@Box
        }
        AsyncImage(model = c.backdrop, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(380.dp))
        Box(
            Modifier.fillMaxWidth().height(382.dp).background(
                Brush.verticalGradient(listOf(Color(0x33000000), Color(0x990B0D12), G.Bg))
            )
        )
        Column(Modifier.fillMaxSize().padding(top = 110.dp)) {
            Column(Modifier.padding(horizontal = G.SafeH)) {
                T(c.name, size = 30.sp, weight = FontWeight.Bold, shadow = ArtShadow)
                Spacer(Modifier.height(6.dp))
                T("${c.filmKeys.size} films in your library · in release order", size = 13.sp, color = G.TextDim, shadow = ArtShadow)
                c.overview?.let {
                    Spacer(Modifier.height(10.dp))
                    T(it, size = 13.sp, color = G.Text, maxLines = 3, modifier = Modifier.width(720.dp), shadow = ArtShadow)
                }
            }
            Spacer(Modifier.height(14.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(horizontal = G.SafeH, vertical = 12.dp),
            ) {
                itemsIndexed(c.filmKeys, key = { _, k -> k }) { i, k ->
                    val m = cat.movieByKey[k] ?: return@itemsIndexed
                    val p = progress["m:$k"]
                    Column(Modifier.width(132.dp)) {
                        FocusCard(
                            onClick = { nav.go(Route.Film(k)) }, style = FocusStyle.Lift, corner = 10.dp, tint = G.Chip,
                            focusRequester = if (i == 0) fr else null,
                            modifier = Modifier.fillMaxWidth().height(198.dp),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                AsyncImage(model = tmdbPoster(m.key, false, m.tmdbId, m.name, m.year, m.poster), contentDescription = m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                if (p != null && !p.watched) ProgressLine(p.fraction, Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth(), height = 4.dp, color = Color.White)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        T("${i + 1}. ${com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle(m.name)}", size = 12.sp, weight = FontWeight.Medium, maxLines = 1)
                        T(listOfNotNull(m.year, if (p?.watched == true) "Watched" else null).joinToString(" · "), size = 11.sp, color = G.TextDim)
                    }
                }
            }
        }
    }
}
