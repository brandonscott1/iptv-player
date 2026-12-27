package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.CastMember
import kotlinx.coroutines.delay

/**
 * X-Ray, simplified (Prime Video-style): who's in what you're watching, and — for whoever you
 * move to — what else they're in that you have. Opening a title leaves the player for its page.
 */
@Composable
fun XRayPanel(req: PlayRequest, nav: Navigator, modifier: Modifier = Modifier) {
    val repo = GlassApp.repo
    val cat by repo.visible.collectAsState()
    val castState by safeState<List<CastMember>?>(null, req.progressKey) {
        value = runCatching { repo.castFor(req.kind, req.refKey, req.season, req.episode) }.getOrDefault(emptyList()).uniqueBy { it.id }
    }
    val cast = castState
    var person by remember { mutableStateOf<CastMember?>(null) }
    // Look someone up only once you've settled on them (not while scrolling past).
    val library by safeState<com.bscott.glasstv.data.Repository.PersonResults?>(null, person?.id) {
        value = null
        val p = person ?: return@safeState
        if (!com.bscott.glasstv.PreviewMode.enabled) delay(350)
        value = runCatching { repo.personInLibrary(p.id, p.name, cat, req.refKey) }.getOrNull()
    }
    val firstFr = remember { FocusRequester() }
    SafeEffect(!cast.isNullOrEmpty()) { if (!cast.isNullOrEmpty()) { withFrameNanos { }; requestFocusSafely(firstFr) } }

    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000), Color(0xF2000000)), startY = 120f))) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 30.dp)) {
            T(
                if (req.kind == "episode") "In this episode" else "Cast",
                size = 20.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = 60.dp), shadow = ArtShadow,
            )
            when {
                cast == null -> T("Finding the cast…", size = 13.sp, color = G.TextDim, modifier = Modifier.padding(start = 60.dp, top = 10.dp))
                cast.isEmpty() -> T(
                    if (repo.tmdbKey().isNotBlank()) "TMDB doesn't list the cast for this one." else "Cast needs a TMDB key (Settings → TMDB artwork).",
                    size = 13.sp, color = G.TextDim, modifier = Modifier.padding(start = 60.dp, top = 10.dp),
                )
                else -> LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(horizontal = 60.dp, vertical = 14.dp),
                ) {
                    itemsIndexed(cast, key = { _, c -> c.id }) { i, c ->
                        CastCard(c, if (i == 0) firstFr else null, onFocus = { person = c })
                    }
                }
            }
            val lib = library
            val p = person
            Box(Modifier.height(196.dp)) {
                if (p != null && lib != null) {
                    val titles: List<Triple<String, String?, () -> Unit>> =
                        lib.films.map { m ->
                            Triple(m.name, m.poster, { nav.replace(Route.Film(m.key)) })
                        } + lib.series.map { s ->
                            Triple(s.name, s.cover, { nav.replace(Route.SeriesInfo(s.key)) })
                        }
                    // By library key: two films can share a name (and have no poster).
                    val ids = lib.films.map { "f" + it.key } + lib.series.map { "s" + it.key }
                    Column {
                        T(
                            if (titles.isEmpty()) "Nothing else with ${p.name} in your library" else "Also with ${p.name}",
                            size = 15.sp, weight = FontWeight.SemiBold, color = if (titles.isEmpty()) G.TextDim else G.Text,
                            modifier = Modifier.padding(start = 60.dp, top = 4.dp),
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(horizontal = 60.dp, vertical = 10.dp),
                        ) {
                            itemsIndexed(titles, key = { i, _ -> ids.getOrNull(i) ?: i }) { _, (name, img, open) ->
                                Column(Modifier.width(96.dp)) {
                                    FocusCard(onClick = open, style = FocusStyle.Lift, corner = 8.dp, tint = G.Chip, modifier = Modifier.fillMaxWidth().height(140.dp)) {
                                        AsyncImage(model = img, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CastCard(c: CastMember, focusRequester: FocusRequester?, onFocus: () -> Unit) {
    Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FocusCard(
            onClick = onFocus, corner = 48.dp, style = FocusStyle.Lift, focusedScale = 1.1f, tint = G.Chip,
            focusRequester = focusRequester, onFocusChange = { if (it) onFocus() },
            modifier = Modifier.size(96.dp),
        ) { f ->
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(Color(0xFF2A3140)).border(if (f) 3.dp else 0.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                T(c.name.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), size = 26.sp, weight = FontWeight.SemiBold, color = G.TextDim)
                if (c.photo != null) AsyncImage(model = c.photo, contentDescription = c.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
            }
        }
        Spacer(Modifier.height(8.dp))
        T(c.name, size = 12.sp, weight = FontWeight.SemiBold, maxLines = 1)
        c.character?.let { T(it, size = 11.sp, color = G.TextDim, maxLines = 1) }
    }
}
