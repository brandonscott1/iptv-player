package com.bscott.glasstv.data

import org.json.JSONArray
import java.io.IOException

/**
 * One subtitle on screen from [startMs] to [endMs]. [text] keeps <i>…</i> for italics (off-screen
 * voices, as Netflix shows them); [top] is for lines the file places at the top ({\an8}).
 */
data class Cue(val startMs: Long, val endMs: Long, val text: String, val top: Boolean = false)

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
    /** "Forced" files only carry foreign-language lines and signs. */
    val forced: Boolean get() = release?.contains(FORCED) == true
    private companion object { val FORCED = Regex("(?i)\\b(forced|foreign[ ._-]?parts?)\\b") }
}

/** SRT / WebVTT → cues. Tolerant of the usual mess: missing blank lines, stray spaces, odd encodings. */
object SubtitleParser {
    private val TIME = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})""")
    private val SHORT_TIME = Regex("""^\s*(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2})[.,](\d{1,3})""")
    private val ASS_TAGS = Regex("""\{\\?[^}]*\}""")
    private val TOP = Regex("""\{\\an[789]\}""")
    private val ITALIC_OPEN = Regex("(?i)<i>")
    private val ITALIC_CLOSE = Regex("(?i)</i>")
    private val OTHER_TAGS = Regex("""<(?!/?i>)[^>]*>""")

    fun parse(raw: String): List<Cue> {
        val lines = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<Cue>(lines.size / 4)
        var start = -1L
        var end = -1L
        val buf = StringBuilder()
        fun flush() {
            if (start >= 0 && end > start) {
                val top = TOP.containsMatchIn(buf)
                val body = clean(buf.toString())
                if (body.isNotBlank()) out.add(Cue(start, end, body, top))
            }
            start = -1; end = -1; buf.setLength(0)
        }
        for (i in lines.indices) {
            val line = lines[i]
            val t = times(line)
            if (t != null) { flush(); start = t.first; end = t.second; continue }
            if (start < 0) continue
            if (line.isBlank()) { flush(); continue }
            // The next cue's number with no blank line before it.
            if (line.trim().all { it.isDigit() } && i + 1 < lines.size && times(lines[i + 1]) != null) continue
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line.trim())
        }
        flush()
        out.sortBy { it.startMs }
        return out
    }

    private fun clean(s: String): String = s
        .replace(ASS_TAGS, "")
        .replace(ITALIC_OPEN, "<i>").replace(ITALIC_CLOSE, "</i>")
        .replace(OTHER_TAGS, "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .lines().map { it.trim() }.filter { it.isNotEmpty() && it != "<i></i>" }.joinToString("\n")
        .trim()

    private fun ms(h: String, m: String, s: String, f: String): Long =
        ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()

    private fun times(line: String): Pair<Long, Long>? {
        if ("-->" !in line) return null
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
        var i = found
        while (i >= 0 && i > found - 6) {
            if (cues[i].endMs > positionMs) return cues[i]
            i--
        }
        return null
    }

    /** True when a file only covers part of the dialogue (forced/foreign-only subtitles). */
    fun looksPartial(cues: List<Cue>, durationMs: Long): Boolean {
        if (durationMs < 20 * 60_000L) return cues.size < 10
        // Half of a film once split over two discs ("CD1", "CD2").
        if (cues.maxOfOrNull { it.endMs } ?: 0L < durationMs * 0.6) return true
        val perMinute = cues.size / (durationMs / 60_000.0)
        return perMinute < 2.0
    }

    /** Text bytes → string, honouring UTF-8/UTF-16 byte-order marks; Windows-1252 if not valid UTF-8. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            // UTF-16 without a BOM: every other byte is zero.
            val sample = bytes.take(400)
            val zerosOdd = sample.filterIndexed { i, b -> i % 2 == 1 && b.toInt() == 0 }.size
            val zerosEven = sample.filterIndexed { i, b -> i % 2 == 0 && b.toInt() == 0 }.size
            if (zerosOdd > sample.size / 4) return String(bytes, Charsets.UTF_16LE)
            if (zerosEven > sample.size / 4) return String(bytes, Charsets.UTF_16BE)
        }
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
        // A subtitle file is a few hundred KB at most; refuse anything huge rather than run out of memory.
        if (f.length() > 8L * 1024 * 1024) { f.delete(); throw java.io.IOException("Subtitle file is too big") }
        return SubtitleParser.parse(SubtitleParser.decode(f.readBytes()))
    }

    companion object {
        private const val UA = "Halo/1.0"
        private const val DAY = 24L * 60 * 60 * 1000
    }
}
