package com.bscott.glasstv.data

/** A title from one of TMDB's lists, with card-sized artwork. */
data class TmdbListItem(
    val id: Int,
    val tv: Boolean,
    val title: String,
    val original: String,
    val year: String?,
    val poster: String?,
    val backdrop: String?,
    val rating: String?,
    val genreIds: List<Int> = emptyList(),
)

/** Which TMDB list a row comes from and how often it's refreshed. */
data class TmdbRowDef(
    val id: String,
    val title: String,
    val tv: Boolean,
    val path: String,
    val params: Map<String, String>,
    val maxAgeMs: Long,
    val pages: Int,
)

/** A row as shown: only titles that are in the (visible) library. */
data class TmdbRowItem(
    val key: String,
    val tv: Boolean,
    val tmdbId: Int,
    val title: String,
    val year: String?,
    val rating: String?,
    val poster: String?,
    val backdrop: String?,
    val genre: String? = null,
)

data class TmdbRow(val id: String, val title: String, val tv: Boolean, val items: List<TmdbRowItem>)

/** Backdrop with the title on it, or a plain backdrop and a logo to overlay. */
data class TitledArt(
    val titledBackdrop: String?,
    val plainBackdrop: String?,
    val logo: String?,
    /** Poster without text (Apple-style cards put the logo over it). */
    val plainPoster: String? = null,
    val titledPoster: String? = null,
)

/** TMDB artwork for a library title. */
data class TmdbArt(val poster: String?, val backdrop: String?)

data class TmdbRows(
    val films: List<TmdbRow> = emptyList(),
    val series: List<TmdbRow> = emptyList(),
    /** Library key → TMDB artwork, for every title that appeared in a list. */
    val art: Map<String, TmdbArt> = emptyMap(),
    val updatedAt: Long = 0,
) {
    fun row(id: String): TmdbRow? = films.firstOrNull { it.id == id } ?: series.firstOrNull { it.id == id }
}

/** Raw list results, before matching against the library. */
data class TmdbLists(
    val defs: List<TmdbRowDef> = emptyList(),
    val items: Map<String, List<TmdbListItem>> = emptyMap(),
    val updatedAt: Long = 0,
    /** "m28" / "t18" → genre name. */
    val genres: Map<String, String> = emptyMap(),
)

object TmdbRowDefs {
    private const val HOUR = 60 * 60 * 1000L
    private const val DAY = 24 * HOUR
    private val uk = mapOf("region" to "GB")

    /** Trending is worldwide (TMDB has no regional trending); everything else is the UK. */
    fun fixed(): List<TmdbRowDef> = listOf(
        TmdbRowDef("f-trending", "Trending films", false, "/trending/movie/day", emptyMap(), 3 * HOUR, 3),
        TmdbRowDef("s-trending", "Trending series", true, "/trending/tv/day", emptyMap(), 3 * HOUR, 3),
        TmdbRowDef("f-popular", "Popular in the UK", false, "/movie/popular", uk, DAY, 5),
        TmdbRowDef("s-popular", "Popular series", true, "/tv/popular", emptyMap(), DAY, 5),
        TmdbRowDef("f-cinema", "In UK cinemas now", false, "/movie/now_playing", uk, DAY, 2),
        TmdbRowDef("f-top", "Top rated films", false, "/movie/top_rated", uk, 7 * DAY, 5),
        TmdbRowDef("s-top", "Top rated series", true, "/tv/top_rated", emptyMap(), 7 * DAY, 5),
    )

    private val skipGenres = setOf("TV Movie", "News", "Talk", "Soap")

    fun genre(tv: Boolean, id: Int, name: String): TmdbRowDef? {
        if (name in skipGenres) return null
        val params = buildMap {
            put("with_genres", id.toString())
            put("sort_by", "popularity.desc")
            put("vote_count.gte", if (tv) "30" else "100")
            if (!tv) { put("region", "GB"); put("watch_region", "GB") }
        }
        return TmdbRowDef(
            (if (tv) "s-g" else "f-g") + id, name.replace(" & ", " & "), tv,
            if (tv) "/discover/tv" else "/discover/movie", params, DAY, 4,
        )
    }
}

/**
 * Finds the library title for a TMDB list entry: by TMDB id when the provider gives one,
 * otherwise by cleaned title (TMDB title or original title), checking the year.
 */
class LibraryMatcher(cat: Catalogue) {
    private val moviesById: Map<Int, VodItem> = HashMap<Int, VodItem>().apply { cat.movies.forEach { m -> m.tmdbId?.let { putIfAbsent(it, m) } } }
    private val seriesById: Map<Int, SeriesItem> = HashMap<Int, SeriesItem>().apply { cat.series.forEach { s -> s.tmdbId?.let { putIfAbsent(it, s) } } }
    private val moviesByTitle: Map<String, List<VodItem>> = cat.movies.groupBy { key(it.name) }
    private val seriesByTitle: Map<String, List<SeriesItem>> = cat.series.groupBy { key(it.name) }

    fun movie(t: TmdbListItem): VodItem? =
        moviesById[t.id] ?: choose(candidates(moviesByTitle, t), t.year) { it.year }

    /** For collections: same TMDB id, or same title AND release year within one (never title alone). */
    fun movieStrict(t: TmdbListItem): VodItem? {
        moviesById[t.id]?.let { return it }
        val y = t.year?.toIntOrNull() ?: return null
        return candidates(moviesByTitle, t).firstOrNull { m -> m.year?.toIntOrNull()?.let { kotlin.math.abs(it - y) <= 1 } == true }
    }

    fun series(t: TmdbListItem): SeriesItem? =
        seriesById[t.id] ?: choose(candidates(seriesByTitle, t), t.year) { it.year }

    private fun <T> candidates(map: Map<String, List<T>>, t: TmdbListItem): List<T> {
        val a = map[key(t.title)].orEmpty()
        val k2 = key(t.original)
        return if (k2 == key(t.title)) a else a + map[k2].orEmpty()
    }

    private fun <T> choose(list: List<T>, year: String?, yearOf: (T) -> String?): T? {
        if (list.isEmpty()) return null
        if (year == null) return list.first()
        list.firstOrNull { yearOf(it) == year }?.let { return it }
        val y = year.toIntOrNull()
        list.firstOrNull { val iy = yearOf(it)?.toIntOrNull(); iy != null && y != null && kotlin.math.abs(iy - y) <= 1 }?.let { return it }
        // No year on the library title: accept the title match (remakes are the risk, so only then).
        return list.firstOrNull { yearOf(it) == null }
    }

    companion object {
        fun key(name: String): String = ChannelMatcher.normalize(TmdbClient.cleanTitle(name))
    }
}

/** Matches every list against the library and builds the rows (call off the main thread). */
fun buildTmdbRows(lists: TmdbLists, matcher: LibraryMatcher, minItems: Int = 4, maxItems: Int = 30): TmdbRows {
    val art = HashMap<String, TmdbArt>()
    val films = ArrayList<TmdbRow>()
    val series = ArrayList<TmdbRow>()
    for (def in lists.defs) {
        val src = lists.items[def.id] ?: continue
        val seen = HashSet<String>()
        val items = ArrayList<TmdbRowItem>()
        for (t in src) {
            val (key, name, year) = if (def.tv) {
                val s = matcher.series(t) ?: continue
                Triple(s.key, s.name, s.year)
            } else {
                val m = matcher.movie(t) ?: continue
                Triple(m.key, m.name, m.year)
            }
            art.putIfAbsent(key, TmdbArt(t.poster, t.backdrop))
            if (!seen.add(key) || items.size >= maxItems) continue
            val genre = t.genreIds.firstNotNullOfOrNull { lists.genres[(if (def.tv) "t" else "m") + it] }
            items.add(TmdbRowItem(key, def.tv, t.id, t.title.ifBlank { name }, t.year ?: year, t.rating, t.poster, t.backdrop, genre))
        }
        if (items.size >= minItems) (if (def.tv) series else films).add(TmdbRow(def.id, def.title, def.tv, items))
    }
    return TmdbRows(films, series, art, lists.updatedAt)
}
