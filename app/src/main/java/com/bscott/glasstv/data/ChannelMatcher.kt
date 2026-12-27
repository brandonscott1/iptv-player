package com.bscott.glasstv.data

/**
 * Matches the same channel across providers so playback can fail over.
 *
 * Providers name channels differently ("UK: Sky Sports Main Event FHD" vs
 * "Sky Sports Main Event HD"), so the match key strips country prefixes,
 * quality tags and punctuation. EPG ids are used as a second way to match.
 */
object ChannelMatcher {

    private val prefixRe = Regex("""^\s*[a-z]{2,4}\s*[:|]\s*""")
    private val dashPrefixRe = Regex("""^\s*[a-z]{2,3}\s+-\s+""")
    private val bracketRe = Regex("""[\[(][^\])]*[\])]""")
    private val qualityRe = Regex(
        """\b(uhd|fhd|hd|sd|4k|8k|hevc|h\.?265|h\.?264|1080[pi]?|720p|2160p|50fps|60fps|hdr|raw|backup|vip|multi[- ]?audio|ᴴᴰ|ᵁᴴᴰ|ᶠᴴᴰ)\b"""
    )
    private val nonAlnumRe = Regex("""[^a-z0-9]+""")

    fun normalize(name: String): String {
        var s = name.lowercase()
        s = s.replace("&", " and ").replace("+", " plus ")
        s = prefixRe.replace(s, "")
        s = dashPrefixRe.replace(s, "")
        s = bracketRe.replace(s, " ")
        s = qualityRe.replace(s, " ")
        s = nonAlnumRe.replace(s, "")
        return s.ifEmpty { name.lowercase().trim() }
    }

    fun quality(name: String): String? {
        val n = name.lowercase()
        return when {
            Regex("""\b(4k|uhd|2160p)\b|ᵁᴴᴰ""").containsMatchIn(n) -> "4K"
            Regex("""\b(fhd|1080[pi]?)\b|ᶠᴴᴰ""").containsMatchIn(n) -> "FHD"
            Regex("""\bhd\b|ᴴᴰ|720p""").containsMatchIn(n) -> "HD"
            else -> null
        }
    }

    private val qualityRank = mapOf("4K" to 3, "FHD" to 2, "HD" to 1)

    // A provider tag in front of a film/series name: a language/region code, optionally with extra
    // parts ("EN", "EN-DO", "UK-4K", "EN_SUB", "MULTI"), in brackets/bars or followed by " - ", ":" or "|".
    private const val TAG = "(?:en|eng|uk|us|usa|gb|ie|ca|au|nz|fr|de|es|nl|pt|br|ar|tr|pl|ro|gr|ru|in|pk|se|no|dk|fi|exyu|latino|multi|vod|4k|uhd|fhd|hd)(?:[-_][a-z0-9]{1,5}){0,3}"
    private val vodPrefix = Regex("^\\s*(?:\\[$TAG]|\\|$TAG\\||\\($TAG\\)|$TAG(?:\\s+-\\s+|\\s*-\\s+|\\s*[:|▸•]\\s*))\\s*", RegexOption.IGNORE_CASE)

    /** Film/series names without a provider language tag: "EN - The Odyssey" → "The Odyssey". */
    fun cleanVodTitle(name: String): String {
        var s = name.trim()
        repeat(2) { s = vodPrefix.replace(s, "") }
        return s.trim().ifEmpty { name.trim() }
    }

    // Streaming-service tags providers put in front of titles: "P+ - Tulsa King", "D+ | Andor",
    // "NF: Wednesday", "AMZ - Reacher", "ATV+ - Severance".
    private const val SERVICE = "(?:[a-z]{1,4}\\+|nf|nflx|netflix|amz|amzn|amazon|prime|hbo|hbomax|max|atv|apple|appletv|dsnp|disney|pmtp|paramount|pcok|peacock|hulu|sky|now|bbc|itv|c4|ch4|stan|starz|showtime|sho|shwt|crav|britbox|mubi|bet\\+)"
    private val servicePrefix = Regex("^\\s*(?:\\[$SERVICE]|\\($SERVICE\\)|$SERVICE(?:\\s*[-:|▸•]\\s+|\\s+[-:|▸•]\\s*))\\s*", RegexOption.IGNORE_CASE)
    private val trailingYear = Regex("\\s*[\\(\\[]\\s*(?:19|20)\\d{2}\\s*[\\)\\]]\\s*$")
    private val trailingTag = Regex("\\s*[\\(\\[]\\s*(?:us|usa|uk|gb|au|ca|ie|nz|en|eng|multi|sub|subs|dub|4k|uhd|fhd|hd|sd)\\s*[\\)\\]]\\s*$", RegexOption.IGNORE_CASE)
    // Provider list tags ("TOP - Oppenheimer", "TOP 10: …", "NEW | …") and chart numbers ("33. Parasite").
    // Also with a language tag in front: "EN-TOP -", "UK|NEW:".
    private val listPrefix = Regex("^\\s*(?:[a-z]{2,3}\\s*[-:|]\\s*)?(?:top\\s*\\d{0,3}|new|hot|trending|latest|best)\\s*[-:|•]\\s*", RegexOption.IGNORE_CASE)
    /** Release-name junk after the title in dotted names ("…2011.1080p.BluRay.x264"). */
    private val releaseJunk = Regex("\\s(?:2160p|1080p|720p|480p|4k|uhd|bluray|blu ray|brrip|bdrip|web ?dl|webrip|web|hdrip|dvdrip|hdtv|x26[45]|h26[45]|hevc|10bit|hdr|remux|proper|repack|extended|unrated|imax)\\b.*$", RegexOption.IGNORE_CASE)
    private val bareYear = Regex("\\s(19[2-9]\\d|20[0-4]\\d)$")
    private val rankPrefix = Regex("^\\s*\\d{1,3}\\.\\s*(?=[^\\d\\s.])")
    private val DOTTED = Regex("[A-Za-z]\\.[A-Za-z]")
    private val trailingDashYear = Regex("\\s+-\\s*(?:19|20)\\d{2}\\s*$")

    /**
     * The title as people expect to read it: no language/region or streaming-service tag in front,
     * and no "(2022)", "(US)", "[4K]" on the end. "P+ - Tulsa King (2022) (US)" → "Tulsa King".
     * (Keys still use [cleanVodTitle], so progress and lists keep working.)
     */
    fun displayTitle(name: String): String {
        var s = name.trim()
        repeat(3) {
            s = vodPrefix.replace(s, "")
            s = servicePrefix.replace(s, "")
            s = listPrefix.replace(s, "")
            s = rankPrefix.replace(s, "")
        }
        // "Your.Name." → "Your Name" (dots used instead of spaces).
        if (' ' !in s && DOTTED.containsMatchIn(s)) {
            s = s.replace('.', ' ').replace('_', ' ').trim()
            val release = releaseJunk.containsMatchIn(s)
            s = releaseJunk.replace(s, "").trim()
            // A year left at the end of a dotted name is the release year ("…Part 2 2011",
            // "The Matrix 1999 1080p"), unless the title is short and plain enough for it to be
            // part of the name ("Blade Runner 2049").
            if (release || s.split(' ').size >= 4) s = bareYear.replace(s, "").trim()
        }
        repeat(4) {
            s = trailingTag.replace(s, "")
            s = trailingYear.replace(s, "")
            s = trailingDashYear.replace(s, "")
        }
        s = s.trim().trimEnd('-', '|', ':', '•').trim()
        s = unshout(s)
        return s.ifEmpty { name.trim() }
    }

    /**
     * Search folding, one character at a time: lower case, accents removed (é → e), anything that
     * isn't a letter or digit → space. A table for the Latin range, so searching 140,000 names
     * allocates nothing and needs no stored copies of them.
     */
    private val FOLD: CharArray = CharArray(0x250) { i ->
        val c = i.toChar()
        if (!c.isLetterOrDigit()) ' '
        else java.text.Normalizer.normalize(c.lowercaseChar().toString(), java.text.Normalizer.Form.NFD)
            .firstOrNull { it.isLetterOrDigit() } ?: ' '
    }

    private fun fold(c: Char): Char = when {
        c.code < FOLD.size -> FOLD[c.code]
        c.isLetterOrDigit() -> c.lowercaseChar()
        else -> ' '
    }

    /** Folds [s] into [buf] (spaces collapsed, trimmed); returns the length used. */
    private fun foldInto(s: String, buf: CharArray): Int {
        var n = 0
        var space = true
        for (ch in s) {
            if (n >= buf.size) break
            val f = fold(ch)
            if (f == ' ') { if (!space) { buf[n++] = ' '; space = true } }
            else { buf[n++] = f; space = false }
        }
        if (n > 0 && buf[n - 1] == ' ') n--
        return n
    }

    /** Name as search compares it: lower case, no accents, punctuation as spaces ("Spider-Man: Été" → "spider man ete"). */
    fun searchKey(name: String): String {
        val buf = CharArray(name.length)
        return String(buf, 0, foldInto(name, buf))
    }

    /**
     * Search ranking: exact name, then names starting with the words, then a word starting with
     * them, then anywhere; ties go to the more popular title (TMDB) and then the shorter name.
     * [q] must already be a [searchKey]. Returns indexes; stops early (empty) once [active] is false.
     */
    fun rankMatches(
        count: Int, nameAt: (Int) -> String, q: String, popularity: (Int) -> Double,
        limit: Int = 30, active: () -> Boolean = { true },
    ): List<Int> {
        if (q.isEmpty()) return emptyList()
        val buf = CharArray(256)
        val qc = q.toCharArray()
        val idx = ArrayList<Int>()
        val rank = ArrayList<Int>()
        val lens = ArrayList<Int>()
        for (i in 0 until count) {
            if (i and 2047 == 0 && !active()) return emptyList()
            val n = foldInto(nameAt(i), buf)
            val at = indexOf(buf, n, qc)
            if (at < 0) continue
            idx.add(i); lens.add(n)
            rank.add(when { n == qc.size -> 0; at == 0 -> 1; buf[at - 1] == ' ' -> 2; else -> 3 })
            if (idx.size >= 3_000) break
        }
        // Popularity looked up once per hit (not on every comparison while sorting).
        val pop = DoubleArray(idx.size) { popularity(idx[it]) }
        return idx.indices.sortedWith(
            compareBy<Int> { rank[it] }.thenByDescending { pop[it] }.thenBy { lens[it] },
        ).take(limit).map { idx[it] }
    }

    fun rankMatches(names: Array<String>, q: String, popularity: (Int) -> Double, limit: Int = 30): List<Int> =
        rankMatches(names.size, { names[it] }, q, popularity, limit)

    private fun indexOf(buf: CharArray, n: Int, q: CharArray): Int {
        val m = q.size
        if (m > n) return -1
        val first = q[0]
        var i = 0
        while (i <= n - m) {
            if (buf[i] == first) {
                var j = 1
                while (j < m && buf[i + j] == q[j]) j++
                if (j == m) return i
            }
            i++
        }
        return -1
    }

    /** Short all-caps words that are real acronyms and stay in capitals. */
    private val ACRONYMS = setOf(
        "NCIS", "CSI", "FBI", "CIA", "NYPD", "LAPD", "SVU", "USA", "UK", "US", "BBC", "ITV", "HBO", "MTV",
        "WWE", "UFC", "NFL", "NBA", "NHL", "MLB", "F1", "TV", "DC", "UFO", "SAS", "MI5", "MI6", "AI", "II",
        "III", "IV", "VI", "VII", "VIII", "IX", "XI", "XII", "XIII", "DNA", "SWAT", "JAG", "LA", "NY", "OK",
        "QI", "RV", "VIP", "BMX", "WWII", "WWI", "XL", "XXX", "UK's", "EP", "DIY",
    )
    private val SMALL = setOf("a", "an", "and", "at", "by", "for", "in", "of", "on", "or", "the", "to", "vs")

    /**
     * "YOU CAN SEE EVERYTHING" → "You Can See Everything": providers that shout their titles.
     * Only for titles written entirely in capitals; acronyms (NCIS, FBI) and roman numerals stay.
     */
    fun unshout(title: String): String {
        val letters = title.filter { it.isLetter() }
        if (letters.length < 4 || letters.any { it.isLowerCase() }) return title
        val words = title.split(' ')
        if (words.size == 1 && title.length <= 4) return title // "NCIS", "LOST"? keep short single words
        return words.mapIndexed { i, w ->
            val core = w.trim { !it.isLetterOrDigit() }
            when {
                core.isEmpty() -> w
                core in ACRONYMS || core.any { it.isDigit() } -> w
                i > 0 && core.lowercase() in SMALL -> w.lowercase()
                else -> {
                    // Capitalise after apostrophes/hyphens too ("SPIDER-MAN" → "Spider-Man", but "DON'T" → "Don't").
                    val lower = w.lowercase()
                    val sb = StringBuilder(lower)
                    var start = true
                    for (k in sb.indices) {
                        val c = sb[k]
                        if (c.isLetter()) { if (start) sb.setCharAt(k, c.uppercaseChar()); start = false }
                        else if (c == '-' || c == '.' || c == ':' || c == '(' || c == '/') start = true
                    }
                    sb.toString()
                }
            }
        }.joinToString(" ")
    }

    /** Removes provider prefixes like "UK: " so names look clean on screen. */
    fun displayName(name: String): String {
        var s = cleanLabel(name)
        // Drop provider prefixes such as "UK: ", "4K: ", "FHD | ".
        repeat(2) { s = s.replace(Regex("""^\s*([A-Za-z]{2,4}|[0-9][kK]|[0-9]{3,4}[pP])\s*[:|]\s*"""), "") }
        s = s.trim()
        return s.ifEmpty { name.trim() }
    }

    /**
     * Removes decorative characters providers put in names: superscript/small-cap
     * tags (ᵁᴴᴰ ³⁸⁴⁰ᴾ), stars and other symbols. "4K| RELAX ᵁᴴᴰ ✪" → "4K · RELAX".
     */
    fun cleanLabel(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw) {
            val t = Character.getType(ch)
            val decorative = t == Character.MODIFIER_LETTER.toInt() || t == Character.OTHER_SYMBOL.toInt() ||
                t == Character.MODIFIER_SYMBOL.toInt() || ch in '\u00B2'..'\u00B3' || ch == '\u00B9' ||
                ch in '\u2070'..'\u209F' || ch in '\u1D00'..'\u1DBF'
            if (!decorative) sb.append(ch)
        }
        return sb.toString()
            .replace(Regex("""\s*\|\s*"""), " · ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '·', '-', ':', '|')
            .ifEmpty { raw.trim() }
    }

    /**
     * @param providers in priority order: each provider's config and its channels.
     * @return the merged channel list, numbered by the highest-priority provider's order.
     */
    fun merge(providers: List<Pair<ProviderConfig, List<RawChannel>>>): List<Channel> {
        class Builder(
            val key: String,
            var name: String,
            var logo: String?,
            val group: String?,
            val number: Int?,
            val order: Int,
        ) {
            val epgIds = LinkedHashSet<String>()
            val sources = ArrayList<StreamSource>()
            val seenUrls = HashSet<String>()
            var quality: String? = null
            var catchup = false
        }

        val byKey = LinkedHashMap<String, Builder>()
        val byEpg = HashMap<String, Builder>()
        var order = 0

        for ((cfg, raws) in providers) {
            val ua = cfg.userAgent
            for (raw in raws) {
                val key = normalize(raw.name)
                val epgRaw = raw.epgId?.trim()?.takeIf { it.isNotEmpty() }
                val epg = epgRaw?.lowercase()
                val b = byKey[key]
                    ?: epg?.let { byEpg[it] }
                    ?: Builder(
                        key = key,
                        name = displayName(raw.name),
                        logo = raw.logo,
                        group = raw.group,
                        number = raw.number,
                        order = order++,
                    ).also { byKey[key] = it }
                if (epgRaw != null && epg != null) {
                    b.epgIds.add(epgRaw)
                    byEpg.putIfAbsent(epg, b)
                }
                if (b.logo.isNullOrBlank() && !raw.logo.isNullOrBlank()) b.logo = raw.logo
                val q = quality(raw.name)
                if (q != null && (qualityRank[q] ?: 0) > (b.quality?.let { qualityRank[it] } ?: 0)) b.quality = q
                if (raw.catchup) b.catchup = true
                if (b.seenUrls.add(raw.url)) {
                    b.sources.add(StreamSource(cfg.id, cfg.name, raw.url, ua))
                }
            }
        }

        // Numbering: keep provider numbers when the primary provider supplies unique ones.
        val list = byKey.values.sortedBy { it.order }
        val numbers = list.mapNotNull { it.number }
        val useProviderNumbers = numbers.size == list.size && numbers.toSet().size == numbers.size
        var next = if (useProviderNumbers) 0 else 1
        val used = HashSet<Int>()
        return list.map { b ->
            val n = if (useProviderNumbers && b.number != null) b.number else {
                var candidate = b.number?.takeIf { it > 0 && it !in used } ?: next
                while (candidate in used) candidate++
                candidate
            }
            used.add(n)
            if (!useProviderNumbers) next = maxOf(next, n + 1)
            Channel(
                key = b.key,
                number = n,
                name = b.name,
                logo = b.logo,
                group = b.group,
                epgIds = b.epgIds.toList(),
                sources = b.sources.toList(),
                quality = b.quality,
                catchup = b.catchup,
            )
        }.sortedBy { it.number }
    }

    /** Films: same title + year on two providers = one item with two sources. */
    fun vodKey(name: String, year: String?): String {
        val base = normalize(name.replace(Regex("""\(\d{4}\)"""), " "))
        return if (year.isNullOrBlank()) base else "$base-$year"
    }
}
