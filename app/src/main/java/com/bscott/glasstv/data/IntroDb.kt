package com.bscott.glasstv.data

import org.json.JSONObject

/** A part of an episode the viewer can skip, in milliseconds. */
data class Segment(val startMs: Long, val endMs: Long)

/** Intro / recap / end credits for one episode (any may be missing). */
data class EpisodeSegments(val intro: Segment?, val recap: Segment?, val outro: Segment?)

/**
 * Community intro timestamps from introdb.app (free, no key for reads), looked up by the
 * series' IMDb id + season + episode. Coverage is crowd-sourced: popular shows mostly,
 * so a missing answer just means no Skip button. Answers are cached for a few days.
 */
class IntroDbClient(private val cache: DiskCache) {
    fun episode(imdbId: String, season: Int, episode: Int): EpisodeSegments? {
        val url = "https://api.introdb.app/segments?imdb_id=$imdbId&season=$season&episode=$episode"
        val json = runCatching { JSONObject(cache.fetch(url, "Halo/1.0", MAX_AGE).readText()) }.getOrNull() ?: return null
        fun seg(name: String): Segment? {
            val o = json.optJSONObject(name) ?: return null
            val start = (o.optDouble("start_sec", Double.NaN).takeIf { !it.isNaN() }?.times(1000))
                ?: o.optLong("start_ms", -1).takeIf { it >= 0 }?.toDouble() ?: return null
            val end = (o.optDouble("end_sec", Double.NaN).takeIf { !it.isNaN() }?.times(1000))
                ?: o.optLong("end_ms", -1).takeIf { it >= 0 }?.toDouble()
            return Segment(start.toLong(), end?.toLong() ?: Long.MAX_VALUE).takeIf { it.endMs > it.startMs }
        }
        val s = EpisodeSegments(seg("intro"), seg("recap"), seg("outro"))
        return s.takeIf { it.intro != null || it.recap != null || it.outro != null }
    }

    companion object { private const val MAX_AGE = 3L * 24 * 60 * 60 * 1000 }
}

/**
 * TheIntroDB (theintrodb.org): community intro/recap/credits times by TMDB id; free for
 * anonymous reads (30 requests per 10s). Segments come as lists of {start_ms, end_ms};
 * a missing intro/recap start means "from the beginning", a missing credits end "to the end".
 * The video's length is sent too, so the right release (e.g. extended cut) is matched.
 */
class TheIntroDbClient(private val cache: DiskCache) {
    fun episode(tmdbId: Int, season: Int, episode: Int, durationMs: Long?): EpisodeSegments? {
        val url = buildString {
            append("https://api.theintrodb.org/v4/media?tmdb_id=").append(tmdbId)
            append("&season=").append(season).append("&episode=").append(episode)
            if (durationMs != null && durationMs > 0) append("&duration_ms=").append(durationMs)
        }
        val json = runCatching { JSONObject(cache.fetch(url, "Halo/1.0", MAX_AGE).readText()) }.getOrNull() ?: return null
        fun seg(name: String, endRequired: Boolean): Segment? {
            val a = json.optJSONArray(name) ?: return null
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val start = if (o.isNull("start_ms")) 0L else o.optLong("start_ms", 0L)
                val end = if (o.isNull("end_ms")) null else o.optLong("end_ms")
                if (end == null && endRequired) continue
                val e = end ?: Long.MAX_VALUE
                if (e > start) return Segment(start, e)
            }
            return null
        }
        val s = EpisodeSegments(seg("intro", true), seg("recap", true), seg("credits", false))
        return s.takeIf { it.intro != null || it.recap != null || it.outro != null }
    }

    companion object { private const val MAX_AGE = 3L * 24 * 60 * 60 * 1000 }
}
