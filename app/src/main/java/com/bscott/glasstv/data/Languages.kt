package com.bscott.glasstv.data

/**
 * Works out which language/country a provider category belongs to from its name,
 * e.g. "UK | Sports", "|AR| Drama", "FR: Cinéma", "DE - Sport", "ARABIC NEWS".
 * Used to hide whole languages at once, including categories added later.
 */
object Languages {

    /** Code used for categories with no recognisable language tag. */
    const val NONE = "-"

    /** English-speaking tags kept by "English only". */
    val ENGLISH = setOf("uk", "us", "en", "ca", "au", "ie", "nz")

    private val labels = linkedMapOf(
        "uk" to "English (UK)", "us" to "English (US)", "en" to "English", "ca" to "Canada", "au" to "Australia",
        "ie" to "Ireland", "nz" to "New Zealand", "fr" to "French", "de" to "German", "it" to "Italian", "es" to "Spanish",
        "pt" to "Portuguese", "br" to "Brazilian", "ar" to "Arabic", "tr" to "Turkish", "in" to "Indian", "pk" to "Pakistani",
        "nl" to "Dutch", "be" to "Belgian", "pl" to "Polish", "ro" to "Romanian", "al" to "Albanian", "gr" to "Greek",
        "ru" to "Russian", "ua" to "Ukrainian", "exyu" to "Ex-Yu / Balkan", "se" to "Swedish", "no" to "Norwegian",
        "dk" to "Danish", "fi" to "Finnish", "ir" to "Persian", "af" to "Afghan", "ku" to "Kurdish", "kr" to "Korean",
        "jp" to "Japanese", "cn" to "Chinese", "ph" to "Filipino", "latino" to "Latino", "mx" to "Mexican",
        "africa" to "African", "il" to "Israeli", "ch" to "Swiss", "at" to "Austrian", "bg" to "Bulgarian",
        "hu" to "Hungarian", "cz" to "Czech", "sk" to "Slovak", "hr" to "Croatian", "rs" to "Serbian", "ba" to "Bosnian",
        "mk" to "Macedonian", "si" to "Slovenian", "bd" to "Bangla", "lk" to "Sri Lankan", "np" to "Nepali",
        "th" to "Thai", "vn" to "Vietnamese", "my" to "Malaysian", "id" to "Indonesian", "carib" to "Caribbean",
        "so" to "Somali", "et" to "Ethiopian", "ng" to "Nigerian", "za" to "South African", "il" to "Israeli",
        "nordic" to "Nordic", "asia" to "Asian", "am" to "Armenian", "ge" to "Georgian", "az" to "Azerbaijani", "kz" to "Kazakh", "lt" to "Lithuanian",
        "lv" to "Latvian", "ee" to "Estonian", "mt" to "Maltese", "cy" to "Cypriot", "lu" to "Luxembourg",
    )

    /** Short tokens accepted as a code (only at the start of a category). */
    private val codes: Map<String, String> = buildMap {
        labels.keys.forEach { put(it, it) }
        put("gb", "uk"); put("gbr", "uk"); put("eng", "en"); put("usa", "us")
        put("ex-yu", "exyu"); put("yu", "exyu"); put("lat", "latino"); put("latam", "latino")
        put("afr", "africa"); put("ksa", "ar"); put("sa", "ar"); put("ae", "ar"); put("uae", "ar"); put("eg", "ar")
        put("ma", "ar"); put("dz", "ar"); put("tn", "ar"); put("lb", "ar"); put("iq", "ar"); put("sy", "ar"); put("jo", "ar")
        put("kw", "ar"); put("qa", "ar"); put("ind", "in"); put("hin", "in"); put("tam", "in"); put("pun", "in"); put("urd", "pk")
        put("per", "ir"); put("fa", "ir"); put("kur", "ku"); put("arm", "am"); put("geo", "ge")
    }

    /** Whole words that name a language/country anywhere in the category. */
    private val words: Map<String, String> = buildMap {
        fun w(code: String, vararg names: String) = names.forEach { put(it, code) }
        w("en", "english"); w("uk", "british", "britain", "england", "scotland", "wales")
        w("us", "america", "american"); w("ca", "canada", "canadian"); w("au", "australia", "australian")
        w("ie", "ireland", "irish"); w("fr", "france", "french", "francais", "français")
        w("de", "germany", "german", "deutsch", "deutschland"); w("it", "italy", "italian", "italia", "italiano")
        w("es", "spain", "spanish", "espana", "españa", "espanol", "español"); w("pt", "portugal", "portuguese", "portugues")
        w("br", "brazil", "brasil", "brazilian"); w("ar", "arabic", "arab", "arabia", "egypt", "morocco", "saudi", "emirates")
        w("tr", "turkey", "turkish", "turkiye", "türkiye", "turk"); w("in", "india", "indian", "hindi", "tamil", "telugu", "punjabi", "malayalam", "marathi", "gujarati", "kannada", "bollywood")
        w("pk", "pakistan", "pakistani", "urdu"); w("nl", "netherlands", "dutch", "holland", "nederland")
        w("be", "belgium", "belgian"); w("pl", "poland", "polish", "polska"); w("ro", "romania", "romanian")
        w("al", "albania", "albanian", "shqip"); w("gr", "greece", "greek"); w("ru", "russia", "russian")
        w("ua", "ukraine", "ukrainian"); w("exyu", "exyu", "balkan", "yugoslavia"); w("se", "sweden", "swedish", "svenska")
        w("no", "norway", "norwegian", "norsk"); w("dk", "denmark", "danish"); w("fi", "finland", "finnish")
        w("ir", "iran", "persian", "farsi"); w("af", "afghan", "afghanistan"); w("ku", "kurdish", "kurdistan")
        w("kr", "korea", "korean"); w("jp", "japan", "japanese"); w("cn", "china", "chinese")
        w("ph", "philippines", "filipino", "pinoy"); w("latino", "latino", "latina", "latin"); w("mx", "mexico", "mexican")
        w("africa", "africa", "african"); w("il", "israel", "israeli", "hebrew"); w("ch", "swiss", "switzerland")
        w("at", "austria", "austrian"); w("bg", "bulgaria", "bulgarian"); w("hu", "hungary", "hungarian")
        w("cz", "czech"); w("sk", "slovakia", "slovak"); w("hr", "croatia", "croatian"); w("rs", "serbia", "serbian")
        w("ba", "bosnia", "bosnian"); w("mk", "macedonia", "macedonian"); w("si", "slovenia", "slovenian")
        w("bd", "bangla", "bangladesh", "bengali"); w("lk", "sinhala"); w("np", "nepal", "nepali")
        w("th", "thai", "thailand"); w("vn", "vietnam", "vietnamese"); w("my", "malaysia", "malay")
        w("id", "indonesia", "indonesian"); w("carib", "caribbean"); w("so", "somali", "somalia")
        w("am", "armenia", "armenian"); w("ge", "georgia", "georgian")
        w("nordic", "nordic", "scandinavian", "scandi"); w("asia", "asia", "asian", "kdrama", "anime")
    }

    private val leadingToken = Regex("""^[\W_]*([A-Za-z]{2,6}(?:-[A-Za-z]{2})?)(?=$|[\W_])(.?)""")
    private val wordRe = Regex("""[\p{L}]+""")

    private fun script(s: String): String? {
        for (c in s) {
            when (Character.UnicodeScript.of(c.code)) {
                Character.UnicodeScript.ARABIC -> return "ar"
                Character.UnicodeScript.CYRILLIC -> return "ru"
                Character.UnicodeScript.GREEK -> return "gr"
                Character.UnicodeScript.HEBREW -> return "il"
                Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.TAMIL, Character.UnicodeScript.TELUGU,
                Character.UnicodeScript.GURMUKHI, Character.UnicodeScript.GUJARATI, Character.UnicodeScript.MALAYALAM,
                Character.UnicodeScript.KANNADA -> return "in"
                Character.UnicodeScript.BENGALI -> return "bd"
                Character.UnicodeScript.HAN -> return "cn"
                Character.UnicodeScript.HANGUL -> return "kr"
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "jp"
                Character.UnicodeScript.THAI -> return "th"
                Character.UnicodeScript.ARMENIAN -> return "am"
                Character.UnicodeScript.GEORGIAN -> return "ge"
                Character.UnicodeScript.ETHIOPIC -> return "et"
                else -> Unit
            }
        }
        return null
    }

    fun label(code: String): String = if (code == NONE) "No language tag" else labels[code] ?: code.uppercase()

    /** Language code for a category name, or [NONE]. */
    fun detect(category: String?): String {
        if (category.isNullOrBlank()) return NONE
        val original = ChannelMatcher.cleanLabel(category)
        val s = original.lowercase()
        leadingToken.find(original)?.let { m ->
            val tok = m.groupValues[1]
            val next = m.groupValues[2]
            // "In Cinemas" / "No Limits" are English words, but "UK SPORTS" / "IN | Hindi" are tags:
            // a short token followed only by a space must be written in capitals.
            val plainWord = tok.length <= 3 && (next == " " || next.isEmpty()) && tok != tok.uppercase()
            if (!plainWord) codes[tok.lowercase()]?.let { return it }
        }
        val ws = wordRe.findAll(s).map { it.value }.toList()
        ws.firstOrNull()?.let { first -> codes[first]?.takeIf { first.length >= 3 }?.let { return it } }
        for (w in ws) words[w]?.let { return it }
        // No tag or name in Latin letters: go by the script it's written in ("أفلام أجنبية 2026").
        script(s)?.let { return it }
        return NONE
    }

    private val ENGLISH_WORDS = setOf(
        "the", "and", "of", "to", "a", "in", "is", "his", "her", "he", "she", "with", "for", "on", "when", "who",
        "their", "they", "an", "as", "after", "from", "but", "by", "at", "into", "that", "this", "must", "has", "him",
    )

    /**
     * Does this read as English? Mostly Latin letters, and enough common English words
     * (so French, Spanish or German descriptions don't pass either).
     */
    fun looksEnglish(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        var letters = 0
        var latin = 0
        for (ch in text) if (ch.isLetter()) { letters++; if (ch < '\u0250') latin++ }
        if (letters == 0 || latin < letters * 0.9) return false
        val words = text.lowercase().split(Regex("[^a-z']+")).filter { it.isNotEmpty() }
        if (words.size < 4) return true
        val hits = words.count { it in ENGLISH_WORDS }
        return hits >= 2 && hits >= words.size * 0.06
    }

    /** The first description that reads as English; otherwise TMDB's (asked for in English), otherwise any. */
    fun englishFirst(vararg candidates: String?): String? =
        candidates.firstOrNull { looksEnglish(it) } ?: candidates.firstOrNull { !it.isNullOrBlank() }
}
