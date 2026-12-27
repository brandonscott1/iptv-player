package com.bscott.glasstv.data

/**
 * Title keys for matching the library to TMDB, quickly: most titles are plain words, so their key is
 * just their letters and digits. Anything that could carry a provider tag, a quality word or an
 * episode number ("EN - …", "[4K]", "S01E02") goes through the full rules instead, so the result is
 * always the same as [LibraryMatcher.key]. (The full rules took ~25 regular expressions a title:
 * with 97,000 titles that was the heaviest part of starting Halo.)
 */
internal class TitleKeys {
    private val sb = StringBuilder(64)

    /** Same as `LibraryMatcher.key(name).hashCode()`, without creating the text. */
    fun hash(name: String): Int {
        if (!plain(name)) return LibraryMatcher.key(name).hashCode()
        var h = 0
        for (i in 0 until sb.length) h = 31 * h + sb[i].code
        return h
    }

    fun key(name: String): String = if (plain(name)) sb.toString() else LibraryMatcher.key(name)

    /** Fills [sb] with the key and returns true, or returns false if [name] needs the full rules. */
    private fun plain(name: String): Boolean {
        sb.setLength(0)
        var letters = 0; var digits = 0 // of the current word
        var wordAt = 0                  // where the current word starts in sb
        var spaces = false; var dots = false
        fun endOfWord(): Boolean {
            if (letters > 0 && digits > 0) return false // 4K, 1080p, S01E02, 2nd…
            val n = sb.length - wordAt
            if (n in 2..10 && (letters > 0 || digits in 3..4) && SPECIAL.any { it.length == n && regionIs(it) }) return false
            return true
        }
        for (i in name.indices) {
            val c = name[i]
            when {
                c in 'a'..'z' -> { sb.append(c); letters++ }
                c in 'A'..'Z' -> { sb.append(c + 32); letters++ }
                c in '0'..'9' -> { sb.append(c); digits++ }
                c in '\u00C0'..'\u00FF' && c != '\u00D7' && c != '\u00F7' -> return false
                else -> {
                    if (!endOfWord()) return false
                    letters = 0; digits = 0
                    when (c) {
                        ' ' -> spaces = true
                        '\'', '\u2019', ',', '!', '?' -> {}
                        '.' -> { if (name.trimStart().firstOrNull() in '0'..'9') return false; dots = true }
                        // A tag in front ends within the first dozen characters.
                        ':' -> if (i < 14) return false
                        '-' -> if (i < 14 || !name[i - 1].isLetter() || i + 1 >= name.length || !name[i + 1].isLetter()) return false
                        '&' -> sb.append("and")
                        else -> return false
                    }
                    wordAt = sb.length
                }
            }
        }
        return endOfWord() && sb.isNotEmpty() && !(dots && !spaces)
    }

    private fun regionIs(word: String): Boolean {
        val from = sb.length - word.length
        for (k in word.indices) if (sb[from + k] != word[k]) return false
        return true
    }

    private companion object {
        /** Words the full rules remove from titles. */
        val SPECIAL = arrayOf(
            "uhd", "fhd", "hd", "sd", "hevc", "hdr", "raw", "backup", "vip", "multi", "multiaudio", "sub", "dub",
            "vostfr", "web", "webdl", "bluray", "remux", "264", "265", "1080",
        )
    }
}
