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

/** What a TMDB row card shows: [image] (titled backdrop when there is one) and an optional [logo] to overlay. */
class CardArt(val resolved: Boolean, val image: String?, val logo: String?)

@Composable
fun rememberCardArt(item: com.bscott.glasstv.data.TmdbRowItem): CardArt {
    val repo = GlassApp.repo
    fun from(t: com.bscott.glasstv.data.TitledArt?): CardArt = when {
        t?.titledBackdrop != null -> CardArt(true, t.titledBackdrop, null)
        t != null -> CardArt(true, t.plainBackdrop ?: item.backdrop ?: item.poster, t.logo)
        else -> CardArt(true, item.backdrop ?: item.poster, null)
    }
    val known = repo.knownTitledArt(item.tv, item.tmdbId)
    val noTmdb = repo.tmdbKey().isBlank() || com.bscott.glasstv.PreviewMode.enabled
    val initial = if (known != null || noTmdb) from(known) else CardArt(false, null, null)
    val state by produceState(initial, item.key, item.tmdbId) {
        if (value.resolved) return@produceState
        delay(120)
        val quick = withTimeoutOrNull(1_200) { repo.titledArt(item.tv, item.tmdbId) }
        if (quick != null) { value = from(quick); return@produceState }
        value = from(null)
        repo.titledArt(item.tv, item.tmdbId)?.let { value = from(it) }
    }
    return state
}
