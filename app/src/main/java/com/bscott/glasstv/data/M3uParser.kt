package com.bscott.glasstv.data

import java.io.BufferedReader

/**
 * Streaming M3U / M3U8 playlist parser. Splits entries into live channels,
 * films and series episodes using the URL shape (/movie/, /series/) and
 * SxxEyy patterns in names.
 */
object M3uParser {

    data class Result(
        val epgUrl: String?,
        val channels: List<RawChannel>,
        val movies: List<VodItem>,
        val series: List<SeriesItem>,
    )

    private val attrRe = Regex("""([A-Za-z0-9_-]+)="([^"]*)"""")
    private val seRe = Regex("""^(.*?)[\s._\-]*[Ss](\d{1,2})\s*[Ee](\d{1,3})\b""")
    private val yearRe = Regex("""\((\d{4})\)|\b(19\d{2}|20\d{2})\s*$""")
    private val vodExtRe = Regex("""\.(mp4|mkv|avi|mov|m4v|wmv|flv)(\?.*)?$""", RegexOption.IGNORE_CASE)

    fun parse(reader: BufferedReader, cfg: ProviderConfig): Result {
        var epgUrl: String? = null
        val channels = ArrayList<RawChannel>()
        val movies = ArrayList<VodItem>()
        val episodesByShow = LinkedHashMap<String, MutableList<Pair<Episode, Map<String, String>>>>()
        val showNames = HashMap<String, String>()

        var attrs: Map<String, String>? = null
        var name = ""
        var extGroup: String? = null
        var index = 0

        while (true) {
            val rawLine = reader.readLine() ?: break
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U") -> {
                    val a = parseAttrs(line)
                    epgUrl = (a["url-tvg"] ?: a["x-tvg-url"])
                        ?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                }
                line.startsWith("#EXTINF") -> {
                    val (a, n) = parseExtInf(line)
                    attrs = a
                    name = n
                }
                line.startsWith("#EXTGRP:") -> extGroup = line.substringAfter(':').trim()
                line.startsWith("#") -> Unit
                else -> {
                    val a = attrs ?: emptyMap()
                    val url = line
                    val title = name.ifBlank { a["tvg-name"] ?: "Channel ${index + 1}" }
                    val group = a["group-title"]?.takeIf { it.isNotBlank() } ?: extGroup
                    val logo = a["tvg-logo"]?.takeIf { it.isNotBlank() }
                    val lower = url.lowercase()
                    val se = seRe.find(title)
                    val src = StreamSource(cfg.id, cfg.name, url, cfg.userAgent)
                    when {
                        lower.contains("/series/") || (se != null && vodExtRe.containsMatchIn(lower)) -> {
                            val show = se?.groupValues?.get(1)?.trim()?.trimEnd('-', '.', '_')?.ifBlank { null }
                                ?: group ?: title
                            val season = se?.groupValues?.get(2)?.toIntOrNull() ?: 1
                            val ep = se?.groupValues?.get(3)?.toIntOrNull()
                                ?: ((episodesByShow[ChannelMatcher.normalize(show)]?.size ?: 0) + 1)
                            val showKey = ChannelMatcher.normalize(show)
                            showNames.putIfAbsent(showKey, show)
                            val episode = Episode(
                                key = "${cfg.id}:e:$showKey:$season:$ep",
                                season = season,
                                episode = ep,
                                title = title.substringAfter(se?.value ?: "", title).trim(' ', '-', '.', '_').ifBlank { "Episode $ep" },
                                durationSecs = a["tvg-duration"]?.toIntOrNull(),
                                image = logo,
                                plot = null,
                                source = src,
                            )
                            episodesByShow.getOrPut(showKey) { ArrayList() }
                                .add(episode to mapOf("group" to (group ?: ""), "logo" to (logo ?: "")))
                        }
                        lower.contains("/movie/") || vodExtRe.containsMatchIn(lower) -> {
                            val ym = yearRe.find(title)
                            val year = ym?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
                            movies.add(
                                VodItem(
                                    key = ChannelMatcher.vodKey(ChannelMatcher.cleanVodTitle(title), year),
                                    providerId = cfg.id,
                                    name = ChannelMatcher.cleanVodTitle(title.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()),
                                    poster = logo,
                                    category = group,
                                    rating = null,
                                    year = year,
                                    added = 0L,
                                    streamId = null,
                                    sources = listOf(src.copy(label = versionLabel(title, group), category = group)),
                                )
                            )
                        }
                        else -> channels.add(
                            RawChannel(
                                providerId = cfg.id,
                                name = title,
                                logo = logo,
                                group = group,
                                epgId = a["tvg-id"]?.takeIf { it.isNotBlank() },
                                number = (a["tvg-chno"] ?: a["channel-number"])?.toIntOrNull(),
                                url = url,
                                catchup = a.containsKey("catchup") || a.containsKey("tvg-rec") || a.containsKey("timeshift"),
                            )
                        )
                    }
                    index++
                    attrs = null
                    name = ""
                    extGroup = null
                }
            }
        }

        val series = episodesByShow.map { (showKey, eps) ->
            val first = eps.first().second
            SeriesItem(
                key = "s:$showKey",
                providerId = cfg.id,
                name = ChannelMatcher.cleanVodTitle(showNames[showKey] ?: showKey),
                cover = eps.firstNotNullOfOrNull { it.second["logo"]?.ifBlank { null } },
                backdrop = null,
                plot = null,
                genre = null,
                year = null,
                rating = null,
                category = first["group"]?.ifBlank { null },
                added = 0L,
                seriesId = null,
                m3uEpisodes = eps.map { it.first }.sortedWith(compareBy({ it.season }, { it.episode })),
            )
        }
        return Result(epgUrl, channels, movies, series)
    }

    fun parseAttrs(line: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (m in attrRe.findAll(line)) out[m.groupValues[1].lowercase()] = m.groupValues[2]
        return out
    }

    /** Splits `#EXTINF:-1 a="b, c",Name` at the first comma outside quotes. */
    fun parseExtInf(line: String): Pair<Map<String, String>, String> {
        var inQuotes = false
        var split = -1
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') inQuotes = !inQuotes
            else if (c == ',' && !inQuotes) { split = i; break }
        }
        val head = if (split >= 0) line.substring(0, split) else line
        val title = if (split >= 0) line.substring(split + 1).trim() else ""
        return parseAttrs(head) to title
    }
}
