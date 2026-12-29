package com.bscott.glasstv.data
import java.io.File
/** Plays each file through Halo's parser and on-screen loop (every 50 ms). Counts only: prints no dialogue. */
fun main(a: Array<String>) {
    val time = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})""")
    val hi = Regex("""\[[^\]]*]|\([^)]*\)|^[A-Z][A-Z .'#0-9]+:""", RegexOption.MULTILINE)
    var total = 0; var lost = 0
    for (f in File(a[0]).listFiles()!!.sorted()) {
        val raw = SubtitleParser.decode(f.readBytes())
        val stamps = time.findAll(raw).count()
        val cues = SubtitleParser.parse(raw)
        val shown = IntArray(cues.size)
        val index = java.util.IdentityHashMap<Cue, Int>(); cues.forEachIndexed { i, c -> index[c] = i }
        val last = cues.maxOf { it.endMs }
        var t = 0L
        while (t <= last) { SubtitleParser.at(cues, t)?.let { shown[index[it]!!]++ }; t += 50 }
        val never = shown.count { it == 0 }
        val cut = cues.indices.count { shown[it] > 0 && shown[it] * 50 < (cues[it].endMs - cues[it].startMs) * 0.6 }
        val overlap = (1 until cues.size).count { cues[it].startMs < cues[it - 1].endMs }
        val short = cues.count { it.endMs - it.startMs < 700 }
        val words = cues.sumOf { c -> hi.replace(c.text.replace(Regex("</?i>"), ""), " ").split(Regex("\\s+")).count { w -> w.any(Char::isLetter) } }
        // Timestamps followed by a blank line (their text would be dropped).
        val ls = raw.replace("\r\n", "\n").split('\n')
        val blankAfter = ls.indices.count { time.containsMatchIn(ls[it]) && ls.getOrNull(it + 1)?.isBlank() == true && ls.getOrNull(it + 2)?.let { x -> x.isNotBlank() && !x.trim().all(Char::isDigit) } == true }
        val gaps = (1 until cues.size).map { cues[it].startMs - cues[it - 1].endMs }.filter { it > 60_000 }.size
        total += cues.size; lost += never
        println("%-46s stamps %4d parsed %4d dropped %3d | never shown %3d cut short %3d overlaps %3d under0.7s %3d | dialogue words %5d | blank-first %d | >1min gaps %d".format(f.name.take(46), stamps, cues.size, stamps - cues.size, never, cut, overlap, short, words, blankAfter, gaps))
    }
    println("TOTAL cues $total never shown $lost")
}
