package com.bscott.glasstv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.TmdbArt
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** [resolved] is false while a first TMDB lookup is still in flight. */
class ArtState(val resolved: Boolean, val art: TmdbArt?)

/**
 * TMDB artwork for a library title, TMDB-first with the provider as fallback.
 * Known art (rows, earlier lookups) shows instantly; otherwise a card waits briefly
 * for TMDB (cards scrolled past quickly never trigger a lookup) before falling back.
 */
@Composable
fun rememberTmdbArt(key: String, tv: Boolean, tmdbId: Int?, name: String, year: String?): ArtState {
    val repo = GlassApp.repo
    val known = repo.knownArt(key)
    val initial = if (known != null || repo.artMissing(key)) ArtState(true, known) else ArtState(false, null)
    val state by produceState(initial, key) {
        if (value.resolved) return@produceState
        delay(180)
        val quick = withTimeoutOrNull(900) { repo.artFor(key, tv, tmdbId, name, year) }
        if (quick != null) { value = ArtState(true, quick); return@produceState }
        value = ArtState(true, null)
        repo.artFor(key, tv, tmdbId, name, year)?.let { value = ArtState(true, it) }
    }
    return state
}

/** Poster image to show: TMDB's, else the provider's; null while still looking. */
@Composable
fun tmdbPoster(key: String, tv: Boolean, tmdbId: Int?, name: String, year: String?, provider: String?): String? {
    val s = rememberTmdbArt(key, tv, tmdbId, name, year)
    return if (!s.resolved) null else s.art?.poster ?: provider
}
