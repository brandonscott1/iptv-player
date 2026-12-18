package com.bscott.glasstv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** Artwork and details from The Movie Database for one film or series. */
data class TmdbInfo(
    val id: Int,
    val tv: Boolean,
    val title: String,
    val backdrop: String?,
    val poster: String?,
    val logo: String?,
    val overview: String?,
    val year: String?,
    val runtimeMins: Int?,
    val genres: List<String>,
    val rating: String?,
    val cast: List<String>,
    val director: String?,
    val seasons: Int?,
)

data class TmdbEpisode(val season: Int, val episode: Int, val name: String?, val still: String?, val overview: String?, val runtimeMins: Int?)

/**
 * Minimal TMDB v3 client. Accepts either the short "API Key" (sent as api_key=)
 * or the long "API Read Access Token" (sent as a Bearer header).
 * Responses are cached on disk for two weeks, so each title is looked up once.
 */
class TmdbClient(private val key: String, private val cache: DiskCache) {

    private val bearer = key.length > 40
    private val headers: Map<String, String> = if (bearer) mapOf("Authorization" to "Bearer $key") else emptyMap()

    private fun url(path: String, params: Map<String, String> = emptyMap()): String {
        val all = LinkedHashMap<String, String>()
        all["language"] = "en-GB"
        all.putAll(params)
        if (!bearer) all["api_key"] = key
        val q = all.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        return "$BASE$path?$q"
    }

    private fun get(path: String, params: Map<String, String> = emptyMap(), maxAgeMs: Long = CACHE_MS): JSONObject {
        val f = cache.fetch(url(path, params), "", maxAgeMs, headers = headers)
        return JSONObject(f.readText())
    }

    /** One of TMDB's lists (trending, popular, a genre…), [pages] × 20 titles. */
    fun list(def: TmdbRowDef, maxAgeMs: Long): List<TmdbListItem> {
        val out = ArrayList<TmdbListItem>(def.pages * 20)
        for (page in 1..def.pages) {
            val res = get(def.path, def.params + ("page" to page.toString()), maxAgeMs).optJSONArray("results") ?: break
            for (i in 0 until res.length()) res.optJSONObject(i)?.let { o -> listItem(o, def.tv)?.let(out::add) }
            if (res.length() < 20) break
        }
        return out
    }

    /**
     * Card artwork that names the title: TMDB's English backdrop (the one with the title on it),
     * or failing that the plain backdrop plus the English title logo to lay over it. One request.
     */
    fun titledArt(tv: Boolean, id: Int): TitledArt {
        val d = get(if (tv) "/tv/$id/images" else "/movie/$id/images", mapOf("include_image_language" to "en,null"))
        fun best(a: org.json.JSONArray?, lang: String?): JSONObject? {
            if (a == null) return null
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .filter { if (lang == null) it.isNull("iso_639_1") || it.optString("iso_639_1").isBlank() else it.optString("iso_639_1") == lang }
                .maxWithOrNull(compareBy<JSONObject>({ it.optDouble("vote_average", 0.0) }, { it.optInt("vote_count", 0) }))
        }
        val titled = best(d.optJSONArray("backdrops"), "en")?.str("file_path")
        val plain = best(d.optJSONArray("backdrops"), null)?.str("file_path")
        val logos = d.optJSONArray("logos")
        val logo = (best(logos, "en"))?.str("file_path")
        val posters = d.optJSONArray("posters")
        return TitledArt(
            titledBackdrop = titled?.let { IMG + "w780" + it },
            plainBackdrop = plain?.let { IMG + "w780" + it },
            logo = logo?.let { IMG + "w300" + it },
            plainPoster = best(posters, null)?.str("file_path")?.let { IMG + "w342" + it },
            titledPoster = best(posters, "en")?.str("file_path")?.let { IMG + "w342" + it },
        )
    }

    /**
     * Artwork for a programme in the TV guide, by its title. Only an exact title match counts
     * (news, sport and magazine shows usually have none), series first, then films.
     */
    fun programmeArt(title: String): TmdbListItem? {
        val q = programmeTitle(title)
        if (q.length < 2) return null
        val want = ChannelMatcher.normalize(q)
        for (tv in listOf(true, false)) {
            val res = get(if (tv) "/search/tv" else "/search/movie", mapOf("query" to q, "include_adult" to "false")).optJSONArray("results") ?: continue
            val hit = (0 until res.length()).mapNotNull { res.optJSONObject(it) }.firstOrNull { o ->
                o.str("backdrop_path") != null && (ChannelMatcher.normalize(o.optString(if (tv) "name" else "title")) == want ||
                    ChannelMatcher.normalize(o.optString(if (tv) "original_name" else "original_title")) == want)
            }
            if (hit != null) return listItem(hit, tv)
        }
        return null
    }

    /** IMDb id for a TMDB film/series (for intro-timestamp lookups); cached a month. */
    /** TMDB's "recommendations" for a title, topped up with "similar" when there are few. */
    fun recommendations(tv: Boolean, id: Int): List<TmdbListItem> {
        val type = if (tv) "tv" else "movie"
        fun read(path: String) = runCatching { get(path, maxAgeMs = 3L * 24 * 60 * 60 * 1000).optJSONArray("results") }.getOrNull()
            ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> listItem(o, tv) } } }.orEmpty()
        val rec = read("/$type/$id/recommendations")
        return if (rec.size >= 12) rec else (rec + read("/$type/$id/similar")).distinctBy { it.id }
    }

    /**
     * Actor (or director) search: the best-known person whose name matches, and the films and
     * series they're in, most popular first.
     */
    fun person(query: String): PersonCredits? {
        val week = 7L * 24 * 60 * 60 * 1000
        val res = get("/search/person", mapOf("query" to query, "include_adult" to "false"), week).optJSONArray("results") ?: return null
        val q = ChannelMatcher.normalize(query)
        val p = (0 until res.length()).mapNotNull { res.optJSONObject(it) }
            .firstOrNull { ChannelMatcher.normalize(it.optString("name")).contains(q) } ?: return null
        val id = p.optInt("id").takeIf { it > 0 } ?: return null
        val items = personCredits(id)
        return PersonCredits(p.optString("name"), p.str("profile_path")?.let { IMG + "w185" + it }, items)
    }

    // ---------------------------------------------------------------- collections

    /** The collection ("The Dark Knight Collection") a film belongs to, if any (shares the kids-check request). */
    fun movieCollection(id: Int): CollectionRef? = movieFacts(id).collection

    /** A TMDB keyword's id by its exact name ("marvel cinematic universe (mcu)"); null if not found. */
    fun keywordId(name: String): Int? {
        val a = get("/search/keyword", mapOf("query" to name), MONTH).optJSONArray("results") ?: return null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("name").equals(name, ignoreCase = true)) return o.optInt("id").takeIf { it > 0 }
        }
        return null
    }

    /** A collection's films in release order. */
    fun collection(id: Int): CollectionInfo? {
        val o = get("/collection/$id", maxAgeMs = MONTH)
        val parts = o.optJSONArray("parts") ?: return null
        val items = ArrayList<Pair<TmdbListItem, Double>>()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            listItem(p, false)?.let { items.add(it to p.optDouble("popularity", 0.0)) }
        }
        return CollectionInfo(
            id = id,
            name = o.optString("name").removeSuffix(" - Collection"),
            overview = o.str("overview"),
            poster = o.str("poster_path")?.let { IMG + "w342" + it },
            backdrop = o.str("backdrop_path")?.let { IMG + "w1280" + it },
            parts = items.map { it.first }.sortedBy { it.year ?: "9999" },
            popularity = items.sumOf { it.second },
        )
    }

    // ---------------------------------------------------------------- kids

    /** TMDB "discover" results ([pages] × 20). */
    fun discover(tv: Boolean, params: Map<String, String>, pages: Int): List<TmdbListItem> {
        val out = ArrayList<TmdbListItem>()
        for (page in 1..pages) {
            val res = runCatching { get(if (tv) "/discover/tv" else "/discover/movie", params + ("page" to page.toString()), WEEK) }
                .getOrNull()?.optJSONArray("results") ?: break
            for (i in 0 until res.length()) res.optJSONObject(i)?.let { o -> listItem(o, tv)?.let(out::add) }
            if (res.length() < 20) break
        }
        return out
    }

    /** Just the TMDB id for a title (a search, no details). */
    fun findId(tv: Boolean, name: String, year: String?): Int? {
        val title = cleanTitle(name)
        if (title.isBlank()) return null
        val path = if (tv) "/search/tv" else "/search/movie"
        val yearKey = if (tv) "first_air_date_year" else "year"
        val params = mutableMapOf("query" to title, "include_adult" to "false")
        if (!year.isNullOrBlank()) params[yearKey] = year
        var results = get(path, params, MONTH).optJSONArray("results") ?: JSONArray()
        if (results.length() == 0 && !year.isNullOrBlank()) {
            results = get(path, mapOf("query" to title, "include_adult" to "false"), MONTH).optJSONArray("results") ?: JSONArray()
        }
        return if (tv) pick(results, title, "name", "first_air_date", year) else pick(results, title, "title", "release_date", year)
    }

    /**
     * Everything the kids check needs about a film in one request: its UK rating (US if no UK one),
     * genres, popularity and collection. safe = null when there's no rating at all.
     */
    fun movieFacts(id: Int): KidsFacts {
        val o = get("/movie/$id", mapOf("append_to_response" to "release_dates"), MONTH)
        val res = o.optJSONObject("release_dates")?.optJSONArray("results")
        fun cert(country: String): String? {
            if (res == null) return null
            for (i in 0 until res.length()) {
                val r = res.optJSONObject(i) ?: continue
                if (r.optString("iso_3166_1") != country) continue
                val d = r.optJSONArray("release_dates") ?: continue
                for (j in 0 until d.length()) d.optJSONObject(j)?.optString("certification")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            return null
        }
        val gb = cert("GB")
        val us = cert("US")
        val safe = when {
            o.optBoolean("adult") -> false
            gb != null -> gb in KIDS_GB
            us != null -> us in setOf("G", "PG")
            else -> null
        }
        val coll = o.optJSONObject("belongs_to_collection")?.let { c ->
            c.optInt("id").takeIf { it > 0 }?.let { cid ->
                CollectionRef(cid, c.optString("name"), c.str("poster_path")?.let { IMG + "w342" + it }, c.str("backdrop_path")?.let { IMG + "w780" + it })
            }
        }
        return KidsFacts(safe, genreIds(o), o.optDouble("popularity", 0.0), coll, gb ?: us)
    }

    /** The same for a series: children's ratings (or TMDB's Kids genre without a teen/adult rating). */
    fun tvFacts(id: Int): KidsFacts {
        val o = get("/tv/$id", mapOf("append_to_response" to "content_ratings"), MONTH)
        val ratings = HashMap<String, String>()
        o.optJSONObject("content_ratings")?.optJSONArray("results")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { r -> ratings[r.optString("iso_3166_1")] = r.optString("rating").trim() }
        }
        val genres = genreIds(o)
        val us = ratings["US"]
        val gb = ratings["GB"]
        val teen = us in setOf("TV-PG", "TV-14", "TV-MA") || gb in setOf("12", "12A", "15", "18")
        val safe = when {
            o.optBoolean("adult") -> false
            us in setOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G") || gb in KIDS_GB -> true
            10762 in genres && !teen -> true
            ratings.values.any { it.isNotBlank() } -> false
            else -> null
        }
        return KidsFacts(safe, genres, o.optDouble("popularity", 0.0), null, gb?.takeIf { it.isNotBlank() } ?: us?.takeIf { it.isNotBlank() })
    }

    private fun genreIds(o: JSONObject): List<Int> =
        o.optJSONArray("genres")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optInt("id") } }.orEmpty()

    /** Films and series a person is in (or directed), most popular first. */
    fun personCredits(personId: Int): List<TmdbListItem> {
        val credits = get("/person/$personId/combined_credits", maxAgeMs = 7L * 24 * 60 * 60 * 1000)
        val raw = ArrayList<JSONObject>()
        credits.optJSONArray("cast")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(raw::add) }
        credits.optJSONArray("crew")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("job") == "Director" }?.let(raw::add) }
        return raw.sortedByDescending { it.optDouble("popularity", 0.0) }.mapNotNull { o ->
            when (o.optString("media_type")) {
                "movie" -> listItem(o, false)
                "tv" -> o.takeIf { it.optInt("episode_count", 2) >= 2 }?.let { listItem(it, true) }
                    ?.takeIf { t -> t.genreIds.none { g -> g == 10767 || g == 10763 } } // not talk shows or news
                else -> null
            }
        }.distinctBy { (if (it.tv) "t" else "m") + it.id }
    }

    /** Who's in a film, or in one episode (main cast then guest stars), in billing order. */
    fun cast(tv: Boolean, id: Int, season: Int, episode: Int): List<CastMember> {
        val o = when {
            !tv -> get("/movie/$id/credits", maxAgeMs = MONTH)
            season > 0 && episode > 0 -> get("/tv/$id/season/$season/episode/$episode/credits", maxAgeMs = MONTH)
            else -> get("/tv/$id/aggregate_credits", maxAgeMs = MONTH)
        }
        val out = ArrayList<CastMember>()
        fun read(arr: org.json.JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val pid = c.optInt("id").takeIf { it > 0 } ?: continue
                val character = c.str("character")
                    ?: c.optJSONArray("roles")?.optJSONObject(0)?.str("character")
                out.add(CastMember(pid, c.optString("name"), character, c.str("profile_path")?.let { IMG + "w185" + it }))
            }
        }
        read(o.optJSONArray("cast"))
        read(o.optJSONArray("guest_stars"))
        return out.distinctBy { it.id }.take(24)
    }

    fun imdbId(tv: Boolean, id: Int): String? =
        runCatching { get(if (tv) "/tv/$id/external_ids" else "/movie/$id/external_ids", maxAgeMs = 30L * 24 * 60 * 60 * 1000) }
            .getOrNull()?.str("imdb_id")?.takeIf { it.startsWith("tt") }

    /** TMDB's genre names for films or series (id → name). */
    fun genres(tv: Boolean): List<Pair<Int, String>> {
        val a = get(if (tv) "/genre/tv/list" else "/genre/movie/list", maxAgeMs = 30L * 24 * 60 * 60 * 1000).optJSONArray("genres") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o -> o.str("name")?.let { o.optInt("id") to it } }
    }

    /** Just the artwork for one title: a single request (by TMDB id when the provider gives one, else a search). */
    fun art(tv: Boolean, tmdbId: Int?, name: String, year: String?): TmdbListItem? {
        if (tmdbId != null && tmdbId > 0) {
            runCatching { listItem(get(if (tv) "/tv/$tmdbId" else "/movie/$tmdbId"), tv) }.getOrNull()?.let { return it }
        }
        val title = cleanTitle(name)
        if (title.isBlank()) return null
        val params = mutableMapOf("query" to title, "include_adult" to "false")
        if (!year.isNullOrBlank()) params[if (tv) "first_air_date_year" else "year"] = year
        val results = get(if (tv) "/search/tv" else "/search/movie", params).optJSONArray("results") ?: return null
        val id = pick(results, title, if (tv) "name" else "title", if (tv) "first_air_date" else "release_date", year) ?: return null
        return (0 until results.length()).mapNotNull { results.optJSONObject(it) }.firstOrNull { it.optInt("id") == id }?.let { listItem(it, tv) }
    }

    private fun listItem(o: JSONObject, tv: Boolean): TmdbListItem? {
        val id = o.optInt("id").takeIf { it > 0 } ?: return null
        val title = o.str(if (tv) "name" else "title") ?: return null
        val vote = o.optDouble("vote_average", 0.0)
        return TmdbListItem(
            id = id, tv = tv, title = title,
            original = o.str(if (tv) "original_name" else "original_title") ?: title,
            year = o.str(if (tv) "first_air_date" else "release_date")?.take(4),
            poster = o.str("poster_path")?.let { IMG + "w342" + it },
            backdrop = o.str("backdrop_path")?.let { IMG + "w780" + it },
            rating = if (vote > 0) "%.1f".format(vote) else null,
            genreIds = o.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).map { a.optInt(it) } }
                ?: o.optJSONArray("genres")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optInt("id") } }
                ?: emptyList(),
        )
    }

    /** Checks the key works. Returns an error message or null. */
    fun verify(): String? = try {
        val f = cache.fetch(url("/configuration"), "", 0, force = true, headers = headers)
        if (JSONObject(f.readText()).has("images")) null else "TMDB did not accept the key"
    } catch (e: IOException) {
        if (e.message?.contains("401") == true) "TMDB rejected the key" else (e.message ?: "TMDB unreachable")
    }

    fun movie(name: String, year: String?): TmdbInfo? {
        val title = cleanTitle(name)
        if (title.isBlank()) return null
        val params = mutableMapOf("query" to title, "include_adult" to "false")
        if (!year.isNullOrBlank()) params["year"] = year
        var results = get("/search/movie", params).optJSONArray("results") ?: JSONArray()
        if (results.length() == 0 && !year.isNullOrBlank()) {
            results = get("/search/movie", mapOf("query" to title, "include_adult" to "false")).optJSONArray("results") ?: JSONArray()
        }
        val id = pick(results, title, "title", "release_date", year) ?: return null
        val d = get("/movie/$id", mapOf("append_to_response" to "images,credits", "include_image_language" to "en,null"))
        return info(d, tv = false)
    }

    fun series(name: String, year: String?): TmdbInfo? {
        val title = cleanTitle(name)
        if (title.isBlank()) return null
        val params = mutableMapOf("query" to title, "include_adult" to "false")
        if (!year.isNullOrBlank()) params["first_air_date_year"] = year
        var results = get("/search/tv", params).optJSONArray("results") ?: JSONArray()
        if (results.length() == 0 && !year.isNullOrBlank()) {
            results = get("/search/tv", mapOf("query" to title, "include_adult" to "false")).optJSONArray("results") ?: JSONArray()
        }
        val id = pick(results, title, "name", "first_air_date", year) ?: return null
        val d = get("/tv/$id", mapOf("append_to_response" to "images,credits", "include_image_language" to "en,null"))
        return info(d, tv = true)
    }

    fun season(tvId: Int, season: Int): List<TmdbEpisode> {
        val d = get("/tv/$tvId/season/$season")
        val eps = d.optJSONArray("episodes") ?: return emptyList()
        return (0 until eps.length()).mapNotNull { i ->
            val e = eps.optJSONObject(i) ?: return@mapNotNull null
            TmdbEpisode(
                season = e.optInt("season_number", season),
                episode = e.optInt("episode_number"),
                name = e.str("name"),
                still = e.str("still_path")?.let { IMG + "w780" + it },
                overview = e.str("overview"),
                runtimeMins = e.optInt("runtime", 0).takeIf { it > 0 },
            )
        }
    }

    private fun info(d: JSONObject, tv: Boolean): TmdbInfo {
        val genres = d.optJSONArray("genres")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.str("name") } }.orEmpty()
        val credits = d.optJSONObject("credits")
        val cast = credits?.optJSONArray("cast")?.let { a -> (0 until minOf(5, a.length())).mapNotNull { a.optJSONObject(it)?.str("name") } }.orEmpty()
        val director = credits?.optJSONArray("crew")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("job") == "Director" }?.str("name")
        } ?: d.optJSONArray("created_by")?.optJSONObject(0)?.str("name")
        val runtime = if (tv) d.optJSONArray("episode_run_time")?.optInt(0, 0)?.takeIf { it > 0 } else d.optInt("runtime", 0).takeIf { it > 0 }
        val date = d.str(if (tv) "first_air_date" else "release_date")
        val vote = d.optDouble("vote_average", 0.0)
        return TmdbInfo(
            id = d.optInt("id"),
            tv = tv,
            title = d.str(if (tv) "name" else "title").orEmpty(),
            backdrop = d.str("backdrop_path")?.let { IMG + "w1280" + it },
            poster = d.str("poster_path")?.let { IMG + "w500" + it },
            logo = bestLogo(d.optJSONObject("images")?.optJSONArray("logos")),
            overview = d.str("overview"),
            year = date?.take(4),
            runtimeMins = runtime,
            genres = genres,
            rating = if (vote > 0) "%.1f".format(vote) else null,
            cast = cast,
            director = director,
            seasons = if (tv) d.optInt("number_of_seasons", 0).takeIf { it > 0 } else null,
        )
    }

    private fun bestLogo(logos: JSONArray?): String? {
        if (logos == null || logos.length() == 0) return null
        val all = (0 until logos.length()).mapNotNull { logos.optJSONObject(it) }
        val chosen = all.firstOrNull { it.optString("iso_639_1") == "en" && it.optString("file_path").endsWith(".png") }
            ?: all.firstOrNull { it.optString("iso_639_1") == "en" }
            ?: all.firstOrNull()
        return chosen?.str("file_path")?.let { IMG + "w500" + it }
    }

    companion object {
        private const val BASE = "https://api.themoviedb.org/3"
        private const val IMG = "https://image.tmdb.org/t/p/"
        private const val CACHE_MS = 14 * 24 * 60 * 60 * 1000L

        private val prefixRe = Regex("""^\s*(\[[^\]]*]|\|[^|]*\||[A-Z]{2,4}\s*[-:|•]\s+)\s*""")
        private val bracketRe = Regex("""[\[(][^\])]*[\])]""")
        private val qualityRe = Regex("""\b(4k|uhd|fhd|hd|sd|hevc|x26[45]|h\.?26[45]|1080p|720p|2160p|hdr|multi|sub|dub|vostfr|web-?dl|bluray|remux)\b""", RegexOption.IGNORE_CASE)
        private val episodeRe = Regex("""\s+[Ss]\d{1,2}\s*[Ee]\d{1,3}.*$""")

        private val programmeNoise = Regex("^\\s*(new|live|premiere|repeat|film|movie)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE)
        private val programmeTail = Regex("\\s*(\\((r|s|hd|new|\\d{4})\\)|\\[[^\\]]*]|[-:]\\s*(series|season|s)\\s*\\d+.*|\\s+s\\d+\\s*e\\d+.*|[-:]\\s*episode\\s*\\d+.*)\\s*$", RegexOption.IGNORE_CASE)

        /** Guide titles like "New: Hamza's Hidden Wild Isles (R) - Series 2" → "Hamza's Hidden Wild Isles". */
        fun programmeTitle(raw: String): String {
            var s = raw.trim()
            repeat(2) { s = programmeNoise.replace(s, "") }
            repeat(3) { s = programmeTail.replace(s, "") }
            return s.trim().trimEnd('.', '…').trim()
        }

        fun programmeKey(raw: String): String = ChannelMatcher.normalize(programmeTitle(raw))

        /** Provider names like "EN - The Batman (2022) [4K]" → "The Batman". */
        fun cleanTitle(name: String): String {
            var s = ChannelMatcher.displayTitle(name)
            repeat(2) { s = prefixRe.replace(s, "") }
            s = episodeRe.replace(s, "")
            s = bracketRe.replace(s, " ")
            s = qualityRe.replace(s, " ")
            s = s.replace(Regex("""\s+[-|:]\s*$"""), "")
            return s.replace(Regex("""\s+"""), " ").trim()
        }

        /** Best search hit: exact title (and year) first, then same year, then TMDB's top result. */
        internal fun pick(results: JSONArray, query: String, titleField: String, dateField: String, year: String?): Int? {
            if (results.length() == 0) return null
            val norm = ChannelMatcher.normalize(query)
            val list = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            fun sameTitle(o: JSONObject) = ChannelMatcher.normalize(o.optString(titleField)) == norm ||
                ChannelMatcher.normalize(o.optString("original_$titleField")) == norm
            fun sameYear(o: JSONObject) = year != null && o.optString(dateField).startsWith(year)
            val best = list.firstOrNull { sameTitle(it) && sameYear(it) }
                ?: list.firstOrNull { sameTitle(it) }
                ?: list.firstOrNull { sameYear(it) }
                ?: list.first()
            return best.optInt("id").takeIf { it > 0 }
        }
    }
}

data class PersonCredits(val name: String, val photo: String?, val credits: List<TmdbListItem>)

data class CollectionRef(val id: Int, val name: String, val poster: String?, val backdrop: String?)

data class CollectionInfo(
    val id: Int,
    val name: String,
    val overview: String?,
    val poster: String?,
    val backdrop: String?,
    val parts: List<TmdbListItem>,
    val popularity: Double,
)

private val KIDS_GB = setOf("U", "PG")
private const val WEEK = 7L * 24 * 60 * 60 * 1000
private const val MONTH = 30L * 24 * 60 * 60 * 1000

/** What the kids check learns about a title. */
data class KidsFacts(
    val safe: Boolean?,
    val genres: List<Int>,
    val popularity: Double,
    val collection: CollectionRef?,
    /** Age rating to show: UK (BBFC) if there is one, otherwise US. */
    val rating: String? = null,
) {
    /** Family or Kids genre (not just Animation, which includes grown-up cartoons). */
    val familyGenre: Boolean get() = 10751 in genres || 10762 in genres
}

/** One person in a film/episode's cast. */
data class CastMember(val id: Int, val name: String, val character: String?, val photo: String?)
