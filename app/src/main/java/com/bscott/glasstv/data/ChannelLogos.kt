package com.bscott.glasstv.data

import android.content.Context

/**
 * Clean channel logos from the open tv-logos collection (github.com/tv-logo/tv-logos,
 * free for personal use; logos are the broadcasters' trademarks). The UK and US file
 * lists ship with the app; images load from GitHub's raw file host when shown.
 * Logos there are designed for dark backgrounds, which suits the app.
 */
object ChannelLogos {
    private const val RAW = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/"
    private val countries = listOf("united-kingdom" to "uk", "united-states" to "us")

    /** Normalised channel key → logo URL. */
    @Volatile private var index: Map<String, String> = emptyMap()

    fun init(context: Context) {
        if (index.isNotEmpty()) return
        val map = HashMap<String, String>()
        val variants = HashMap<String, String>()
        for ((folder, suffix) in countries) {
            val names = runCatching { context.assets.open("tvlogos-$folder.txt").bufferedReader().readLines() }.getOrDefault(emptyList())
            for (file in names) {
                val base = file.removeSuffix(".png").removeSuffix("-$suffix")
                val url = RAW + folder + "/" + file
                val parts = base.split('-')
                val clean = parts.filterNot { it in variantWords || it.matches(Regex("\\d{4}")) }
                // Plain files win; "-hz", "-light", "-icon"… only fill gaps.
                if (clean.size == parts.size) map.putIfAbsent(key(base), url)
                else if (clean.isNotEmpty()) variants.putIfAbsent(clean.joinToString(""), url)
            }
        }
        for ((k, v) in variants) map.putIfAbsent(k, v)
        index = map
    }

    private val variantWords = setOf("hz", "light", "white", "icon", "square", "logo", "default", "dark", "alt", "vertical")
    private val quality = Regex("""\b(uhd|fhd|hd|sd|4k|8k|hevc|h26[45]|x26[45]|1080p?|720p?|2160p?|50fps|60fps|raw|backup|vip|multi|ppv|live|tv\s*hd)\b""")
    private val countryPrefix = Regex("""^(uk|gb|us|usa|en|eng|ie)\s*[:|\-▸•]\s*""")
    private val numberWords = mapOf("1" to "one", "2" to "two", "3" to "three", "4" to "four", "5" to "five")
    private val wordNumbers = numberWords.entries.associate { (k, v) -> v to k }

    private val countryWords = setOf("uk", "gb", "us", "usa", "eng", "ie")
    // Provider spellings → the collection's ("SKY SPORT MAIN EVENT" → sky sports main event).
    private val aliases = mapOf("sport" to "sports", "ent" to "entertainment", "intl" to "international", "doc" to "documentary")

    private fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    /** Logo URL for a provider channel name, or null when the collection has no match. */
    fun find(name: String): String? {
        val idx = index
        if (idx.isEmpty()) return null
        var s = ChannelMatcher.cleanLabel(name).lowercase()
        repeat(2) { s = countryPrefix.replace(s.trim(), "") }
        s = s.substringBefore(" / ").substringBefore("/")          // "BBC 3 / CBBC" → "BBC 3"
        s = s.replace(Regex("""[\[(][^\])]*[\])]"""), " ")
            .replace("&", " and ")
            .replace(Regex("""\+\s*1\b"""), " plus ")
            .replace("+", " plus ")
            .replace(quality, " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
        val words = s.split(' ').filter { it.isNotBlank() }.let { w -> if (w.size > 1 && w.last() in countryWords) w.dropLast(1) else w }
        if (words.isEmpty()) return null
        // Try the full name, then drop trailing words ("bbc one london" → "bbc one"), keeping two words at least.
        for (n in words.size downTo minOf(2, words.size)) {
            val w = words.take(n)
            val base = listOf(w, w.map { numberWords[it] ?: it }, w.map { wordNumbers[it] ?: it })
            for (variant in base + base.map { v -> v.map { aliases[it] ?: it } }) {
                idx[variant.joinToString("")]?.let { return it }
            }
        }
        return null
    }
}
