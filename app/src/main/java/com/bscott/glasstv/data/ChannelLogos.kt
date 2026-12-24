package com.bscott.glasstv.data

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Clean channel logos from the open tv-logos collection (github.com/tv-logo/tv-logos,
 * free for personal use; logos are the broadcasters' trademarks). An index of ~9,000 logos
 * across 50+ countries ships with the app (assets/tvlogos-index.tsv, built by
 * scripts/make_logo_index.py); images load from GitHub's raw file host when shown.
 *
 * Matching uses the channel's country when its name or group says it ("DE: ARD",
 * group "Germany"), so "Sport 1" finds the German logo, not the Czech one. Channels with no
 * stated country look in the UK, US, Ireland and the international folders.
 * When the collection has nothing, the TV guide's own channel icon is used (see [epgIcons]).
 */
object ChannelLogos {
    private const val RAW = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/"

    /** country folder → (key → path). Plain logos beat variants (HD, light, icon…). */
    @Volatile private var index: Map<String, Map<String, String>> = emptyMap()

    /** Channel key → icon from the TV guide, for channels the collection doesn't cover. */
    val epgIcons = ConcurrentHashMap<String, String>()

    @Synchronized
    fun init(context: Context) {
        if (index.isNotEmpty()) return
        val plain = HashMap<String, HashMap<String, String>>()
        val variants = HashMap<String, HashMap<String, String>>()
        runCatching {
            context.assets.open("tvlogos-index.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val f = line.split('\t')
                    if (f.size < 4) continue
                    val target = if (f[3] == "1") plain else variants
                    target.getOrPut(f[0]) { HashMap() }.putIfAbsent(f[1], f[2])
                }
            }
        }
        for ((country, m) in variants) {
            val p = plain.getOrPut(country) { HashMap() }
            for ((k, v) in m) p.putIfAbsent(k, v)
        }
        index = plain
    }

    /** What to search when a channel doesn't say its country (UK first: Halo's home market). */
    private val DEFAULT = listOf("united-kingdom", "united-states", "ireland", "international", "world-europe")
    /** Searched after a stated country's own folder. */
    private val FALLBACK = listOf("international", "world-europe", "world-middle-east", "world-latin-america", "world-asia", "world-africa")

    /** Two/three-letter tags providers put before names or in groups → collection folders. */
    private val CODES: Map<String, List<String>> = mapOf(
        "uk" to listOf("united-kingdom"), "gb" to listOf("united-kingdom"), "eng" to listOf("united-kingdom"),
        "us" to listOf("united-states"), "usa" to listOf("united-states"),
        "ie" to listOf("ireland"), "irl" to listOf("ireland"),
        "de" to listOf("germany", "austria", "switzerland"), "ger" to listOf("germany"), "deu" to listOf("germany"),
        "at" to listOf("austria", "germany"), "aut" to listOf("austria"), "ch" to listOf("switzerland", "germany"),
        "it" to listOf("italy"), "ita" to listOf("italy"),
        "fr" to listOf("france", "belgium", "switzerland"), "fra" to listOf("france"),
        "es" to listOf("spain"), "esp" to listOf("spain"), "spa" to listOf("spain"),
        "pt" to listOf("portugal"), "por" to listOf("portugal"), "br" to listOf("brazil"), "bra" to listOf("brazil"),
        "nl" to listOf("netherlands", "belgium"), "ned" to listOf("netherlands"), "be" to listOf("belgium", "netherlands", "france"),
        "pl" to listOf("poland"), "pol" to listOf("poland"),
        "tr" to listOf("turkey"), "tur" to listOf("turkey"),
        "in" to listOf("india"), "ind" to listOf("india"),
        "au" to listOf("australia"), "aus" to listOf("australia"), "nz" to listOf("new-zealand"),
        "ca" to listOf("canada", "united-states"), "can" to listOf("canada"),
        "se" to listOf("nordic"), "swe" to listOf("nordic"), "no" to listOf("nordic"), "nor" to listOf("nordic"),
        "dk" to listOf("nordic"), "den" to listOf("nordic"), "fi" to listOf("nordic"), "fin" to listOf("nordic"),
        "nordic" to listOf("nordic"), "scandi" to listOf("nordic"),
        "rs" to listOf("serbia"), "srb" to listOf("serbia"), "hr" to listOf("croatia"), "cro" to listOf("croatia"),
        "ex-yu" to listOf("serbia", "croatia"), "exyu" to listOf("serbia", "croatia"),
        "ro" to listOf("romania"), "rom" to listOf("romania"), "bg" to listOf("bulgaria"), "gr" to listOf("greece"),
        "cz" to listOf("czech-republic", "slovakia"), "sk" to listOf("slovakia", "czech-republic"), "hu" to listOf("hungary"),
        "ru" to listOf("russia"), "rus" to listOf("russia"), "ua" to listOf("ukraine"), "ukr" to listOf("ukraine"),
        "lt" to listOf("lithuania"), "al" to listOf("albania"), "mt" to listOf("malta"), "lu" to listOf("luxembourg"),
        "si" to listOf("slovenia"), "il" to listOf("israel"), "za" to listOf("south-africa"), "rsa" to listOf("south-africa"),
        "mx" to listOf("mexico", "world-latin-america"), "ar" to listOf("world-middle-east", "argentina"),
        "arab" to listOf("world-middle-east"), "arabic" to listOf("world-middle-east"), "ae" to listOf("united-arab-emirates", "world-middle-east"),
        "latino" to listOf("world-latin-america", "mexico"), "latam" to listOf("world-latin-america"),
        "hk" to listOf("hong-kong"), "my" to listOf("malaysia"), "sg" to listOf("singapore"), "ph" to listOf("philippines"),
        "id" to listOf("indonesia"), "cl" to listOf("chile"), "lb" to listOf("lebanon"), "afr" to listOf("world-africa"),
    )

    /** Country names in groups ("United Kingdom", "Deutschland | Sport") → folders. */
    private val NAMES: Map<String, String> = mapOf(
        "united kingdom" to "uk", "england" to "uk", "scotland" to "uk", "wales" to "uk", "british" to "uk",
        "united states" to "us", "america" to "us", "ireland" to "ie", "irish" to "ie",
        "germany" to "de", "deutschland" to "de", "german" to "de", "austria" to "at", "switzerland" to "ch", "schweiz" to "ch",
        "italy" to "it", "italia" to "it", "italian" to "it", "france" to "fr", "french" to "fr",
        "spain" to "es", "espana" to "es", "spanish" to "es", "portugal" to "pt", "brazil" to "br", "brasil" to "br",
        "netherlands" to "nl", "nederland" to "nl", "holland" to "nl", "dutch" to "nl", "belgium" to "be",
        "poland" to "pl", "polska" to "pl", "turkey" to "tr", "turkiye" to "tr", "india" to "in", "indian" to "in",
        "australia" to "au", "new zealand" to "nz", "canada" to "ca", "sweden" to "se", "norway" to "no",
        "denmark" to "dk", "finland" to "fi", "serbia" to "rs", "croatia" to "hr", "romania" to "ro",
        "bulgaria" to "bg", "greece" to "gr", "czech" to "cz", "slovakia" to "sk", "hungary" to "hu",
        "russia" to "ru", "ukraine" to "ua", "lithuania" to "lt", "albania" to "al", "malta" to "mt",
        "israel" to "il", "south africa" to "za", "mexico" to "mx", "arabic" to "arab", "arab" to "arab",
        "latino" to "latino", "latin america" to "latam", "philippines" to "ph", "malaysia" to "my", "nordic" to "nordic",
    )

    private val variantWords = setOf("hz", "light", "white", "icon", "square", "logo", "default", "dark", "alt", "vertical")
    private val quality = Regex("""\b(uhd|fhd|hd|sd|4k|8k|hevc|h26[45]|x26[45]|1080p?|720p?|2160p?|50fps|60fps|raw|backup|vip|multi|ppv|live|tv\s*hd)\b""")
    /** "DE: ARD", "UK | BBC One", "FR - TF1", "ʟɪᴠᴇ ▸ …": a short tag and a separator. */
    private val tagPrefix by lazy {
        // Only known country tags (not any short word: "BBC - One" must stay whole).
        val codes = CODES.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        Regex("""^($codes)\s*[:|\-▸•]\s*""")
    }
    private val numberWords = mapOf("1" to "one", "2" to "two", "3" to "three", "4" to "four", "5" to "five")
    private val wordNumbers = numberWords.entries.associate { (k, v) -> v to k }
    private val trailingTags = setOf("uk", "gb", "us", "usa", "eng", "ie", "de", "it", "fr", "es", "nl", "pl", "tr", "in", "au", "ca")
    // Provider spellings → the collection's ("SKY SPORT MAIN EVENT" → sky sports main event).
    private val aliases = mapOf("sport" to "sports", "ent" to "entertainment", "intl" to "international", "doc" to "documentary")

    private fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    /** Which collection folders to look in for this channel, best first. */
    internal fun countriesFor(name: String, group: String?): List<String> {
        val n = name.trim().lowercase()
        val codes = ArrayList<String>()
        tagPrefix.find(n)?.groupValues?.get(1)?.let { codes.add(it) }
        group?.lowercase()?.let { g ->
            tagPrefix.find(g.trim())?.groupValues?.get(1)?.let { codes.add(it) }
            Regex("""^\W*([a-z]{2,3})\W*$""").find(g)?.groupValues?.get(1)?.let { codes.add(it) } // group "UK"
            NAMES.entries.firstOrNull { g.contains(it.key) }?.let { codes.add(it.value) }
        }
        val stated = codes.flatMap { CODES[it].orEmpty() }.distinct()
        return if (stated.isEmpty()) DEFAULT else (stated + FALLBACK).distinct()
    }

    /** Logo URL for a provider channel name, or null when the collection has no match. */
    fun find(name: String, group: String? = null): String? {
        val idx = index
        if (idx.isEmpty()) return null
        var s = ChannelMatcher.cleanLabel(name).lowercase()
        repeat(2) { s = tagPrefix.replace(s.trim(), "") }
        s = s.substringBefore(" / ").substringBefore("/")          // "BBC 3 / CBBC" → "BBC 3"
        s = s.replace(Regex("""[\[(][^\])]*[\])]"""), " ")
            .replace("&", " and ")
            .replace(Regex("""\+\s*1\b"""), " plus ")
            .replace("+", " plus ")
            .replace(quality, " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
        val words = s.split(' ').filter { it.isNotBlank() && it !in variantWords }
            .let { w -> if (w.size > 1 && w.last() in trailingTags) w.dropLast(1) else w }
        if (words.isEmpty()) return null
        val folders = countriesFor(name, group).mapNotNull { idx[it] }
        // Full name first in every country, then shorter ("bbc one london" → "bbc one"), keeping two words.
        for (n in words.size downTo minOf(2, words.size)) {
            val w = words.take(n)
            val base = listOf(w, w.map { numberWords[it] ?: it }, w.map { wordNumbers[it] ?: it })
            val tries = (base + base.map { v -> v.map { aliases[it] ?: it } }).map { it.joinToString("") }.distinct()
            for (folder in folders) for (t in tries) folder[t]?.let { return RAW + it }
        }
        return null
    }
}
