package com.bscott.glasstv.data

import org.json.JSONArray
import java.io.IOException

/** One subtitle line on screen from [startMs] to [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** A subtitle file found online. */
data class OnlineSub(
    val url: String,
    val language: String,
    val release: String?,
    val source: String?,
    val hearingImpaired: Boolean,
    val downloads: Int,
) {
    val label: String get() = listOfNotNull(release?.takeIf { it.isNotBlank() }?.take(60) ?: "Subtitles", if (hearingImpaired) "SDH" else null, source).joinToString(" · ")
}

/** SRT / WebVTT → cues (formatting tags removed). */
object SubtitleParser {
    private val TIME = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""")
    private val SHORT_TIME = Regex("""(\d{2}):(\d{2})[.](\d{3})\s*-->\s*(\d{2}):(\d{2})[.](\d{3})""")
    private val TAGS = Regex("""<[^>]+>|\{\\[^}]*\}""")

    fun parse(raw: String): List<Cue> {
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val out = ArrayList<Cue>()
        for (block in text.split(Regex("\n{2,}"))) {
            val lines = block.trim('\n').split('\n')
            val i = lines.indexOfFirst { "-->" in it }
            if (i < 0) continue
            val (start, end) = times(lines[i]) ?: continue
            val body = lines.drop(i + 1).joinToString("\n") { it.replace(TAGS, "").trim() }.trim()
            if (body.isNotEmpty() && end > start) out.add(Cue(start, end, body))
        }
        out.sortBy { it.startMs }
        return out
    }

    private fun ms(h: String, m: String, s: String, f: String): Long =
        ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()

    private fun times(line: String): Pair<Long, Long>? {
        TIME.find(line)?.destructured?.let { (h1, m1, s1, f1, h2, m2, s2, f2) -> return ms(h1, m1, s1, f1) to ms(h2, m2, s2, f2) }
        SHORT_TIME.find(line)?.destructured?.let { (m1, s1, f1, m2, s2, f2) -> return ms("0", m1, s1, f1) to ms("0", m2, s2, f2) }
        return null
    }

    /** The cue showing at [positionMs], or null. Cues are sorted by start. */
    fun at(cues: List<Cue>, positionMs: Long): Cue? {
        var lo = 0
        var hi = cues.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        // Overlapping cues: look back a little for one still on screen.
        var i = found
        while (i >= 0 && i > found - 4) {
            if (cues[i].endMs > positionMs) return cues[i]
            i--
        }
        return null
    }

    /** Text bytes → string: UTF-8, or Windows-1252 when the file isn't valid UTF-8. */
    fun decode(bytes: ByteArray): String {
        val utf = String(bytes, Charsets.UTF_8)
        return if (utf.contains('\uFFFD')) String(bytes, charset("windows-1252")) else utf
    }
}

/** Wyzie Subs (sub.wyzie.io): searches several subtitle sites at once by IMDb/TMDB id. */
class WyzieClient(private val cache: DiskCache) {
    fun search(key: String, id: String, season: Int?, episode: Int?, language: String): List<OnlineSub> {
        val url = buildString {
            append("https://sub.wyzie.io/search?id=").append(id)
            if (season != null && episode != null) append("&season=").append(season).append("&episode=").append(episode)
            append("&language=").append(language)
            append("&format=srt&source=all&machine=exclude&key=").append(java.net.URLEncoder.encode(key.trim(), "UTF-8"))
        }
        val text = try {
            cache.fetch(url, UA, DAY).readText()
        } catch (e: IOException) {
            val m = e.message.orEmpty()
            throw IOException(
                when {
                    "HTTP 401" in m || "HTTP 403" in m -> "Wyzie key not accepted – check it in Settings"
                    "HTTP 429" in m -> "Daily Wyzie limit reached – try again tomorrow"
                    "HTTP 404" in m -> "No subtitles found"
                    else -> "Couldn't reach Wyzie Subs"
                }
            )
        }
        val a = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val u = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            OnlineSub(
                url = u,
                language = o.optString("language"),
                release = o.optString("release").ifBlank { o.optString("fileName") }.ifBlank { null },
                source = o.optString("source").ifBlank { null },
                hearingImpaired = o.optBoolean("isHearingImpaired"),
                downloads = o.optInt("downloadCount"),
            )
        }
    }

    fun download(url: String): List<Cue> {
        val f = cache.fetch(url, UA, 30 * DAY)
        return SubtitleParser.parse(SubtitleParser.decode(f.readBytes()))
    }

    companion object {
        private const val UA = "Halo/1.0"
        private const val DAY = 24L * 60 * 60 * 1000
    }
}
