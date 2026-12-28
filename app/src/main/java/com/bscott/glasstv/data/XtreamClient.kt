package com.bscott.glasstv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** Xtream Codes "player_api.php" client. */
class XtreamClient(private val cfg: ProviderConfig, private val cache: DiskCache) {

    val base: String = normalizeBase(cfg.url)
    private val ua = cfg.userAgent
    private val user = cfg.username
    private val pass = cfg.password
    // Stream URLs put the login in the path: characters like # or ? would cut the URL short
    // (lists load because those use encoded query parameters, but nothing would play).
    private val userPath = pathSafe(user.trim())
    private val passPath = pathSafe(pass.trim())

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun api(action: String?, extra: String = ""): String =
        "$base/player_api.php?username=${enc(user.trim())}&password=${enc(pass.trim())}" +
            (action?.let { "&action=$it" } ?: "") + extra

    val xmltvUrl: String get() = "$base/xmltv.php?username=${enc(user)}&password=${enc(pass)}"

    /** Container actually used for live streams (may be switched to what the account allows). */
    var liveFormat: String = cfg.liveFormat.ifBlank { "ts" }

    fun liveUrl(streamId: String) = "$base/live/$userPath/$passPath/$streamId.$liveFormat"
    fun movieUrl(streamId: String, ext: String?) = "$base/movie/$userPath/$passPath/$streamId.${ext?.ifBlank { null } ?: "mp4"}"
    fun episodeUrl(id: String, ext: String?) = "$base/series/$userPath/$passPath/$id.${ext?.ifBlank { null } ?: "mp4"}"

    private fun source(url: String) = StreamSource(cfg.id, cfg.name, url, ua)

    /** A channel's next few programmes (titles are base64 in this API). */
    fun shortEpg(streamId: String): List<Programme> {
        val f = cache.fetch(api("get_short_epg", "&stream_id=$streamId&limit=8"), ua, 60 * 60 * 1000L)
        val json = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("epg_listings") ?: return emptyList()
        fun b64(s: String?): String? = s?.takeIf { it.isNotBlank() }?.let {
            runCatching { String(android.util.Base64.decode(it, android.util.Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault(it)
        }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val start = o.str("start_timestamp")?.toLongOrNull()?.times(1000) ?: return@mapNotNull null
            val end = o.str("stop_timestamp")?.toLongOrNull()?.times(1000) ?: return@mapNotNull null
            Programme(start, end, b64(o.str("title"))?.trim().orEmpty().ifEmpty { "Untitled" }, b64(o.str("description"))?.trim()?.take(280))
        }.sortedBy { it.start }
    }

    /** The provider's own account details: status, expiry, connections in use, allowed formats. */
    fun accountInfo(): AccountInfo? {
        val f = cache.fetch(api(null), ua, maxAgeMs = 0, force = true)
        val json = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return null
        val u = json.optJSONObject("user_info") ?: return null
        val formats = u.optJSONArray("allowed_output_formats")?.let { a -> (0 until a.length()).map { a.optString(it).lowercase() } }.orEmpty()
        return AccountInfo(
            status = u.str("status") ?: if (u.optInt("auth", 1) == 0) "Login rejected" else "Unknown",
            expires = u.str("exp_date")?.toLongOrNull()?.let { it * 1000 },
            activeConnections = u.str("active_cons")?.toIntOrNull(),
            maxConnections = u.str("max_connections")?.toIntOrNull(),
            formats = formats,
            streamBase = serverBase(json.optJSONObject("server_info")),
        )
    }

    /** "http://host:port" from the server_info block, or null. */
    fun serverBase(si: JSONObject?): String? {
        val host = si?.str("url")?.removePrefix("http://")?.removePrefix("https://")?.trimEnd('/') ?: return null
        val proto = si.str("server_protocol")?.lowercase()?.takeIf { it == "https" } ?: "http"
        val port = (if (proto == "https") si.str("https_port") else si.str("port"))?.takeIf { it.isNotBlank() && it != "0" }
        val defaultPort = if (proto == "https") "443" else "80"
        return "$proto://$host" + (if (port != null && port != defaultPort && !host.contains(':')) ":$port" else "")
    }

    /** Checks the login. Throws with a readable message if it fails. */
    fun verify() {
        val f = cache.fetch(api(null), ua, maxAgeMs = 0, force = true)
        val text = f.readText()
        val json = try { JSONObject(text) } catch (e: Exception) { throw IOException("Server did not return Xtream data") }
        val info = json.optJSONObject("user_info") ?: throw IOException("Server did not return Xtream data")
        if (info.optInt("auth", 1) == 0) throw IOException("Login rejected by ${cfg.name}")
        val status = info.optString("status", "Active")
        if (!status.equals("Active", ignoreCase = true)) throw IOException("${cfg.name} account is $status")
    }

    private fun categories(action: String, force: Boolean): Map<String, String> {
        val out = HashMap<String, String>()
        val f = cache.fetch(api(action), ua, CACHE_MS, force)
        f.inputStream().use { input ->
            JsonStream.forEachObject(input) { m ->
                val id = m["category_id"] ?: return@forEachObject
                out[id] = m["category_name"] ?: id
            }
        }
        return out
    }

    fun liveChannels(force: Boolean): List<RawChannel> {
        val cats = categories("get_live_categories", force)
        val out = ArrayList<RawChannel>()
        val f = cache.fetch(api("get_live_streams"), ua, CACHE_MS, force)
        f.inputStream().use { input ->
            JsonStream.forEachObject(input) { m ->
                val id = m["stream_id"] ?: return@forEachObject
                out.add(
                    RawChannel(
                        providerId = cfg.id,
                        name = m["name"]?.trim().orEmpty().ifEmpty { "Channel $id" },
                        logo = m["stream_icon"]?.takeIf { it.startsWith("http") },
                        group = m["category_id"]?.let { cats[it] },
                        epgId = m["epg_channel_id"]?.takeIf { it.isNotBlank() },
                        number = m["num"]?.toDoubleOrNull()?.toInt(),
                        url = liveUrl(id),
                        catchup = m["tv_archive"] == "1",
                    )
                )
            }
        }
        return out
    }

    /** One copy of each short repeated text (years, ratings, "HD · Netflix"…) instead of one per title. */
    private val texts = HashMap<String, String>()
    private fun shared(s: String): String = texts.getOrPut(s) { s }

    /** [reuse] may swap an item for an identical one already in memory (called as each is read). */
    fun movies(force: Boolean, reuse: (VodItem) -> VodItem = { it }): List<VodItem> {
        val cats = categories("get_vod_categories", force)
        val out = ArrayList<VodItem>()
        val f = cache.fetch(api("get_vod_streams"), ua, CACHE_MS, force)
        f.inputStream().use { input ->
            JsonStream.forEachObject(input) { m ->
                val id = m["stream_id"] ?: return@forEachObject
                val rawName = m["name"]?.trim().orEmpty()
                val year = m["year"]?.takeIf { it.length == 4 }
                    ?: Regex("""\((\d{4})\)""").find(rawName)?.groupValues?.get(1)
                out.add(reuse(
                    VodItem(
                        key = ChannelMatcher.vodKey(ChannelMatcher.cleanVodTitle(rawName), year),
                        providerId = cfg.id,
                        name = ChannelMatcher.displayTitle(rawName).ifEmpty { "Film $id" },
                        poster = m["stream_icon"]?.takeIf { it.startsWith("http") },
                        category = m["category_id"]?.let { cats[it] },
                        rating = m["rating"]?.takeIf { it.isNotBlank() && it != "0" }?.let(::shared),
                        year = year?.let(::shared),
                        added = m["added"]?.toLongOrNull() ?: 0L,
                        streamId = id,
                        sources = listOf(
                            source(movieUrl(id, m["container_extension"])).copy(
                                label = shared(versionLabel(rawName, m["category_id"]?.let { cats[it] })),
                                category = m["category_id"]?.let { cats[it] },
                            )
                        ),
                        tmdbId = (m["tmdb"] ?: m["tmdb_id"])?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                    )
                ))
            }
        }
        return out
    }

    fun series(force: Boolean, reuse: (SeriesItem) -> SeriesItem = { it }): List<SeriesItem> {
        val cats = categories("get_series_categories", force)
        val out = ArrayList<SeriesItem>()
        val f = cache.fetch(api("get_series"), ua, CACHE_MS, force)
        f.inputStream().use { input ->
            JsonStream.forEachObject(input) { m ->
                val id = m["series_id"] ?: return@forEachObject
                val name = m["name"]?.trim().orEmpty().ifEmpty { "Series $id" }
                val year = (m["releaseDate"] ?: m["release_date"] ?: m["year"])?.take(4)?.takeIf { it.all(Char::isDigit) && it.length == 4 }
                out.add(reuse(
                    SeriesItem(
                        key = "s:" + ChannelMatcher.normalize(ChannelMatcher.cleanVodTitle(name).replace(Regex("""\(\d{4}\)"""), "")),
                        providerId = cfg.id,
                        name = ChannelMatcher.displayTitle(name),
                        cover = m["cover"]?.takeIf { it.startsWith("http") },
                        backdrop = m["backdrop_path"]?.takeIf { it.startsWith("http") },
                        plot = m["plot"]?.takeIf { it.isNotBlank() },
                        genre = m["genre"]?.takeIf { it.isNotBlank() }?.let(::shared),
                        year = year?.let(::shared),
                        rating = m["rating"]?.takeIf { it.isNotBlank() && it != "0" }?.let(::shared),
                        category = m["category_id"]?.let { cats[it] },
                        added = m["last_modified"]?.toLongOrNull() ?: 0L,
                        seriesId = id,
                        tmdbId = (m["tmdb"] ?: m["tmdb_id"])?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                        versions = listOf(SeriesVersion(cfg.id, id, m["category_id"]?.let { cats[it] }, shared(versionLabel(name, m["category_id"]?.let { cats[it] })))),
                    )
                ))
            }
        }
        return out
    }

    fun movieDetail(item: VodItem): MovieDetail {
        val id = item.streamId ?: return MovieDetail(item, null, null, item.year, null, null, null, null)
        val f = cache.fetch(api("get_vod_info", "&vod_id=$id"), ua, CACHE_MS)
        val json = JSONObject(f.readText())
        val info = json.optJSONObject("info") ?: JSONObject()
        return MovieDetail(
            item = item,
            plot = info.str("plot") ?: info.str("description"),
            genre = info.str("genre"),
            year = item.year ?: info.str("releasedate")?.take(4),
            durationSecs = info.optInt("duration_secs", 0).takeIf { it > 0 },
            backdrop = info.firstUrl("backdrop_path") ?: info.str("movie_image"),
            cast = info.str("cast") ?: info.str("actors"),
            director = info.str("director"),
        )
    }

    fun seriesDetail(item: SeriesItem): SeriesDetail {
        val id = item.seriesId ?: return SeriesDetail(item, item.plot, item.genre, item.year, item.backdrop, emptyMap())
        val url = api("get_series_info", "&series_id=$id")
        val detail = parseSeries(item, JSONObject(cache.fetch(url, ua, 6 * HOUR).readText()))
        // An episode is missing: ask again sooner than usual, in case it's been added since.
        if (detail.gaps.isEmpty() || cache.isFresh(url, HOUR / 2)) return detail
        return runCatching { parseSeries(item, JSONObject(cache.fetch(url, ua, HOUR / 2).readText())) }.getOrDefault(detail)
    }

    internal fun parseSeries(item: SeriesItem, json: JSONObject): SeriesDetail {
        val info = json.optJSONObject("info") ?: JSONObject()
        val raw = ArrayList<JSONObject>()
        val listed = ArrayList<ListedEpisode>()
        var unplayable = 0

        fun add(o: JSONObject, group: Int?) {
            if (o.str("id") == null) { unplayable++; return }
            raw.add(o)
            listed.add(ListedEpisode(group, o.optInt("season", 0).takeIf { it > 0 }, o.optInt("episode_num", 0).takeIf { it > 0 }, o.str("title")))
        }

        when (val eps = json.opt("episodes")) {
            is JSONObject -> eps.keys().forEach { k ->
                val arr = eps.optJSONArray(k) ?: return@forEach
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it, k.toIntOrNull()) }
            }
            is JSONArray -> for (i in 0 until eps.length()) {
                when (val el = eps.opt(i)) {
                    is JSONArray -> for (j in 0 until el.length()) el.optJSONObject(j)?.let { add(it, i + 1) }
                    is JSONObject -> add(el, null)
                }
            }
        }

        val placed = placeEpisodes(listed)
        val seasons = sortedMapOf<Int, MutableList<Episode>>()
        raw.forEachIndexed { i, o ->
            val (season, num) = placed[i]
            val ei = o.optJSONObject("info") ?: JSONObject()
            seasons.getOrPut(season) { ArrayList() }.add(
                Episode(
                    key = "${item.key}:$season:$num",
                    season = season,
                    episode = num,
                    title = cleanEpisodeTitle(o.str("title"), item.name, num),
                    durationSecs = ei.optInt("duration_secs", 0).takeIf { it > 0 },
                    image = ei.str("movie_image")?.takeIf { it.startsWith("http") },
                    plot = ei.str("plot"),
                    source = source(episodeUrl(o.str("id").orEmpty(), o.str("container_extension"))),
                )
            )
        }
        seasons.values.forEach { list -> list.sortBy { it.episode } }
        val gaps = episodeGaps(listed, placed)
        noteGaps(item, gaps, listed, placed, unplayable)
        return SeriesDetail(
            item = item,
            plot = info.str("plot") ?: item.plot,
            genre = info.str("genre") ?: item.genre,
            year = item.year ?: (info.str("releaseDate") ?: info.str("release_date"))?.take(4),
            backdrop = info.firstUrl("backdrop_path") ?: item.backdrop ?: info.str("cover"),
            seasons = seasons,
            gaps = gaps,
        )
    }

    /** Puts a missing episode in Diagnostics, with the provider's own titles either side of it. */
    private fun noteGaps(item: SeriesItem, gaps: Map<Int, List<Int>>, listed: List<ListedEpisode>, placed: List<Pair<Int, Int>>, unplayable: Int) {
        for ((season, missing) in gaps) {
            if (!notedGaps.add("${item.key}:${item.seriesId}:$season:$missing")) continue
            val here = listed.indices.filter { placed[it].first == season }
            fun title(i: Int?) = i?.let { "\"${listed[it].title.orEmpty().take(70)}\"" } ?: "nothing"
            val before = here.filter { placed[it].second < missing.first() }.maxByOrNull { placed[it].second }
            val after = here.filter { placed[it].second > missing.first() }.minByOrNull { placed[it].second }
            Diag.log(
                "Series",
                "${item.name.take(60)} season $season: the provider sent ${here.size} episodes, none numbered ${missing.take(6).joinToString()}. " +
                    "Before it: ${title(before)}. After it: ${title(after)}." +
                    if (unplayable > 0) " $unplayable more came without a link." else "",
            )
        }
    }

    companion object {
        private val notedGaps: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
        const val HOUR = 60 * 60 * 1000L
        const val CACHE_MS = 12 * HOUR

        /** Server, login and stream id of an Xtream-style live URL (…/live/u/p/123.ts or …/u/p/123). */
        data class LiveParts(val base: String, val user: String, val pass: String, val streamId: String)

        private val LIVE_URL = Regex("^(https?://[^/]+(?:/[^/]+)*?)/live/([^/]+)/([^/]+)/(\\d+)(?:\\.[A-Za-z0-9]+)?$")
        private val SHORT_LIVE_URL = Regex("^(https?://[^/]+)/([^/]+)/([^/]+)/(\\d+)(?:\\.(?:ts|m3u8))?$")

        fun liveParts(url: String): LiveParts? {
            val m = LIVE_URL.find(url) ?: SHORT_LIVE_URL.find(url) ?: return null
            val (b, u, p, id) = m.destructured
            return LiveParts(b, u, p, id)
        }

        /**
         * Catch-up ("timeshift") address for a past programme: the start is written in the
         * provider's own time zone (server_info.timezone), as Xtream servers expect.
         */
        fun timeshiftUrl(parts: LiveParts, startMs: Long, minutes: Int, zone: java.util.TimeZone): String {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).apply { timeZone = zone }
            return "${parts.base}/timeshift/${parts.user}/${parts.pass}/$minutes/${f.format(java.util.Date(startMs))}/${parts.streamId}.ts"
        }

        fun pathSafe(s: String): String = s
            .replace("%", "%25").replace("#", "%23").replace("?", "%3F")
            .replace("/", "%2F").replace(" ", "%20")

        fun normalizeBase(input: String): String {
            var s = input.trim()
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            s = s.substringBefore("/player_api.php").substringBefore("/get.php").substringBefore("/xmltv.php")
            return s.trimEnd('/')
        }

        private fun cleanEpisodeTitle(raw: String?, show: String, num: Int): String {
            var t = raw?.trim().orEmpty()
            // Many panels use "Show Name - S01E02 - Title"
            t = t.replace(Regex("""^.*?[Ss]\d{1,2}\s*[Ee]\d{1,3}\s*[-:.]?\s*"""), "")
            if (t.startsWith(show, ignoreCase = true)) t = t.substring(show.length).trim(' ', '-', ':')
            return t.ifBlank { "Episode $num" }
        }
    }
}

/** org.json returns "null" for JSON nulls with optString; this returns real nulls. */
internal fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)
    if (v is JSONArray || v is JSONObject) return null
    return v?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}

internal fun JSONObject.firstUrl(key: String): String? {
    val v = opt(key)
    return when (v) {
        is JSONArray -> (0 until v.length()).map { v.optString(it) }.firstOrNull { it.startsWith("http") }
        is String -> v.takeIf { it.startsWith("http") }
        else -> null
    }
}
