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

/** TMDB images for a title (logo, plain/titled backdrops and posters); [resolved] false while still looking. */
class Titled(val resolved: Boolean, val art: com.bscott.glasstv.data.TitledArt?)

@Composable
fun rememberTitled(tv: Boolean, tmdbId: Int?): Titled {
    val repo = GlassApp.repo
    val known = tmdbId?.let { repo.knownTitledArt(tv, it) }
    val noTmdb = tmdbId == null || repo.tmdbKey().isBlank() || com.bscott.glasstv.PreviewMode.enabled
    val initial = if (known != null || noTmdb) Titled(true, known) else Titled(false, null)
    val state by produceState(initial, tv, tmdbId) {
        if (value.resolved || tmdbId == null) return@produceState
        delay(120)
        val quick = withTimeoutOrNull(1_200) { repo.titledArt(tv, tmdbId) }
        if (quick != null) { value = Titled(true, quick); return@produceState }
        value = Titled(true, null)
        repo.titledArt(tv, tmdbId)?.let { value = Titled(true, it) }
    }
    return state
}

/** Wide card: clean scene with the title logo (Apple TV style); titled backdrop if there's no logo. */
class CardArt(val resolved: Boolean, val image: String?, val logo: String?, val needsTitle: Boolean)

fun wideArt(t: Titled, fallback: String?): CardArt {
    if (!t.resolved) return CardArt(false, null, null, false)
    val a = t.art
    return when {
        a?.logo != null && (a.plainBackdrop ?: fallback) != null -> CardArt(true, a.plainBackdrop ?: fallback, a.logo, false)
        a?.titledBackdrop != null -> CardArt(true, a.titledBackdrop, null, false)
        else -> CardArt(true, a?.plainBackdrop ?: fallback, null, true)
    }
}

/** Portrait card: text-free poster with the logo laid over it; the titled poster if there's no logo. */
fun posterArt(t: Titled, fallback: String?): CardArt {
    if (!t.resolved) return CardArt(false, null, null, false)
    val a = t.art
    return when {
        a?.logo != null && a.plainPoster != null -> CardArt(true, a.plainPoster, a.logo, false)
        else -> CardArt(true, a?.titledPoster ?: fallback ?: a?.plainPoster, null, false)
    }
}

@Composable
fun rememberCardArt(item: com.bscott.glasstv.data.TmdbRowItem): CardArt =
    wideArt(rememberTitled(item.tv, item.tmdbId), item.backdrop ?: item.poster)
