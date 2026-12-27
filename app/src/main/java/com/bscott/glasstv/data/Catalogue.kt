package com.bscott.glasstv.data

data class Catalogue(
    val loading: Boolean = false,
    val status: String = "",
    val errors: List<String> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val channelGroups: List<String> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    val movieCategories: List<String> = emptyList(),
    val series: List<SeriesItem> = emptyList(),
    val seriesCategories: List<String> = emptyList(),
    val epgLoading: Boolean = false,
    /** Xtream account details by provider id (status, connections, formats). */
    val accounts: Map<String, AccountInfo> = emptyMap(),
    /** Channel key → programmes sorted by start time. */
    val epg: Map<String, List<Programme>> = emptyMap(),
) {
    val channelByKey: Map<String, Channel> by lazy { IndexCache.get(channels, "byKey") { channels.associateBy { it.key } } }
    val movieByKey: Map<String, VodItem> by lazy { IndexCache.get(movies, "byKey") { movies.associateBy { it.key } } }
    val seriesByKey: Map<String, SeriesItem> by lazy { IndexCache.get(series, "byKey") { series.associateBy { it.key } } }

    // Lookups the screens need, built once in the background (see [warm]) so opening
    // a category or typing a search never walks 100k+ items on the UI thread.
    val channelsByGroup: Map<String?, List<Channel>> by lazy { IndexCache.get(channels, "byGroup") { channels.groupBy { it.group } } }
    val moviesByCategory: Map<String?, List<VodItem>> by lazy {
        IndexCache.get(movies, "byGroup") {
            val map = LinkedHashMap<String?, MutableList<VodItem>>()
            for (m in movies) {
                if (m.sources.size <= 1) map.getOrPut(m.category) { ArrayList() }.add(m)
                else m.sources.mapTo(LinkedHashSet()) { it.category ?: m.category }.forEach { map.getOrPut(it) { ArrayList() }.add(m) }
            }
            map
        }
    }
    val seriesByCategory: Map<String?, List<SeriesItem>> by lazy {
        IndexCache.get(series, "byGroup") {
            val map = LinkedHashMap<String?, MutableList<SeriesItem>>()
            for (s in series) {
                if (s.versions.size <= 1) map.getOrPut(s.category) { ArrayList() }.add(s)
                else s.versions.mapTo(LinkedHashSet()) { it.category }.forEach { map.getOrPut(it) { ArrayList() }.add(s) }
            }
            map
        }
    }

    /** Builds every lookup now (call off the main thread). */
    fun warm(): Catalogue {
        channelByKey; movieByKey; seriesByKey
        channelsByGroup; moviesByCategory; seriesByCategory
        return this
    }

    fun programmes(channel: Channel): List<Programme> = epg[channel.key].orEmpty()

    fun nowNext(channel: Channel, now: Long = System.currentTimeMillis()): Pair<Programme?, Programme?> {
        val list = programmes(channel)
        val i = list.indexOfFirst { it.end > now }
        if (i < 0) return null to null
        val cur = list[i].takeIf { it.start <= now }
        val next = if (cur != null) list.getOrNull(i + 1) else list[i]
        return cur to next
    }

    /** The same library without the guide, for long-running work that must not keep an old guide alive. */
    fun withoutGuide(): Catalogue = if (epg.isEmpty()) this else copy(epg = emptyMap())
}

/**
 * Lookup tables shared between copies of the catalogue: a new [Catalogue] is made for every small
 * change (status text, a channel's guide), and rebuilding 100k-item indexes for each was wasteful.
 *
 * Each table holds every item of the list it was built from, so a table for a list that's no longer
 * shown keeps that whole old library in memory (~100 MB on a big provider). [keepOnly] drops those;
 * the repository calls it whenever the visible library changes.
 */
internal object IndexCache {
    private class Entry(val source: Any, val tag: String, val value: Any)
    private val entries = ArrayDeque<Entry>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(source: Any, tag: String, build: () -> T): T {
        synchronized(this) { entries.firstOrNull { it.source === source && it.tag == tag }?.let { return it.value as T } }
        val value = build() // outside the lock: big builds never block another thread's lookup
        synchronized(this) {
            entries.firstOrNull { it.source === source && it.tag == tag }?.let { return it.value as T }
            entries.addFirst(Entry(source, tag, value))
            while (entries.size > 12) entries.removeLast() // two libraries (everything + what the profile sees)
        }
        return value
    }

    /** Forgets tables for any list that isn't in one of these catalogues. */
    fun keepOnly(vararg live: Catalogue) = synchronized(this) {
        entries.removeAll { e -> live.none { it.channels === e.source || it.movies === e.source || it.series === e.source } }
        Unit
    }
}

/**
 * Swaps freshly downloaded items for the identical ones already in memory, and returns [old] itself
 * when nothing changed. Most of a refresh is the same as before, so this avoids holding two copies
 * of the library, and nothing downstream has to be rebuilt.
 */
internal fun <T : Any> reuseItems(old: List<T>, oldByKey: Map<String, T>, new: List<T>, key: (T) -> String): List<T> {
    if (old.isEmpty()) return new
    var same = new.size == old.size
    val out = ArrayList<T>(new.size)
    for (i in new.indices) {
        val n = new[i]
        val item = oldByKey[key(n)]?.takeIf { it == n } ?: n
        out.add(item)
        if (same && item !== old[i]) same = false
    }
    return if (same) old else out
}
