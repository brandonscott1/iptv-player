package com.bscott.glasstv.data

import org.xmlpull.v1.XmlPullParser
import java.util.Calendar
import java.util.TimeZone

object XmltvTime {
    /** Parses XMLTV times such as "20261216193000 +0000". Returns epoch millis. */
    fun parse(value: String?): Long? {
        val t = value?.trim() ?: return null
        if (t.length < 12) return null
        fun num(a: Int, b: Int): Int? = if (t.length >= b) t.substring(a, b).toIntOrNull() else null
        val y = num(0, 4) ?: return null
        val mo = num(4, 6) ?: return null
        val d = num(6, 8) ?: return null
        val h = num(8, 10) ?: return null
        val mi = num(10, 12) ?: return null
        val hasSeconds = t.length >= 14 && t[12].isDigit() && t[13].isDigit()
        val sec = if (hasSeconds) num(12, 14) ?: 0 else 0
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(y, mo - 1, d, h, mi, sec)
        var ms = cal.timeInMillis
        val rest = t.substring(if (hasSeconds) 14 else 12).trim()
        if (rest.length >= 5 && (rest[0] == '+' || rest[0] == '-')) {
            val oh = rest.substring(1, 3).toIntOrNull() ?: 0
            val om = rest.substring(3, 5).toIntOrNull() ?: 0
            val off = (oh * 60L + om) * 60_000L
            ms = if (rest[0] == '+') ms - off else ms + off
        }
        return ms
    }
}

class EpgData(
    /** EPG channel id (lower-case) → programmes sorted by start. */
    val programmes: Map<String, List<Programme>>,
    /** Normalised display name → EPG channel id (lower-case), for channels with no tvg-id. */
    val nameToId: Map<String, String>,
)

/**
 * Streaming XMLTV reader. Keeps only programmes inside [from, to] to limit memory
 * on the Fire TV Stick, and trims long descriptions.
 */
class XmltvParser(
    private val from: Long,
    private val to: Long,
    /** EPG ids (lower-case) of channels we have; null keeps everything. */
    wantedIds: Set<String>? = null,
    /** Normalised names of channels we have, to match channels without an EPG id. */
    private val wantedNames: Set<String>? = null,
) {
    // Grows as <channel> entries match our channel names (they come before <programme>s).
    private val wanted: MutableSet<String>? = wantedIds?.toHashSet()


    fun parse(
        parser: XmlPullParser, into: MutableMap<String, MutableList<Programme>>, names: MutableMap<String, String>,
        /** EPG channel id → its <icon src>, for channels we have. */
        icons: MutableMap<String, String>? = null,
        /** Called per entry; may throw to stop early. */
        check: () -> Unit = {},
    ) {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                check()
                when (parser.name) {
                    "channel" -> readChannel(parser, names, icons)
                    "programme" -> readProgramme(parser, into)
                }
            }
            event = parser.next()
        }
    }

    private fun readChannel(p: XmlPullParser, names: MutableMap<String, String>, icons: MutableMap<String, String>?) {
        val id = p.getAttributeValue(null, "id")?.trim()?.lowercase()
        val depth = p.depth
        var icon: String? = null
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT) return
            if (e == XmlPullParser.END_TAG && p.depth == depth) {
                if (icons != null && id != null && icon != null && (wanted == null || id in wanted!!)) icons.putIfAbsent(id, icon!!)
                return
            }
            if (e == XmlPullParser.START_TAG && p.name == "icon" && icon == null) {
                icon = p.getAttributeValue(null, "src")?.trim()?.takeIf { it.startsWith("http") }
            }
            if (e == XmlPullParser.START_TAG && p.name == "display-name" && id != null) {
                val text = safeText(p)
                if (!text.isNullOrBlank()) {
                    val norm = ChannelMatcher.normalize(text)
                    if (wantedNames == null || norm in wantedNames) {
                        names.putIfAbsent(norm, id)
                        wanted?.add(id)
                    }
                }
            }
        }
    }

    private val pool = HashMap<String, String>()
    private fun shared(s: String): String = pool.getOrPut(s) { s }

    private fun readProgramme(p: XmlPullParser, into: MutableMap<String, MutableList<Programme>>) {
        val start = XmltvTime.parse(p.getAttributeValue(null, "start"))
        val stop = XmltvTime.parse(p.getAttributeValue(null, "stop"))
        val channel = p.getAttributeValue(null, "channel")?.trim()?.lowercase()
        val keep = start != null && stop != null && channel != null && stop > from && start < to &&
            (wanted == null || channel in wanted)
        var title: String? = null
        var desc: String? = null
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT) break
            if (e == XmlPullParser.END_TAG && p.depth == depth) break
            if (keep && e == XmlPullParser.START_TAG) {
                when (p.name) {
                    "title" -> if (title == null) title = safeText(p)
                    "desc" -> if (desc == null) desc = safeText(p)?.let { if (it.length > 200) it.take(197) + "…" else it }
                }
            }
        }
        if (keep) {
            into.getOrPut(channel!!) { ArrayList() }
                // Same titles/descriptions repeat across channels and days: keep one copy of each.
                .add(Programme(start!!, stop!!, shared(title?.trim().orEmpty().ifEmpty { "Untitled" }), desc?.trim()?.let { shared(it) }))
        }
    }

    /** Reads element text, tolerating unexpected child tags. */
    private fun safeText(p: XmlPullParser): String? {
        val sb = StringBuilder()
        val depth = p.depth
        while (true) {
            val e = p.next()
            when (e) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> sb.append(p.text ?: "")
                XmlPullParser.END_TAG -> if (p.depth == depth) return sb.toString()
                XmlPullParser.END_DOCUMENT -> return sb.toString()
            }
        }
    }
}
