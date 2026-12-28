package com.bscott.glasstv.data

/**
 * An episode as the provider lists it. [group] is the season it's listed under; [season] and
 * [number] are what the episode says about itself. They don't always agree.
 */
internal class ListedEpisode(val group: Int?, val season: Int?, val number: Int?, val title: String?)

private val TITLE_NUMBER = Regex("""\b[Ss](\d{1,2})\s*[Ee](\d{1,4})""")
/** "E08-E09", "E08E09", "E08 & E09", "E08-09": two episodes in one file. */
private val JOINED = Regex("""[Ee](\d{1,3})(?:\s*[-&+]?\s*[Ee](\d{1,3})|-(\d{1,3}))\b""")

/** Numbers skipped between the first and last episode of a season (not one that uses its own numbering, like 101, 201…). */
internal fun missingNumbers(numbers: Collection<Int>): List<Int> {
    val have = numbers.toHashSet()
    if (have.size < 2) return emptyList()
    val first = have.min(); val last = have.max()
    if (last - first + 1 - have.size > have.size / 2) return emptyList()
    return (first..last).filter { it !in have }
}

/**
 * The season and number to show each episode under. The provider's own numbers are used, except
 * where they leave a hole that one of its episodes clearly belongs in:
 *  - its title says so ("Show S01E09", but numbered 10 or a second 8), or
 *  - it's listed under this season but labelled as another.
 */
internal fun placeEpisodes(eps: List<ListedEpisode>): List<Pair<Int, Int>> {
    val season = IntArray(eps.size) { i -> eps[i].season?.takeIf { it > 0 } ?: eps[i].group ?: 1 }
    val titled = eps.map { e -> e.title?.let(TITLE_NUMBER::find)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() } }
    val number = IntArray(eps.size)
    val count = HashMap<Int, Int>()
    for (i in eps.indices) {
        val before = count[season[i]] ?: 0
        number[i] = eps[i].number?.takeIf { it > 0 } ?: titled[i]?.takeIf { it.first == season[i] && it.second > 0 }?.second ?: (before + 1)
        count[season[i]] = before + 1
    }
    fun missing(s: Int) = missingNumbers(eps.indices.filter { season[it] == s }.map { number[it] })

    // One move can open the next hole (10, 11, 12 that are really 9, 10, 11), so repeat until settled.
    for (round in eps.indices) {
        val holes = season.distinct().associateWith { missing(it).toHashSet() }
        val i = eps.indices.firstOrNull { i ->
            val t = titled[i] ?: return@firstOrNull false
            t.first == season[i] && t.second != number[i] && t.second in holes[season[i]].orEmpty()
        } ?: break
        number[i] = titled[i]!!.second
    }
    for (g in eps.mapNotNull { it.group }.distinct()) {
        val listed = eps.indices.filter { eps[it].group == g }
        if (listed.count { season[it] == g } * 2 <= listed.size) continue // the provider's groups aren't seasons
        val holes = missing(g).toHashSet()
        for (i in listed) if (season[i] != g && holes.remove(number[i])) season[i] = g
    }
    return eps.indices.map { season[it] to number[it] }
}

/** What's really missing from each season, leaving out episodes that are the second half of a double. */
internal fun episodeGaps(eps: List<ListedEpisode>, placed: List<Pair<Int, Int>>): Map<Int, List<Int>> =
    eps.indices.groupBy { placed[it].first }.mapValues { (_, list) ->
        val inDoubles = list.mapNotNull { eps[it].title?.let(JOINED::find) }.flatMapTo(HashSet()) { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].ifEmpty { m.groupValues[3] }.toInt()
            if (b in a + 1..a + 3) (a..b).toList() else emptyList()
        }
        missingNumbers(list.map { placed[it].second }).filter { it !in inDoubles }
    }.filterValues { it.isNotEmpty() }

/** The line on the series page when a season has a hole in it. */
internal fun gapNote(missing: List<Int>, versions: Int): String? {
    if (missing.isEmpty()) return null
    val one = missing.size == 1
    val what = when {
        one -> "Episode ${missing[0]}"
        missing.size <= 4 -> "Episodes ${missing.dropLast(1).joinToString(", ")} and ${missing.last()}"
        else -> "${missing.size} episodes"
    }
    return if (versions > 1) "$what ${if (one) "isn't" else "aren't"} in this version – try another above"
    else "$what ${if (one) "hasn't" else "haven't"} been sent by your provider"
}
