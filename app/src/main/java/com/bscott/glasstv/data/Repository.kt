package com.bscott.glasstv.data

import android.content.Context
import android.util.Log
import android.util.Xml
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID


/** Loads every provider, merges them, and keeps the EPG. Single app-wide instance. */
class Repository(private val context: Context) {

    val store = Store(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + Diag.coroutineHandler("Library"))
    internal val cache = DiskCache(File(context.cacheDir, "http"))

    private val _catalogue = MutableStateFlow(Catalogue())

    /** False until the library (saved copy or first download) is in: film/series pages wait for it. */
    private val _libraryLoaded = MutableStateFlow(false)
    val libraryLoaded: StateFlow<Boolean> = _libraryLoaded
    /** Everything from every provider (Settings and detail pages use this). */
    val catalogue: StateFlow<Catalogue> = _catalogue

    /** Kid-safe films/series (best first); null until worked out for a kids profile. */
    private val _kids = MutableStateFlow<KidsSet?>(null)
    val kids: StateFlow<KidsSet?> = _kids

    /** Title lookups over a library are costly to build: keep the current ones and share them.
     *  (Declared before [visible], which starts using it straight away.) */
    @Volatile private var matchers: List<Pair<Pair<List<VodItem>, List<SeriesItem>>, LibraryMatcher>> = emptyList()

    /**
     * What the active profile sees: the catalogue minus its hidden channels and categories,
     * and on a kids profile only kid-safe titles and children's channels.
     */
    val visible: StateFlow<Catalogue> = combine(_catalogue, store.hidden, store.active, _kids) { c, h, p, k ->
        val shown = applyHidden(c, h)
        val result = (if (p.kids) applyKids(shown, k) else shown).warm()
        // Detail pages look titles up in the full library: have that ready too, not built on a click.
        if (c.movies !== result.movies) c.movieByKey
        if (c.series !== result.series) c.seriesByKey
        // Old libraries go as soon as they're replaced (everything here can be rebuilt).
        IndexCache.keepOnly(c, shown, result)
        matchers = matchers.filter { m -> listOf(c, shown, result).any { it.movies === m.first.first && it.series === m.first.second } }
        result
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, Catalogue())

    private var memoIn: Pair<Catalogue, Hidden>? = null
    private var memoOut: Catalogue? = null

    /** Filters only when the lists or the hidden set actually changed (status-text updates reuse the result). */
    private fun applyHidden(c: Catalogue, h: Hidden): Catalogue {
        if (h.isEmpty) return c
        val prev = memoIn
        val out = memoOut
        if (prev != null && out != null && prev.second == h && prev.first.channels === c.channels &&
            prev.first.movies === c.movies && prev.first.series === c.series
        ) {
            return out.copy(loading = c.loading, status = c.status, errors = c.errors, epgLoading = c.epgLoading, epg = c.epg)
        }
        // Language of each distinct category, worked out once per filter pass.
        val langOf = HashMap<String?, Boolean>()
        fun langHidden(cat: String?): Boolean =
            h.langs.isNotEmpty() && langOf.getOrPut(cat) { h.langHidden(Languages.detect(cat)) }
        val channels = c.channels.filter { it.key !in h.channels && !h.group(Hidden.LIVE, it.group) && !langHidden(it.group) }
        // Per copy: a film stays if any version is in a shown category (only those versions kept).
        fun filmCatShown(cat: String?) = !h.group(Hidden.FILMS, cat) && !langHidden(cat)
        fun seriesCatShown(cat: String?) = !h.group(Hidden.SERIES, cat) && !langHidden(cat)
        val movies = c.movies.mapNotNull { m ->
            val shown = m.sources.filter { filmCatShown(it.category ?: m.category) }
            when {
                shown.isEmpty() -> null
                shown.size == m.sources.size -> m
                else -> m.copy(sources = shown, category = shown.first().category ?: m.category)
            }
        }
        val series = c.series.mapNotNull { s ->
            if (s.versions.isEmpty()) return@mapNotNull s.takeIf { seriesCatShown(it.category) }
            val shown = s.versions.filter { seriesCatShown(it.category) }
            when {
                shown.isEmpty() -> null
                shown.size == s.versions.size -> s
                else -> shown.first().let { v -> s.copy(versions = shown, providerId = v.providerId, seriesId = v.seriesId, category = v.category) }
            }
        }
        val result = c.copy(
            channels = channels,
            channelGroups = c.channelGroups.filter { !h.group(Hidden.LIVE, it) && !langHidden(it) },
            movies = movies,
            movieCategories = c.movieCategories.filter { !h.group(Hidden.FILMS, it) && !langHidden(it) },
            series = series,
            seriesCategories = c.seriesCategories.filter { !h.group(Hidden.SERIES, it) && !langHidden(it) },
        )
        memoIn = c.withoutGuide() to h
        memoOut = result.withoutGuide()
        return result
    }

    private var kidsMemo: Triple<Catalogue, KidsSet?, Catalogue>? = null

    private fun applyKids(c: Catalogue, k: KidsSet?): Catalogue {
        kidsMemo?.let { (inC, inK, out) ->
            if (inK === k && inC.channels === c.channels && inC.movies === c.movies && inC.series === c.series) {
                return out.copy(loading = c.loading, status = c.status, errors = c.errors, epgLoading = c.epgLoading, epg = c.epg)
            }
        }
        val channels = c.channels.filter { isKidsChannel(it) }
        val groups = channels.mapNotNullTo(LinkedHashSet()) { it.group }
        val movies = k?.films?.distinct()?.mapNotNull { c.movieByKey[it] }.orEmpty()
        val series = k?.series?.distinct()?.mapNotNull { c.seriesByKey[it] }.orEmpty()
        val out = c.copy(
            channels = channels,
            channelGroups = c.channelGroups.filter { it in groups },
            movies = movies,
            movieCategories = movies.mapNotNullTo(LinkedHashSet()) { it.category }.toList(),
            series = series,
            seriesCategories = series.mapNotNullTo(LinkedHashSet()) { it.category }.toList(),
        )
        kidsMemo = Triple(c.withoutGuide(), k, out.withoutGuide())
        return out
    }

    // ---------------------------------------------------------------- kids library

    /**
     * Every film and series is checked once on TMDB (UK rating, genres, popularity, collection) and
     * the verdict saved on the device, so later runs only check what the provider has added.
     * Entries: key -> "v|day|popularity|collectionId" with v = y (kid-safe), n (not), u (unknown).
     */
    private val verdicts = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val verdictsFile = File(context.filesDir, "kids-verdicts-v1.json")
    private var verdictsLoaded = false

    /** Kids check progress for Diagnostics: checked, total, kid-safe; null when not running/needed. */
    private val _kidsCheck = MutableStateFlow<Triple<Int, Int, Int>?>(null)
    val kidsCheck: StateFlow<Triple<Int, Int, Int>?> = _kidsCheck

    private fun loadVerdicts() {
        if (verdictsLoaded) return
        verdictsLoaded = true
        runCatching {
            val o = org.json.JSONObject(verdictsFile.readText())
            o.keys().forEach { k -> verdicts[k] = o.getString(k) }
        }
    }

    private val verdictsLock = Any()

    private fun saveVerdicts() { synchronized(verdictsLock) {
        // Streamed straight to the file (no big in-memory JSON copy of every title).
        runCatching {
            val tmp = File(verdictsFile.path + ".tmp")
            tmp.bufferedWriter().use { w ->
                w.write("{")
                var first = true
                for ((k, v) in verdicts) {
                    if (!first) w.write(",")
                    first = false
                    w.write(org.json.JSONObject.quote(k)); w.write(":"); w.write(org.json.JSONObject.quote(v))
                }
                w.write("}")
            }
            tmp.renameTo(verdictsFile)
        }
    } }

    private fun today(): Int = (System.currentTimeMillis() / 86_400_000L).toInt()
    private fun verdictOf(key: String): Char? = verdicts[key]?.firstOrNull()
    fun popularityOf(key: String): Double = verdicts[key]?.split('|')?.getOrNull(2)?.toDoubleOrNull() ?: 0.0
    /** The film's collection id from its verdict: null = not checked, -1 = none. */
    private fun verdictCollection(key: String): Int? = verdicts[key]?.split('|')?.getOrNull(3)?.toIntOrNull()

    /** Checks the library while any profile is a kids profile (and whenever the library changes). */
    private fun watchKids() = scope.launch {
        kotlinx.coroutines.flow.combine(
            _catalogue.map { it.movies to it.series }.distinctUntilChanged { a, b -> a.first === b.first && a.second === b.second },
            store.profiles.map { list -> list.any { it.kids } }.distinctUntilChanged(),
        ) { lists, anyKids -> lists to anyKids }
            .collectLatest { (lists, _) ->
                // Runs for every library now (genres, collections, ratings), kids profile or not.
                if (lists.first.isEmpty() && lists.second.isEmpty()) { _kidsCheck.value = null; return@collectLatest }
                kotlinx.coroutines.delay(1_500)
                runCatching { buildKids(_catalogue.value.withoutGuide()) }
                    .onFailure { if (it !is kotlinx.coroutines.CancellationException) Diag.log("Kids", "Kids check stopped: ${it.message}") }
            }
    }

    /** Without background checks: kids titles from children's categories plus anything already checked. */
    private fun watchKidsLight() = scope.launch {
        kotlinx.coroutines.flow.combine(
            _catalogue.map { it.movies to it.series }.distinctUntilChanged { a, b -> a.first === b.first && a.second === b.second },
            store.profiles.map { list -> list.any { it.kids } }.distinctUntilChanged(),
        ) { lists, anyKids -> lists to anyKids }
            .collectLatest { (lists, anyKids) ->
                if (!anyKids || (lists.first.isEmpty() && lists.second.isEmpty())) return@collectLatest
                kotlinx.coroutines.delay(5_000)
                withContext(Background.dispatcher) {
                    val cat = _catalogue.value
                    loadVerdicts()
                    val known = HashMap<String, Boolean>() // a few hundred categories, not 97,000 checks
                    fun inKidsCategory(cats: List<String?>) = cats.any { it != null && known.getOrPut(it) { KIDS_CATEGORY.containsMatchIn(it) } }
                    val films = cat.movies.filter { m -> verdictOf(m.key) == 'y' || (verdictOf(m.key) == null && inKidsCategory(listOf(m.category) + m.sources.map { it.category })) }.map { it.key }
                    val series = cat.series.filter { sItem -> verdictOf(sItem.key) == 'y' || (verdictOf(sItem.key) == null && inKidsCategory(listOf(sItem.category) + sItem.versions.map { it.category })) }.map { it.key }
                    _kids.value = KidsSet(films, series)
                }
            }
    }

    private fun loadSavedCollectionsOnly() {
        runCatching {
            val o = org.json.JSONObject(collectionsFile.readText())
            val a = o.getJSONArray("list")
            _collections.value = (0 until a.length()).map { i ->
                val c = a.getJSONObject(i)
                FilmCollection(c.getInt("id"), c.getString("name"), c.optString("overview").ifBlank { null },
                    c.optString("poster").ifBlank { null }, c.optString("backdrop").ifBlank { null }, c.getJSONArray("films").strings())
            }.distinctBy { it.id }
        }
    }

    private suspend fun buildKids(cat: Catalogue) = withContext(Background.dispatcher) {
        val known = HashMap<String, Boolean>()
        fun inKidsCategory(cats: List<String?>) = cats.any { it != null && known.getOrPut(it) { KIDS_CATEGORY.containsMatchIn(it) } }
        // Only the keys that are in a children's category (a small share of the library).
        val filmKidsCat = cat.movies.filter { m -> inKidsCategory(listOf(m.category) + m.sources.map { it.category }) }.mapTo(HashSet()) { it.key }
        val seriesKidsCat = cat.series.filter { sItem -> inKidsCategory(listOf(sItem.category) + sItem.versions.map { it.category }) }.mapTo(HashSet()) { it.key }

        val client = tmdbClient()
        if (client == null) {
            // No TMDB: children's categories only.
            _kids.value = KidsSet(cat.movies.filter { (it.key in filmKidsCat) }.map { it.key }, cat.series.filter { (it.key in seriesKidsCat) }.map { it.key })
            return@withContext
        }
        loadVerdicts()
        Background.awaitQuiet() // not during the first minute and a half, nor while the remote is in use

        fun publish() {
            fun ranked(keys: List<String>) = keys.mapNotNull { k ->
                val v = verdicts[k] ?: return@mapNotNull null
                if (v.firstOrNull() != 'y') null else k to (v.split('|').getOrNull(2)?.toDoubleOrNull() ?: 0.0)
            }.sortedByDescending { it.second }.map { it.first }
            val next = KidsSet(ranked(cat.movies.map { it.key }), ranked(cat.series.map { it.key }))
            if (next != _kids.value) _kids.value = next
        }
        publish() // what's already known shows straight away

        // TMDB's most popular U/PG family films and children's TV: confirmed without a request each,
        // and ranked first.
        val matcher = matcherOf(cat)
        val day = today()
        runCatching {
            client.discover(false, mapOf("certification_country" to "GB", "certification.lte" to "PG", "with_genres" to "16|10751", "sort_by" to "popularity.desc", "vote_count.gte" to "30"), 12)
                .forEachIndexed { i, t -> matcher.movie(t)?.let { m -> if (verdictOf(m.key) == null) verdicts[m.key] = "y|$day|${2000 - i}|" } }
            client.discover(true, mapOf("with_genres" to "10762", "sort_by" to "popularity.desc"), 10)
                .forEachIndexed { i, t -> matcher.series(t)?.let { sItem -> if (verdictOf(sItem.key) == null) verdicts[sItem.key] = "y|$day|${2000 - i}|" } }
        }
        publish()

        // Then every other title, children's categories first. Unknowns are retried after 30 days.
        fun needsCheck(key: String): Boolean {
            val v = verdicts[key] ?: return true
            if (v.count { it == '|' } < 5) return true // from before genres were saved: look again (usually from cache)
            if (v.firstOrNull() != 'u') return false
            val checked = v.split('|').getOrNull(1)?.toIntOrNull() ?: 0
            return day - checked > 30
        }
        // Newest films first (most franchises and collections are recent), children's categories first of all.
        val films = cat.movies.filter { needsCheck(it.key) }
            .sortedWith(compareByDescending<VodItem> { (it.key in filmKidsCat) }.thenByDescending { it.year?.toIntOrNull() ?: 0 })
        val series = cat.series.filter { needsCheck(it.key) }.sortedByDescending { (it.key in seriesKidsCat) }
        val total = cat.movies.size + cat.series.size
        var done = total - films.size - series.size
        fun safeCount() = cat.movies.count { verdictOf(it.key) == 'y' } + cat.series.count { verdictOf(it.key) == 'y' }
        var safe = safeCount()
        _kidsCheck.value = Triple(done, total, safe)
        if (films.isEmpty() && series.isEmpty()) return@withContext

        var sinceSave = 0
        var sinceRebuild = 2_000 // first rebuild after ~1,000 titles
        var backoff = 0L
        var completed = false
        suspend fun check(key: String, tv: Boolean, name: String, year: String?, knownId: Int?, kidsCat: Boolean) {
            val id = knownId ?: _tmdb.value[key]?.id ?: client.findId(tv, name, year)
            if (id == null) { verdicts[key] = "u|$day|0|"; return }
            val f = if (tv) client.tvFacts(id) else client.movieFacts(id)
            val v = when (f.safe) {
                true -> 'y'
                false -> 'n'
                // No rating anywhere: allowed only if the provider files it as children's AND TMDB calls it Family/Kids.
                null -> if (kidsCat && f.familyGenre) 'y' else 'u'
            }
            verdicts[key] = "$v|$day|${"%.1f".format(java.util.Locale.US, f.popularity)}|${f.collection?.id ?: -1}|${f.rating.orEmpty()}|${f.genres.joinToString(",")}"
        }
        try {
            // Made as they're needed: a queue of 96,000 jobs would sit in memory for hours.
            val work: Sequence<suspend () -> Unit> =
                films.asSequence().map<VodItem, suspend () -> Unit> { m -> suspend { check(m.key, false, m.name, m.year, m.tmdbId, (m.key in filmKidsCat)) } } +
                    series.asSequence().map<SeriesItem, suspend () -> Unit> { sItem -> suspend { check(sItem.key, true, sItem.name, sItem.year, sItem.tmdbId, (sItem.key in seriesKidsCat)) } }
            for (chunk in work.chunked(2)) {
                Background.awaitQuiet()
                kotlinx.coroutines.coroutineScope {
                    chunk.map { job ->
                        async {
                            try { job() } catch (e: java.io.IOException) {
                                if (e.message?.contains("429") == true) backoff = 10_000
                            }
                        }
                    }.forEach { it.await() }
                }
                done += chunk.size
                sinceSave += chunk.size
                sinceRebuild += chunk.size
                if (sinceSave >= 1_000) {
                    sinceSave = 0
                    saveVerdicts()
                    publish()
                    safe = safeCount()
                    // Collections fill in as films are checked, not only at the end.
                    if (sinceRebuild >= 3_000) { sinceRebuild = 0; runCatching { buildCollections(cat, force = true) } }
                }
                _kidsCheck.value = Triple(done, total, safe)
                // A few titles a second at most, low priority, and only while the remote is still.
                kotlinx.coroutines.delay(if (backoff > 0) backoff.also { backoff = 0 } else Background.pace())
            }
            completed = true
        } finally {
            saveVerdicts()
            publish()
            _kidsCheck.value = Triple(done, total, safeCount())
        }
        // Every film now has its collection on record: rebuild collections from it.
        if (completed) runCatching { buildCollections(cat, force = true) }
    }

    // ---------------------------------------------------------------- genres

    /** TMDB genre ids of a title: from the library check, else the provider's own genre text. */
    private fun genresOf(key: String, tv: Boolean, providerGenre: String?): Set<Int> {
        verdicts[key]?.split('|')?.getOrNull(5)?.takeIf { it.isNotBlank() }?.let { g ->
            return g.split(',').mapNotNullTo(HashSet()) { it.toIntOrNull() }
        }
        return providerGenreIds(tv, providerGenre)
    }

    /** How many titles this profile can see in each genre (for the genre tiles). */
    suspend fun genreCounts(tv: Boolean, cat: Catalogue): Map<Int, Int> = withContext(Dispatchers.Default) {
        loadVerdicts()
        val counts = HashMap<Int, Int>()
        if (tv) cat.series.forEach { s -> genresOf(s.key, true, s.genre).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        else cat.movies.forEach { m -> genresOf(m.key, false, null).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        counts
    }

    /**
     * Everything this profile can see in a genre, most popular first: TMDB's most popular titles in
     * that genre that you have, then every other title the library check (or provider) puts in it.
     */
    suspend fun genreTitles(tv: Boolean, genreId: Int, cat: Catalogue): List<String> = withContext(Dispatchers.Default) {
        loadVerdicts()
        val score = LinkedHashMap<String, Double>()
        if (tv) cat.series.forEach { s -> if (genreId in genresOf(s.key, true, s.genre)) score[s.key] = popularityOf(s.key) }
        else cat.movies.forEach { m -> if (genreId in genresOf(m.key, false, null)) score[m.key] = popularityOf(m.key) }
        val client = tmdbClient()
        if (client != null && !com.bscott.glasstv.PreviewMode.enabled) {
            val matcher = matcherOf(cat)
            val popular = withContext(Dispatchers.IO) {
                runCatching { client.discover(tv, mapOf("with_genres" to "$genreId", "sort_by" to "popularity.desc", "vote_count.gte" to "20"), 5) }.getOrDefault(emptyList())
            }
            popular.forEachIndexed { i, t ->
                val key = if (tv) matcher.series(t)?.key else matcher.movie(t)?.key
                if (key != null) score[key] = maxOf(score[key] ?: 0.0, 100_000.0 - i)
            }
        }
        score.entries.sortedByDescending { it.value }.map { it.key }
    }

    private val genreArtCache = java.util.concurrent.ConcurrentHashMap<String, Map<Int, String>>()

    /** Screenshot tests: genre tile pictures to use instead of asking TMDB. */
    @Volatile var genreArtForPreview: Map<Int, String>? = null

    /**
     * A wide picture for each genre tile: the most popular title in that genre that you have (TMDB
     * discover, same first page the genre page uses, cached a week), else TMDB's most popular one.
     * Never the same picture on two tiles.
     */
    suspend fun genreArt(tv: Boolean, cat: Catalogue): Map<Int, String> = withContext(Dispatchers.IO) {
        genreArtForPreview?.let { return@withContext it }
        if (com.bscott.glasstv.PreviewMode.enabled) return@withContext emptyMap()
        val client = tmdbClient() ?: return@withContext emptyMap()
        val sig = "$tv|${if (tv) cat.series.size else cat.movies.size}"
        genreArtCache[sig]?.let { return@withContext it }
        val matcher = matcherOf(cat)
        val used = HashSet<String>()
        val out = LinkedHashMap<Int, String>()
        for ((gid, _) in if (tv) TV_GENRES else MOVIE_GENRES) {
            val list = runCatching {
                client.discover(tv, mapOf("with_genres" to "$gid", "sort_by" to "popularity.desc", "vote_count.gte" to "20"), 1)
            }.getOrDefault(emptyList()).filter { it.backdrop != null }
            val owned = list.filter { t -> (if (tv) matcher.series(t) else matcher.movie(t)) != null }
            val pick = (owned + list).firstOrNull { it.backdrop !in used } ?: continue
            used.add(pick.backdrop!!)
            out[gid] = pick.backdrop
        }
        if (out.isNotEmpty()) genreArtCache[sig] = out
        out
    }

    // ---------------------------------------------------------------- age ratings

    private val ratingCache = java.util.concurrent.ConcurrentHashMap<String, String>() // key -> rating, "" = none

    /** An age rating already known (from the kids check or an earlier lookup), without asking TMDB. */
    fun knownAgeRating(key: String): String? =
        ratingCache[key]?.ifEmpty { null } ?: verdicts[key]?.split('|')?.getOrNull(4)?.ifEmpty { null }

    /** Age rating for a film or series (UK first, US otherwise); one cached TMDB request at most. */
    suspend fun ageRating(tv: Boolean, key: String, tmdbId: Int?, name: String, year: String?): String? = withContext(Dispatchers.IO) {
        ratingCache[key]?.let { return@withContext it.ifEmpty { null } }
        loadVerdicts()
        verdicts[key]?.split('|')?.getOrNull(4)?.takeIf { it.isNotEmpty() }?.let { ratingCache[key] = it; return@withContext it }
        val client = tmdbClient() ?: return@withContext null
        val id = tmdbId ?: _tmdb.value[key]?.id ?: runCatching { client.findId(tv, name, year) }.getOrNull()
        val r = id?.let { runCatching { if (tv) client.tvFacts(it) else client.movieFacts(it) }.getOrNull()?.rating }
        ratingCache[key] = r.orEmpty()
        r
    }

    fun setAgeRatingForPreview(key: String, rating: String) { ratingCache[key] = rating }

    // ---------------------------------------------------------------- film collections

    private val _collections = MutableStateFlow<List<FilmCollection>>(emptyList())
    /** Film series you have at least two parts of, most popular first. */
    val collections: StateFlow<List<FilmCollection>> = _collections
    private val collectionsFile = File(context.filesDir, "collections-v2.json")

    fun collectionOf(filmKey: String): FilmCollection? = _collections.value.firstOrNull { filmKey in it.filmKeys }

    /** Which collection each film is in (-1 none), remembered so a rebuild only looks up new films. */
    private val filmCollections = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val filmCollectionsFile = File(context.filesDir, "film-collections-v1.json")
    private var filmCollectionsLoaded = false

    private fun loadFilmCollections() {
        if (filmCollectionsLoaded) return
        filmCollectionsLoaded = true
        runCatching { val o = org.json.JSONObject(filmCollectionsFile.readText()); o.keys().forEach { k -> filmCollections[k] = o.getInt(k) } }
    }

    private fun saveFilmCollections() {
        runCatching {
            val o = org.json.JSONObject()
            filmCollections.forEach { (k, v) -> o.put(k, v) }
            filmCollectionsFile.writeText(o.toString())
        }
    }

    private fun watchCollections() = scope.launch {
        _catalogue.map { it.movies }.distinctUntilChanged { a, b -> a === b }.collectLatest { movies ->
            if (movies.isEmpty()) return@collectLatest
            kotlinx.coroutines.delay(6_000) // let the library and its artwork settle first
            runCatching { buildCollections(_catalogue.value.withoutGuide()) }.onFailure { Diag.log("Collections", it.message ?: "failed") }
        }
    }

    private suspend fun buildCollections(cat: Catalogue, force: Boolean = false): Unit = withContext(Background.dispatcher) {
        val sig = "${cat.movies.size}/${providersSig().hashCode()}"
        val saved = runCatching {
            val o = org.json.JSONObject(collectionsFile.readText())
            // Reused for a week even if the library has changed a little since (it's rebuilt after).
            if (o.optString("sig") != sig && System.currentTimeMillis() - o.optLong("at") > 7L * 24 * 60 * 60 * 1000) null else {
                val a = o.getJSONArray("list")
                (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    FilmCollection(c.getInt("id"), c.getString("name"), c.optString("overview").ifBlank { null },
                        c.optString("poster").ifBlank { null }, c.optString("backdrop").ifBlank { null }, c.getJSONArray("films").strings())
                } to o.optLong("at")
            }
        }.getOrNull()
        if (saved != null) {
            _collections.value = saved.first
            if (!force && System.currentTimeMillis() - saved.second < 7L * 24 * 60 * 60 * 1000) return@withContext
        }
        val client = tmdbClient() ?: return@withContext
        Background.awaitQuiet()
        // The library check looks every film up anyway (collection included): use what it has
        // found (it rebuilds collections as it goes) instead of asking twice.
        val kidsChecking = store.backgroundChecks
        // Which collections do your (newest 2,000 identified) films belong to?
        val films = cat.movies.asSequence()
            .mapNotNull { m -> (m.tmdbId ?: _tmdb.value[m.key]?.id)?.let { m to it } }
            .sortedByDescending { it.first.year?.toIntOrNull() ?: 0 }
            .take(2_000).toList()
        val ids = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        // Films the kids check has already looked at carry their collection; only the rest need a request.
        loadVerdicts()
        loadFilmCollections()
        cat.movies.forEach { m -> (verdictCollection(m.key) ?: filmCollections[m.key])?.takeIf { it > 0 }?.let(ids::add) }
        val toFetch = if (kidsChecking) emptyList() else films.filter { verdictCollection(it.first.key) == null && !filmCollections.containsKey(it.first.key) }
        for (chunk in toFetch.chunked(2)) {
            Background.awaitQuiet()
            kotlinx.coroutines.coroutineScope {
                chunk.map { (m, id) ->
                    async {
                        val c = runCatching { client.movieCollection(id) }.getOrElse { return@async }
                        filmCollections[m.key] = c?.id ?: -1
                        c?.let { ids.add(it.id) }
                    }
                }.forEach { it.await() }
            }
            kotlinx.coroutines.delay(Background.pace())
        }
        saveFilmCollections()
        // Then every part of those collections that you have (older parts included).
        val matcher = matcherOf(cat)
        val found = java.util.concurrent.ConcurrentLinkedQueue<Pair<FilmCollection, Double>>()
        for (chunk in ids.toList().chunked(3)) {
            Background.awaitQuiet()
            kotlinx.coroutines.coroutineScope {
                chunk.map { cid ->
                    async {
                        val info = runCatching { client.collection(cid) }.getOrNull() ?: return@async
                        val keys = info.parts.mapNotNull { matcher.movieStrict(it)?.key }.distinct()
                        if (keys.size >= 2) found.add(FilmCollection(info.id, info.name, info.overview, info.poster, info.backdrop, keys) to info.popularity)
                    }
                }.forEach { it.await() }
            }
        }
        // Shared universes (TMDB keyword tags), in release order: Marvel, DC, Wizarding World…
        val universes = ArrayList<FilmCollection>()
        for ((uid, title, keyword) in UNIVERSES) {
            val kw = runCatching { client.keywordId(keyword) }.getOrNull() ?: continue
            val films = runCatching {
                client.discover(false, mapOf("with_keywords" to "$kw", "sort_by" to "primary_release_date.asc", "vote_count.gte" to "200"), 5)
            }.getOrDefault(emptyList())
            val owned = films.mapNotNull { t -> matcher.movieStrict(t)?.let { it to t } }.distinctBy { it.first.key }
            if (owned.size >= 3) {
                val art = owned.firstNotNullOfOrNull { it.second.backdrop }
                universes.add(FilmCollection(uid, title, null, owned.first().second.poster, art, owned.map { it.first.key }))
            }
        }
        val list = (universes + found.sortedByDescending { it.second }.map { it.first }).distinctBy { it.id }
        _collections.value = list
        runCatching {
            collectionsFile.writeText(org.json.JSONObject().apply {
                put("sig", sig); put("at", System.currentTimeMillis())
                put("list", org.json.JSONArray().apply {
                    list.forEach { c ->
                        put(org.json.JSONObject().apply {
                            put("id", c.id); put("name", c.name); put("overview", c.overview ?: ""); put("poster", c.poster ?: "")
                            put("backdrop", c.backdrop ?: ""); put("films", org.json.JSONArray(c.filmKeys))
                        })
                    }
                })
            }.toString())
        }
    }

    private var loadJob: Job? = null
    private val m3uEpgUrls = HashMap<String, String>()

    fun newProviderId(): String = UUID.randomUUID().toString().take(8)

    // ---------------------------------------------------------------- saved library

    private val snapshotFile = File(context.filesDir, "library-v6.bin").also { listOf("library-v1.bin", "library-v2.bin", "library-v3.bin", "library-v4.bin", "library-v5.bin").forEach { File(context.filesDir, it).delete() } }

    private fun providersSig(): String =
        store.providers.value.joinToString("|") { "${it.id}/${it.type}/${it.url}/${it.username}/${it.liveFormat}/${it.epgUrl}" }

    /**
     * App start: show the saved library straight away (like other IPTV apps), then
     * refresh in the background only if it's getting old or the providers changed.
     */
    private var watchersStarted = false

    fun start() {
        if (!watchersStarted) {
            watchersStarted = true
            if (store.backgroundChecks) { watchKids(); watchCollections() }
            else {
                // Background checks off: show what's already been worked out, nothing more.
                scope.launch { runCatching { loadSavedCollectionsOnly() } }
                watchKidsLight()
            }
        }
        scope.launch(Background.dispatcher) {
            kotlinx.coroutines.delay(3 * 60_000L)
            Background.awaitQuiet()
            val freed = runCatching { cache.trim(250L * 1024 * 1024) }.getOrDefault(0L)
            if (freed > 1_000_000) Diag.log("Storage", "Cleared ${freed / 1_000_000} MB of old cached data")
        }
        loadJob?.cancel()
        loadJob = scope.launch { guarded { if (showSavedLibrary()) update() } }
    }

    /** When the library was last fetched from the provider (0 = never). */
    @Volatile private var libraryAt = 0L

    /**
     * Fetches the library now if there isn't one yet; otherwise waits until the remote has been
     * still for a while with nothing playing, then updates it on one low-priority thread. (It used
     * to start the moment Halo opened, alongside everything Home needs, which made the first minute
     * slow and could run the Fire Stick out of memory if you pressed play.)
     */
    private suspend fun update() {
        if (_catalogue.value.channels.isEmpty()) { load(force = false); return }
        Background.awaitRefreshMoment(System.currentTimeMillis() - libraryAt)
        withContext(Background.refreshDispatcher) { load(force = false) }
    }

    /** Halo came back on screen: update an old library (Halo can stay open in the background for days). */
    fun refreshIfDue() {
        if (loadJob?.isActive == true || libraryAt == 0L || System.currentTimeMillis() - libraryAt < SNAPSHOT_REFRESH_MS) return
        loadJob = scope.launch { guarded { update() } }
    }

    /**
     * Shows the saved library. Returns whether a refresh is due. A function of its own so the saved
     * copy is let go before the refresh starts (which can wait hours for playback to finish).
     */
    private fun showSavedLibrary(): Boolean {
        // Show the library as soon as it's read, before the (slow) guide part of the saved copy.
        val tidyPrefs0 = context.getSharedPreferences("halo-cache", Context.MODE_PRIVATE)
        var shownEarly = false
        val snap = readSnapshot { early ->
            if (early.providersSig == providersSig() && early.channels.isNotEmpty() &&
                tidyPrefs0.getString("snapshotTidy", null) == "${early.savedAt}:$TITLES_VERSION"
            ) {
                // Channels were saved with their logos already matched: no need to do all 41,000 again.
                _catalogue.value = Catalogue(
                    channels = early.channels, channelGroups = early.channelGroups,
                    movies = early.movies, movieCategories = early.movieCategories,
                    series = early.series, seriesCategories = early.seriesCategories,
                    epgLoading = true,
                )
                shownEarly = true
                _libraryLoaded.value = true
                logStartup(_catalogue.value)
            }
        }
        if (snap != null && snap.providersSig == providersSig() && snap.channels.isNotEmpty()) {
            libraryAt = snap.savedAt
            // Names/versions in the saved library are tidied once per saved copy (and again only
            // when the tidying rules change), not on every start: thousands of regex passes.
            val tidyKey = "${snap.savedAt}:$TITLES_VERSION"
            val tidyPrefs = context.getSharedPreferences("halo-cache", Context.MODE_PRIVATE)
            if (tidyPrefs.getString("snapshotTidy", null) == tidyKey) {
                val c = Catalogue(
                    channels = if (shownEarly) _catalogue.value.channels else snap.channels, channelGroups = snap.channelGroups,
                    movies = snap.movies, movieCategories = snap.movieCategories,
                    series = snap.series, seriesCategories = snap.seriesCategories,
                    epg = snap.epg, accounts = snap.accounts,
                )
                _catalogue.value = c
                _libraryLoaded.value = true
                logStartup(c)
                enrichInBackground(c)
                startTmdbRows()
                return System.currentTimeMillis() - snap.savedAt > SNAPSHOT_REFRESH_MS
            }
            val c = Catalogue(
                channels = withCleanLogos(snap.channels), channelGroups = snap.channelGroups,
                // Saved names from older versions are tidied here too (no wait for a refresh).
                movies = snap.movies.map { m ->
                    val n = ChannelMatcher.displayTitle(m.name)
                    val sorted = if (m.sources.size > 1) m.sources.sortedWith(versionOrder) else m.sources
                    if (n != m.name || sorted != m.sources) m.copy(name = n, sources = sorted) else m
                },
                movieCategories = snap.movieCategories,
                series = snap.series.map { s ->
                    val n = ChannelMatcher.displayTitle(s.name)
                    val v = if (s.versions.size > 1) s.versions.sortedWith(compareBy({ langRank(it.category) }, { -qualityRank(listOfNotNull(it.label, it.category).joinToString(" ")) })) else s.versions
                    when {
                        v !== s.versions && v != s.versions -> s.copy(name = n, versions = v, providerId = v.first().providerId, seriesId = v.first().seriesId, category = v.first().category)
                        n != s.name -> s.copy(name = n)
                        else -> s
                    }
                },
                seriesCategories = snap.seriesCategories,
                epg = snap.epg, accounts = snap.accounts,
            )
            _catalogue.value = c
            _libraryLoaded.value = true
            logStartup(c)
            enrichInBackground(c)
            startTmdbRows()
            // Keep the tidied copy (same saved time, so refresh timing is unchanged).
            saveSnapshot(c, snap.savedAt)
            return System.currentTimeMillis() - snap.savedAt > SNAPSHOT_REFRESH_MS
        }
        startTmdbRows()
        return true
    }

    private var startupLogged = false

    /** Diagnostics: how long from launch until the saved library was on screen. */
    private fun logStartup(c: Catalogue) {
        if (startupLogged) return
        startupLogged = true
        val ms = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        Diag.log("Start-up", "Library ready %.1fs after launch (%,d channels, %,d films, %,d series)".format(ms / 1000.0, c.channels.size, c.movies.size, c.series.size))
    }

    /**
     * Loading the library must never fail silently: whatever goes wrong is shown on Home (with a
     * hint to use Reload) and logged in Diagnostics, instead of leaving an empty screen.
     */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            val what = "${t.javaClass.simpleName}${t.message?.let { ": " + it.take(140) }.orEmpty()}"
            val where = t.stackTrace.firstOrNull { it.className.startsWith("com.bscott") }?.let { " · ${it.fileName}:${it.lineNumber}" }.orEmpty()
            Log.e(TAG, "Library load failed", t)
            if (_catalogue.value.channels.isNotEmpty()) {
                // An update failed: you still have the library from before, so just note it.
                Diag.log("Library", "Update stopped, kept the library you had: ${Diag.redact(what)}$where")
                _libraryLoaded.value = true
                _catalogue.update { it.copy(loading = false, epgLoading = false, status = "") }
                return
            }
            Diag.recordProblem("Library didn't load · ${Diag.redact(what)}$where")
            Diag.log("Library", "Load failed: ${Diag.redact(what)}$where")
            _libraryLoaded.value = true
            _catalogue.update {
                it.copy(loading = false, status = if (it.channels.isEmpty() && it.movies.isEmpty()) "Couldn't load your library" else it.status,
                    errors = it.errors + "Couldn't load: ${Diag.redact(what)}$where · Settings → Reload to try again")
            }
        }
    }

    private fun readSnapshot(onLibrary: ((Snapshot) -> Unit)? = null): Snapshot? = try {
        if (!snapshotFile.exists()) null
        else java.io.DataInputStream(java.io.BufferedInputStream(snapshotFile.inputStream(), 256 * 1024)).use { SnapshotCodec.read(it, onLibrary) }
    } catch (e: Throwable) { // includes running out of memory on a huge saved copy
        Log.w(TAG, "Saved library unreadable, reloading", e)
        Diag.log("Library", "Saved library unreadable, reloading (${e.message})")
        if (e !is OutOfMemoryError) snapshotFile.delete()
        null
    }

    private val snapshotLock = Any()

    private fun saveSnapshot(c: Catalogue, savedAt: Long = System.currentTimeMillis()) { synchronized(snapshotLock) {
        if (c.channels.isEmpty() && c.movies.isEmpty()) return
        try {
            val tmp = File(snapshotFile.path + ".tmp")
            java.io.DataOutputStream(java.io.BufferedOutputStream(tmp.outputStream(), 256 * 1024)).use {
                SnapshotCodec.write(
                    it,
                    Snapshot(
                        savedAt, providersSig(), c.channels, c.channelGroups,
                        c.movies, c.movieCategories, c.series, c.seriesCategories, c.epg, c.accounts,
                    ),
                )
            }
            if (!tmp.renameTo(snapshotFile)) { snapshotFile.delete(); tmp.renameTo(snapshotFile) }
            // Lists saved here are already tidy (parsers and merges apply the same rules).
            context.getSharedPreferences("halo-cache", Context.MODE_PRIVATE).edit()
                .putString("snapshotTidy", "$savedAt:$TITLES_VERSION").apply()
        } catch (e: Throwable) { // a full disk, or out of memory: keep the previous saved copy
            Log.w(TAG, "Could not save library", e)
            Diag.log("Library", "Couldn't save the library: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            runCatching { File(snapshotFile.path + ".tmp").delete() }
        }
    } }

    fun refresh(force: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch { guarded { load(force) } }
    }

    /** Checks a provider can be reached before saving it. Returns an error message or null. */
    suspend fun testProvider(cfg: ProviderConfig): String? = withContext(Dispatchers.IO) {
        try {
            when (cfg.type) {
                ProviderType.XTREAM -> XtreamClient(cfg, cache).verify()
                ProviderType.M3U -> {
                    val f = cache.fetch(cfg.url.trim(), cfg.userAgent, 0, force = true)
                    val head = DiskCache.openMaybeGzip(f).bufferedReader().use { it.readLine() }.orEmpty()
                    if (!head.contains("#EXTM3U") && !head.contains("#EXTINF")) return@withContext "That URL is not an M3U playlist"
                }
            }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private suspend fun load(force: Boolean) {
        val providers = store.providers.value
        if (providers.isEmpty()) {
            _catalogue.value = Catalogue(status = "Add a provider in Settings")
            _libraryLoaded.value = true
            return
        }
        val hadLibrary = _catalogue.value.channels.isNotEmpty()
        updateBetweenPlayback(hadLibrary, force) { f -> loadLibrary(providers, f, hadLibrary) }
        _libraryLoaded.value = true
        enrichInBackground(_catalogue.value)
        updateBetweenPlayback(hadLibrary, force) { f -> loadEpg(providers, _catalogue.value.channels, f) }
        libraryAt = System.currentTimeMillis()
        val rt = Runtime.getRuntime()
        Diag.log("Memory", "Library updated: ${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} of ${rt.maxMemory() / 1_048_576} MB in use")
    }

    /**
     * Runs part of a library update. If you already have a library it never runs alongside playback:
     * starting a video stops the update and drops everything it had in memory (a second copy of the
     * library), and it starts again, from the downloaded files, once playback ends.
     */
    private suspend fun updateBetweenPlayback(hadLibrary: Boolean, force: Boolean, part: suspend (Boolean) -> Unit) {
        if (!hadLibrary) { part(force); return }
        var f = force
        while (true) {
            Background.awaitNoPlayback()
            if (Background.unlessPlaybackStarts { part(f) }) return
            f = false
            // Not the moment the video ends either: you're probably choosing the next one.
            Background.awaitRefreshMoment(System.currentTimeMillis() - libraryAt)
            _catalogue.update { it.copy(loading = false, status = "") }
        }
    }

    private suspend fun loadLibrary(providers: List<ProviderConfig>, force: Boolean, hadLibrary: Boolean) {
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        /** Stops long parsing loops as soon as the update is cancelled. */
        fun stopIfCancelled() { if (job?.isActive == false) throw kotlinx.coroutines.CancellationException("Update stopped") }
        val old = _catalogue.value.withoutGuide()
        val oldFilms = old.movieByKey
        val oldSeries = old.seriesByKey
        _catalogue.update { it.copy(loading = !hadLibrary, status = if (hadLibrary) "Updating…" else "Loading channels…", errors = emptyList()) }

        val errors = ArrayList<String>()
        val accounts = HashMap<String, AccountInfo>()
        val liveByProvider = ArrayList<Pair<ProviderConfig, List<RawChannel>>>()
        val allMovies = ArrayList<VodItem>()
        val allSeries = ArrayList<SeriesItem>()
        var filmsFailed = false
        var seriesFailed = false

        for (cfg in providers) {
            _catalogue.update { it.copy(status = "Loading ${cfg.name}…") }
            try {
                when (cfg.type) {
                    ProviderType.XTREAM -> {
                        val x = XtreamClient(cfg, cache)
                        runCatching { x.accountInfo() }.getOrNull()?.let { info ->
                            accounts[cfg.id] = info
                            x.liveFormat = info.liveFormat(cfg.liveFormat)
                            if (!info.active) errors.add("${cfg.name}: account is ${info.status}")
                        }
                        liveByProvider.add(cfg to x.liveChannels(force))
                        runCatching { allMovies.addAll(x.movies(force) { n -> stopIfCancelled(); oldFilms[n.key]?.takeIf { it == n } ?: n }) }
                            .onFailure {
                                if (it is kotlinx.coroutines.CancellationException) throw it
                                filmsFailed = true
                                val why = "${it.javaClass.simpleName}${it.message?.let { m -> ": $m" }.orEmpty()}"
                                errors.add("${cfg.name}: films unavailable ($why)")
                                Diag.log("Library", Diag.redact("${cfg.name}: films unavailable ($why)"))
                            }
                        runCatching { allSeries.addAll(x.series(force) { n -> stopIfCancelled(); oldSeries[n.key]?.takeIf { it == n } ?: n }) }
                            .onFailure {
                                if (it is kotlinx.coroutines.CancellationException) throw it
                                seriesFailed = true
                                val why = "${it.javaClass.simpleName}${it.message?.let { m -> ": $m" }.orEmpty()}"
                                errors.add("${cfg.name}: series unavailable ($why)")
                                Diag.log("Library", Diag.redact("${cfg.name}: series unavailable ($why)"))
                            }
                    }
                    ProviderType.M3U -> {
                        val f = cache.fetch(cfg.url.trim(), cfg.userAgent, XtreamClient.CACHE_MS, force)
                        val result = DiskCache.openMaybeGzip(f).bufferedReader().use { M3uParser.parse(it, cfg) }
                        liveByProvider.add(cfg to result.channels)
                        allMovies.addAll(result.movies)
                        allSeries.addAll(result.series)
                        result.epgUrl?.let { m3uEpgUrls[cfg.id] = it }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                // With a library already on screen: stop here and keep it. Without: show what came through.
                if (hadLibrary) throw e
                Log.w(TAG, "Provider ${cfg.name} too big", e)
                errors.add("${cfg.name}: too big for this device's memory")
                Diag.log("Library", "${cfg.name}: ran out of memory while loading")
            } catch (e: Exception) {
                Log.w(TAG, "Provider ${cfg.name} failed", e)
                errors.add("${cfg.name}: ${e.message ?: "could not load"}")
                Diag.log("Library", "${cfg.name}: ${e.message ?: "could not load"}")
            }
        }

        stopIfCancelled()
        val fresh = withCleanLogos(ChannelMatcher.merge(liveByProvider))
        // The provider didn't answer: keep your channels (as for films and series below). Not if they
        // came from a provider you've since removed.
        val ids = providers.mapTo(HashSet()) { it.id }
        val keepChannels = fresh.isEmpty() && old.channels.firstOrNull()?.sources?.any { it.providerId in ids } == true
        if (keepChannels) Diag.log("Library", "Channels didn't come through this time – kept the ${old.channels.size} you had")
        val channels = if (keepChannels) old.channels else reuseItems(old.channels, old.channelByKey, fresh) { it.key }
        val groups = channels.mapNotNull { it.group }.distinct()
        // A refresh that couldn't fetch films/series keeps the ones you already had, instead of
        // replacing your library with nothing (and saving that).
        // (An empty answer counts too: providers sometimes return [] when the films server is down.)
        val keepFilms = (filmsFailed || allMovies.isEmpty()) && old.movies.isNotEmpty()
        val keepSeries = (seriesFailed || allSeries.isEmpty()) && old.series.isNotEmpty()
        if (keepFilms) Diag.log("Library", "Films didn't come through this time – kept the ${old.movies.size} you had")
        if (keepSeries) Diag.log("Library", "Series didn't come through this time – kept the ${old.series.size} you had")
        stopIfCancelled()
        val movies = if (keepFilms) old.movies else reuseItems(old.movies, oldFilms, mergeMovies(allMovies, ::stopIfCancelled)) { it.key }
        stopIfCancelled()
        val series = if (keepSeries) old.series else reuseItems(old.series, oldSeries, mergeSeries(allSeries, ::stopIfCancelled)) { it.key }
        stopIfCancelled()

        _catalogue.value = Catalogue(
            loading = false,
            status = if (channels.isEmpty() && errors.isNotEmpty()) "Couldn't load any channels" else "",
            errors = errors,
            channels = channels,
            channelGroups = groups,
            movies = movies,
            movieCategories = movies.mapNotNull { it.category }.distinct(),
            series = series,
            seriesCategories = series.mapNotNull { it.category }.distinct(),
            epgLoading = true,
            accounts = accounts,
            epg = _catalogue.value.epg,
        )
    }

    /** Same film on several providers → one item, sources in provider priority order. */
    /**
     * One entry per film: copies with the same cleaned title + year (or the same TMDB id) become
     * versions of it. Versions are ordered English/untagged first, then best quality first, so
     * Play picks the best one and the player fails over through the rest.
     */
    private fun mergeMovies(all: List<VodItem>, check: () -> Unit = {}): List<VodItem> {
        val map = LinkedHashMap<String, VodItem>()
        val byTmdb = HashMap<Int, String>()
        for (m in all) {
            check()
            val key = m.tmdbId?.let { byTmdb[it] } ?: m.key
            val existing = map[key]
            map[key] = if (existing == null) m else existing.copy(
                sources = existing.sources + m.sources,
                poster = existing.poster ?: m.poster,
                rating = existing.rating ?: m.rating,
                tmdbId = existing.tmdbId ?: m.tmdbId,
                added = maxOf(existing.added, m.added),
            )
            m.tmdbId?.let { byTmdb.putIfAbsent(it, key) }
        }
        return map.values.map { m -> if (m.sources.size > 1) m.copy(sources = m.sources.sortedWith(versionOrder)) else m }
            .sortedByDescending { it.added }
    }

    /** Same for series: copies become [SeriesItem.versions]; the first (best) one is shown. */
    private fun mergeSeries(all: List<SeriesItem>, check: () -> Unit = {}): List<SeriesItem> {
        val map = LinkedHashMap<String, SeriesItem>()
        val byTmdb = HashMap<Int, String>()
        for (s in all) {
            check()
            val key = s.tmdbId?.let { byTmdb[it] } ?: s.key
            val existing = map[key]
            map[key] = if (existing == null) s else existing.copy(
                versions = existing.versions + s.versions,
                cover = existing.cover ?: s.cover, backdrop = existing.backdrop ?: s.backdrop,
                plot = existing.plot ?: s.plot, genre = existing.genre ?: s.genre, year = existing.year ?: s.year,
                rating = existing.rating ?: s.rating, tmdbId = existing.tmdbId ?: s.tmdbId,
                added = maxOf(existing.added, s.added),
            )
            s.tmdbId?.let { byTmdb.putIfAbsent(it, key) }
        }
        return map.values.map { s ->
            if (s.versions.size <= 1) s else {
                val v = s.versions.sortedWith(compareBy({ langRank(it.category) }, { -qualityRank(listOfNotNull(it.label, it.category).joinToString(" ")) }))
                s.copy(versions = v, providerId = v.first().providerId, seriesId = v.first().seriesId, category = v.first().category)
            }
        }.sortedByDescending { it.added }
    }

    /** English and untagged versions are equal; only another language goes behind. */
    private fun langRank(category: String?): Int {
        val l = Languages.detect(category)
        return if (l in Languages.ENGLISH || l == Languages.NONE) 0 else 1
    }

    /** 4K/UHD/2160p > FHD/1080p > HD/720p > anything else (from the version label and category). */
    private fun qualityRank(label: String?): Int {
        val l = label.orEmpty().lowercase()
        return when {
            QUALITY_4K.containsMatchIn(l) -> 3
            QUALITY_FHD.containsMatchIn(l) -> 2
            QUALITY_HD.containsMatchIn(l) -> 1
            else -> 0
        }
    }

    /** Best quality first (in your language), so Play starts the highest-quality version. */
    private val versionOrder = compareBy<StreamSource>({ langRank(it.category) }, { -qualityRank(listOfNotNull(it.label, it.category).joinToString(" ")) })

    private suspend fun loadEpg(providers: List<ProviderConfig>, channels: List<Channel>, force: Boolean) {
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        val now = System.currentTimeMillis()
        val parser = XmltvParser(
            from = now - 6 * XtreamClient.HOUR,
            to = now + 24 * XtreamClient.HOUR, // a day ahead (was 36h): the guide is the biggest thing in memory after the library
            wantedIds = channels.flatMap { ch -> ch.epgIds.map { it.lowercase() } }.toHashSet(),
            wantedNames = channels.map { it.key }.toHashSet(),
        )
        val programmes = HashMap<String, MutableList<Programme>>()
        val names = HashMap<String, String>()
        val icons = HashMap<String, String>()

        val urls = providers.mapNotNull { cfg ->
            val url = cfg.epgUrl.trim().ifEmpty {
                when (cfg.type) {
                    ProviderType.XTREAM -> XtreamClient(cfg, cache).xmltvUrl
                    ProviderType.M3U -> m3uEpgUrls[cfg.id].orEmpty()
                }
            }
            if (url.isBlank()) null else url to cfg
        }.distinctBy { it.first }

        val epgNotes = ArrayList<String>()
        for ((url, cfg) in urls) {
            _catalogue.update { it.copy(status = "Loading guide from ${cfg.name}…") }
            try {
                // Use the player identity that streams have worked with, if we've learnt one.
                val ua = store.workingUserAgent(cfg.id) ?: cfg.userAgent
                val f = cache.fetch(url, ua, 8 * XtreamClient.HOUR, force)
                DiskCache.openMaybeGzip(f).use { input ->
                    val xpp = Xml.newPullParser()
                    xpp.setInput(input, null)
                    val local = HashMap<String, MutableList<Programme>>()
                    parser.parse(xpp, local, names, icons) {
                        if (job?.isActive == false) throw kotlinx.coroutines.CancellationException("Update stopped")
                    }
                    // Earlier (higher-priority) providers win for the same EPG id.
                    local.forEach { (id, list) -> programmes.putIfAbsent(id, list) }
                    if (local.isEmpty()) epgNotes.add("${cfg.name} guide: no listings matched your channels (${f.length() / 1024} KB file)")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "EPG ${cfg.name} failed", e)
                epgNotes.add("${cfg.name} guide failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "EPG ${cfg.name} too big", e)
                epgNotes.add("${cfg.name} guide is too big for this device – using per-channel listings instead")
            }
        }

        val byChannel = HashMap<String, List<Programme>>()
        // Guide icons for channels that have no logo yet (collection and provider both missing).
        val chIcons = HashMap<String, String>()
        for (ch in channels) {
            val ids = ch.epgIds.map { it.lowercase() } + listOfNotNull(names[ch.key])
            if (ch.logo.isNullOrBlank()) ids.firstNotNullOfOrNull { icons[it] }?.let { chIcons[ch.key] = it }
            val list = ids.firstNotNullOfOrNull { id -> programmes[id]?.takeIf { it.isNotEmpty() } } ?: continue
            byChannel[ch.key] = list.sortedBy { it.start }.distinctBy { it.start }
        }
        if (chIcons.isNotEmpty() || icons.isNotEmpty()) {
            ChannelLogos.epgIcons.putAll(chIcons)
            saveEpgIcons(HashMap(ChannelLogos.epgIcons))
            Diag.log("Guide", "Logos from the guide for ${chIcons.size} channels without one")
        }
        _catalogue.update { c ->
            val withIcons = if (chIcons.isEmpty()) c.channels else c.channels.map { ch ->
                if (ch.logo.isNullOrBlank()) chIcons[ch.key]?.let { ch.copy(logo = it) } ?: ch else ch
            }
            c.copy(channels = withIcons, epg = byChannel, epgLoading = false, status = "", errors = c.errors + epgNotes)
        }
        epgNotes.forEach { Diag.log("Guide", it) }
        saveSnapshot(_catalogue.value)
    }

    // ---------------------------------------------------------------- per-channel listings (fallback)

    private val shortEpgLimit = kotlinx.coroutines.sync.Semaphore(3)
    private val shortEpgAsked = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * When the full guide is missing for a channel, ask the Xtream provider for just that
     * channel's next few programmes (what other apps show in their channel lists).
     */
    // Short-guide results arrive one channel at a time while you scroll; publishing each one
    // copied the whole library and refreshed every screen. Collect them and publish together.
    private val pendingShortEpg = java.util.concurrent.ConcurrentHashMap<String, List<Programme>>()
    private var shortEpgFlush: Job? = null

    private fun queueShortEpg(key: String, list: List<Programme>) {
        pendingShortEpg[key] = list
        if (shortEpgFlush?.isActive == true) return
        shortEpgFlush = scope.launch {
            kotlinx.coroutines.delay(500)
            val batch = HashMap(pendingShortEpg)
            batch.keys.forEach { pendingShortEpg.remove(it) }
            if (batch.isNotEmpty()) _catalogue.update { it.copy(epg = it.epg + batch) }
        }
    }

    fun requestShortEpg(ch: Channel) {
        if (_catalogue.value.epg[ch.key]?.any { it.end > System.currentTimeMillis() } == true) return
        if (!shortEpgAsked.add(ch.key)) return
        scope.launch {
            shortEpgLimit.acquire()
            try {
                val providers = store.providers.value.associateBy { it.id }
                for (src in ch.sources) {
                    val cfg = providers[src.providerId]?.takeIf { it.type == ProviderType.XTREAM } ?: continue
                    val id = Regex("""/live/[^/]+/[^/]+/(\d+)\.""").find(src.url)?.groupValues?.get(1) ?: continue
                    val list = runCatching { XtreamClient(cfg, cache).shortEpg(id) }.getOrNull().orEmpty()
                    if (list.isNotEmpty()) {
                        queueShortEpg(ch.key, list)
                        break
                    }
                }
            } finally {
                shortEpgLimit.release()
            }
        }
    }

    suspend fun movieDetail(item: VodItem): MovieDetail = withContext(Dispatchers.IO) {
        val cfg = store.providers.value.firstOrNull { it.id == item.providerId }
        if (cfg == null || cfg.type != ProviderType.XTREAM || item.streamId == null) {
            MovieDetail(item, null, null, item.year, null, null, null, null)
        } else {
            runCatching { XtreamClient(cfg, cache).movieDetail(item) }
                .getOrElse { MovieDetail(item, null, null, item.year, null, null, null, null) }
        }
    }

    suspend fun seriesDetail(item: SeriesItem): SeriesDetail = withContext(Dispatchers.IO) {
        item.m3uEpisodes?.let { eps ->
            return@withContext SeriesDetail(
                item, item.plot, item.genre, item.year, item.backdrop, uniqueEpisodes(eps).groupBy { it.season }.toSortedMap(),
                eps.groupBy { it.season }.mapValues { (_, l) -> missingNumbers(l.map { it.episode }) }.filterValues { it.isNotEmpty() },
            )
        }
        val cfg = store.providers.value.firstOrNull { it.id == item.providerId }
            ?: return@withContext SeriesDetail(item, item.plot, item.genre, item.year, item.backdrop, emptyMap())
        val d = XtreamClient(cfg, cache).seriesDetail(item)
        d.copy(seasons = d.seasons.mapValues { (_, eps) -> uniqueEpisodes(eps) })
    }

    fun clearCache() = cache.clear()

    // ---------------------------------------------------------------- skip intro

    private val introDb by lazy { IntroDbClient(cache) }
    private val theIntroDb by lazy { TheIntroDbClient(cache) }

    /** Intro/recap/credits times for an episode, if the community database has them. */
    /**
     * Two community sources: TheIntroDB first (by TMDB id, largest dataset), then introdb.app
     * (by IMDb id) for anything the first doesn't have — each segment is taken from whichever has it.
     */
    suspend fun episodeSegments(series: SeriesItem?, tmdbId: Int?, season: Int, episode: Int, durationMs: Long? = null): EpisodeSegments? = withContext(Dispatchers.IO) {
        if (season <= 0 || episode <= 0) return@withContext null
        val id = tmdbId ?: series?.tmdbId ?: series?.let { runCatching { tmdbForSeries(it) }.getOrNull()?.id } ?: return@withContext null
        val a = runCatching { theIntroDb.episode(id, season, episode, durationMs) }.getOrNull()
        if (a != null && a.intro != null && a.outro != null) return@withContext a
        val b = tmdbClient()?.imdbId(true, id)?.let { imdb -> runCatching { introDb.episode(imdb, season, episode) }.getOrNull() }
        if (a == null) return@withContext b
        if (b == null) return@withContext a
        EpisodeSegments(a.intro ?: b.intro, a.recap ?: b.recap, a.outro ?: b.outro)
    }

    /** Series copy chosen on the series page (series key → provider series id), for this session. */
    val seriesVersionChoice = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The series as the chosen version (its own provider and episode list). */
    fun seriesAsChosen(item: SeriesItem): SeriesItem {
        val id = seriesVersionChoice[item.key] ?: return item
        val v = item.versions.firstOrNull { it.seriesId == id } ?: return item
        return item.copy(providerId = v.providerId, seriesId = v.seriesId, category = v.category)
    }

    /** The episode after [season]/[episode] in a series (next in the season, else first of the next). */
    // ---------------------------------------------------------------- online subtitles

    private val wyzie by lazy { WyzieClient(cache) }
    /** Key typed in Settings if any, else the one built in from the WYZIE_API_KEY GitHub secret. */
    fun wyzieKey(): String = store.wyzieKey.ifBlank { com.bscott.glasstv.BuildConfig.WYZIE_KEY }
    val hasSubtitleKey: Boolean get() = wyzieKey().isNotBlank()

    /** Two-letter code for the profile's subtitle language (English if none). */
    fun subtitleLanguage(): String {
        val c = store.preferredSubtitles?.lowercase()?.substringBefore('-')?.takeIf { it.isNotBlank() && it != "und" } ?: return "en"
        if (c.length == 2) return c
        return java.util.Locale.getISOLanguages().firstOrNull { runCatching { java.util.Locale(it).isO3Language }.getOrNull() == c } ?: "en"
    }

    /** Subtitles for a film ("movie") or an episode, best first. Throws with a readable message. */
    suspend fun onlineSubtitles(kind: String, refKey: String, season: Int, episode: Int): List<OnlineSub> = withContext(Dispatchers.IO) {
        val key = wyzieKey().ifBlank { throw java.io.IOException("Add a Wyzie Subs key in Settings") }
        val tv = kind == "episode"
        val cat = _catalogue.value
        val tmdbId = if (tv) cat.seriesByKey[refKey]?.let { s -> s.tmdbId ?: _tmdb.value[s.key]?.id ?: runCatching { tmdbForSeries(s) }.getOrNull()?.id }
        else cat.movieByKey[refKey]?.let { m -> m.tmdbId ?: _tmdb.value[m.key]?.id ?: runCatching { tmdbForMovie(m) }.getOrNull()?.id }
        tmdbId ?: throw java.io.IOException("Couldn't identify this title on TMDB")
        val id = tmdbClient()?.let { runCatching { it.imdbId(tv, tmdbId) }.getOrNull() } ?: tmdbId.toString()
        val found = wyzie.search(key, id, if (tv) season else null, if (tv) episode else null, subtitleLanguage())
        // Regular before SDH, then the most downloaded (usually the most common release timing).
        // Full subtitles before "forced" (foreign-parts-only) ones, regular before SDH, then most downloaded.
        found.sortedWith(compareBy<OnlineSub> { it.forced }.thenBy { it.hearingImpaired }.thenByDescending { it.downloads })
    }

    suspend fun loadSubtitle(sub: OnlineSub): List<Cue> = withContext(Dispatchers.IO) {
        try { wyzie.download(sub.url) } catch (e: java.io.IOException) { throw java.io.IOException("Couldn't download those subtitles") }
    }

    // ---------------------------------------------------------------- search by actor

    data class PersonResults(val name: String, val films: List<VodItem>, val series: List<SeriesItem>)

    /** Films and series in your library with the person searched for (TMDB). Null if no match. */
    suspend fun searchPerson(query: String, cat: Catalogue): PersonResults? = withContext(Dispatchers.IO) {
        val client = tmdbClient() ?: return@withContext null
        val p = runCatching { client.person(query) }.getOrNull() ?: return@withContext null
        val matcher = matcherOf(cat)
        val films = p.credits.filter { !it.tv }.mapNotNull { matcher.movie(it) }.distinctBy { it.key }.take(30)
        val series = p.credits.filter { it.tv }.mapNotNull { matcher.series(it) }.distinctBy { it.key }.take(30)
        if (films.isEmpty() && series.isEmpty()) null else PersonResults(p.name, films, series)
    }

    // ---------------------------------------------------------------- X-Ray (cast in the player)

    private var previewCast: List<CastMember>? = null
    fun setCastForPreview(list: List<CastMember>) { previewCast = list }

    /** Cast of what's playing: a film ("movie") or an episode (with its guest stars). */
    suspend fun castFor(kind: String, refKey: String, season: Int, episode: Int): List<CastMember> = withContext(Dispatchers.IO) {
        previewCast?.let { return@withContext it }
        val client = tmdbClient() ?: return@withContext emptyList()
        val tv = kind == "episode"
        val cat = _catalogue.value
        val id = if (tv) cat.seriesByKey[refKey]?.let { s -> s.tmdbId ?: _tmdb.value[s.key]?.id ?: runCatching { tmdbForSeries(s) }.getOrNull()?.id }
        else cat.movieByKey[refKey]?.let { m -> m.tmdbId ?: _tmdb.value[m.key]?.id ?: runCatching { tmdbForMovie(m) }.getOrNull()?.id }
        id ?: return@withContext emptyList()
        runCatching { client.cast(tv, id, season, episode) }.getOrDefault(emptyList())
    }

    /** Other films and series in your (visible) library with this person. */
    suspend fun personInLibrary(personId: Int, name: String, cat: Catalogue, exceptKey: String): PersonResults = withContext(Dispatchers.IO) {
        if (previewCast != null) return@withContext PersonResults(name, cat.movies.filter { it.key != exceptKey }.take(6), cat.series.filter { it.key != exceptKey }.take(3))
        val client = tmdbClient() ?: return@withContext PersonResults(name, emptyList(), emptyList())
        val credits = runCatching { client.personCredits(personId) }.getOrDefault(emptyList())
        val matcher = matcherOf(cat)
        PersonResults(
            name,
            credits.filter { !it.tv }.mapNotNull { matcher.movie(it) }.filter { it.key != exceptKey }.distinctBy { it.key }.take(20),
            credits.filter { it.tv }.mapNotNull { matcher.series(it) }.filter { it.key != exceptKey }.distinctBy { it.key }.take(20),
        )
    }

    // ---------------------------------------------------------------- personal Home rows

    data class UpNextItem(val series: SeriesItem, val episode: Episode)

    /**
     * Up next: for series whose latest watched episode is finished, the following episode
     * (including ones added since — new episodes show up here). Most recent first.
     */
    suspend fun upNext(cat: Catalogue, progress: Map<String, WatchProgress>, limit: Int = 12): List<UpNextItem> = withContext(Dispatchers.IO) {
        Background.settle() // up to 20 series pages to read: after Home is up, not while it's coming up
        val cutoff = System.currentTimeMillis() - 120L * 24 * 60 * 60 * 1000
        val latest = progress.values.asSequence()
            .filter { it.kind == "episode" && it.updatedAt > cutoff }
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.refKey }.take(20).toList()
        val out = ArrayList<UpNextItem>()
        for (w in latest) {
            if (out.size >= limit) break
            if (!w.watched) continue
            if (store.hiddenFromContinue(w.refKey, w.updatedAt)) continue
            val s = cat.seriesByKey[w.refKey] ?: continue
            val ep = runCatching { nextEpisode(s, w.season, w.episode) }.getOrNull() ?: continue
            if ((progress[ep.key]?.fraction ?: 0f) > 0.02f) continue
            out.add(UpNextItem(s, ep))
        }
        out
    }

    /** "Because you watched X": TMDB recommendations for your two latest titles, kept to what you have. */
    suspend fun becauseYouWatched(cat: Catalogue, progress: Map<String, WatchProgress>): List<TmdbRow> = withContext(Dispatchers.IO) {
        val client = tmdbClient() ?: return@withContext emptyList()
        Background.settle()
        val seen = progress.values.mapTo(HashSet()) { it.refKey }
        // Thumbs: liked titles lead ("Because you liked…"); disliked ones never seed and never appear.
        val ratings = store.ratings.value
        fun ratingOf(tv: Boolean, key: String) = ratings[(if (tv) "s:" else "f:") + key]?.first ?: 0
        val disliked = ratings.filterValues { it.first < 0 }.keys.mapTo(HashSet()) { it.substringAfter(':') }
        class Seed(val kind: String, val refKey: String, val liked: Boolean)
        val likedSeeds = ratings.entries.filter { it.value.first > 0 }.sortedByDescending { it.value.second }.take(8)
            .map { (id, _) -> Seed(if (id.startsWith("s:")) "episode" else "movie", id.substringAfter(':'), true) }
        val cutoff = System.currentTimeMillis() - 180L * 24 * 60 * 60 * 1000
        val watchedSeeds = progress.values.asSequence()
            .filter { it.kind != "catchup" && it.updatedAt > cutoff && (it.fraction >= 0.25f || it.watched) && ratingOf(it.kind == "episode", it.refKey) >= 0 }
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.refKey }
            .filter { w -> likedSeeds.none { it.refKey == w.refKey } }
            .take(15).map { Seed(it.kind, it.refKey, false) }.toList()
        if (likedSeeds.isEmpty() && watchedSeeds.isEmpty()) return@withContext emptyList()
        // Your latest title always gets a row; the others take turns, a different set each day.
        val first = watchedSeeds.firstOrNull() ?: likedSeeds.first()
        val rest = (likedSeeds + watchedSeeds).filter { it !== first }
        val day = (System.currentTimeMillis() / 86_400_000L).toInt()
        val rotated = if (rest.isEmpty()) rest else (rest.indices).map { rest[(it + day * 2) % rest.size] }
        val candidates = listOf(first) + rotated
        val matcher = matcherOf(cat)
        val rows = ArrayList<TmdbRow>()
        val usedKeys = HashSet<String>()
        for (w in candidates.take(8)) {
            if (rows.size >= 3) break
            byw(w.kind, w.refKey, w.liked, cat, client, matcher, seen, disliked, usedKeys)?.let { rows.add(it) }
        }
        rows
    }

    private suspend fun byw(
        kind: String, refKey: String, liked: Boolean, cat: Catalogue, client: TmdbClient, matcher: LibraryMatcher,
        seen: Set<String>, disliked: Set<String>, usedKeys: MutableSet<String>,
    ): TmdbRow? {
        return run {
            val tv = kind == "episode"
            val (name, id) = if (tv) {
                val s = cat.seriesByKey[refKey] ?: return@run null
                s.name to (s.tmdbId ?: _tmdb.value[s.key]?.id ?: runCatching { tmdbForSeries(s) }.getOrNull()?.id)
            } else {
                val m = cat.movieByKey[refKey] ?: return@run null
                m.name to (m.tmdbId ?: _tmdb.value[m.key]?.id ?: runCatching { tmdbForMovie(m) }.getOrNull()?.id)
            }
            id ?: return@run null
            val keys = HashSet<String>()
            val items = runCatching { client.recommendations(tv, id) }.getOrNull().orEmpty().mapNotNull { t ->
                val (key, title, year) = if (tv) matcher.series(t)?.let { Triple(it.key, it.name, it.year) } ?: return@mapNotNull null
                else matcher.movie(t)?.let { Triple(it.key, it.name, it.year) } ?: return@mapNotNull null
                if (key == refKey || key in seen || key in disliked || key in usedKeys || !keys.add(key)) return@mapNotNull null
                TmdbRowItem(key, tv, t.id, t.title.ifBlank { title }, t.year ?: year, t.rating, t.poster, t.backdrop)
            }.take(20)
            if (items.size < 4) null
            else {
                // Rows don't repeat each other's titles.
                usedKeys.addAll(items.take(8).map { it.key })
                TmdbRow("byw-$kind-$refKey", "Because you ${if (liked) "liked" else "watched"} ${ChannelMatcher.displayTitle(name)}", tv, items)
            }
        }
    }

    /** Sport on now: sport channels showing a live event (from the guide), one card per event. */
    fun liveSport(cat: Catalogue, favourites: Set<String>, now: Long = System.currentTimeMillis(), limit: Int = 16): List<Channel> {
        val out = ArrayList<Channel>()
        val events = HashSet<String>()
        val ordered = cat.channels.sortedByDescending { it.key in favourites }
        for (ch in ordered) {
            if (out.size >= limit) break
            if (!isSportChannel(ch)) continue
            val cur = cat.nowNext(ch, now).first ?: continue
            if (!LIVE_EVENT.containsMatchIn(cur.title)) continue
            if (events.add(ChannelMatcher.normalize(cur.title.replace(LIVE_WORD, "")))) out.add(ch)
        }
        return out
    }

    suspend fun nextEpisode(series: SeriesItem, season: Int, episode: Int): Episode? {
        val seasons = runCatching { seriesDetail(seriesAsChosen(series)) }.getOrNull()?.seasons ?: return null
        val ordered = seasons.toSortedMap().values.flatMap { eps -> eps.sortedBy { it.episode } }
        // The one after the last copy of this episode (some providers list an episode twice).
        val i = ordered.indexOfLast { it.season == season && it.episode == episode }
        return if (i >= 0) ordered.getOrNull(i + 1) else null
    }

    // ---------------------------------------------------------------- TMDB artwork

    private val _tmdb = MutableStateFlow<Map<String, TmdbInfo>>(emptyMap())
    /** TMDB details by VodItem/SeriesItem key, filled in as titles are looked up. */
    val tmdb: StateFlow<Map<String, TmdbInfo>> = _tmdb
    private val tmdbMisses = java.util.Collections.synchronizedSet(HashSet<String>())
    private var enrichJob: Job? = null

    /** Key from Settings if set, else the one built into the APK from the GitHub secret. */
    fun tmdbKey(): String = store.tmdbKey.ifBlank { com.bscott.glasstv.BuildConfig.TMDB_KEY }
    val tmdbFromBuild: Boolean get() = com.bscott.glasstv.BuildConfig.TMDB_KEY.isNotBlank()

    private fun tmdbClient(): TmdbClient? =
        tmdbKey().takeIf { it.isNotBlank() && !com.bscott.glasstv.PreviewMode.enabled }?.let { TmdbClient(it, cache) }

    /** Null when the key works, otherwise a readable problem. */
    suspend fun verifyTmdb(): String? = withContext(Dispatchers.IO) {
        val client = tmdbClient() ?: return@withContext "No TMDB key"
        client.verify()
    }

    suspend fun tmdbForMovie(item: VodItem): TmdbInfo? = withContext(Dispatchers.IO) {
        _tmdb.value[item.key]?.let { return@withContext it }
        if (item.key in tmdbMisses) return@withContext null
        val client = tmdbClient() ?: return@withContext null
        val info = runCatching { client.movie(item.name, item.year) }
            .onFailure { Log.w(TAG, "TMDB movie ${item.name}", it) }.getOrNull()
        remember(item.key, info)
    }

    suspend fun tmdbForSeries(item: SeriesItem): TmdbInfo? = withContext(Dispatchers.IO) {
        _tmdb.value[item.key]?.let { return@withContext it }
        if (item.key in tmdbMisses) return@withContext null
        val client = tmdbClient() ?: return@withContext null
        val info = runCatching { client.series(item.name, item.year) }
            .onFailure { Log.w(TAG, "TMDB series ${item.name}", it) }.getOrNull()
        remember(item.key, info)
    }

    suspend fun tmdbSeason(info: TmdbInfo, season: Int): List<TmdbEpisode> = withContext(Dispatchers.IO) {
        if (!info.tv) return@withContext emptyList()
        val client = tmdbClient() ?: return@withContext emptyList()
        runCatching { client.season(info.id, season) }.getOrDefault(emptyList())
    }

    /** After the key changes: forget earlier lookups (and failures) and look again. */
    fun resetTmdb() {
        tmdbMisses.clear()
        _tmdb.value = emptyMap()
        artCache.clear(); artMisses.clear()
        enrichInBackground(_catalogue.value)
        refreshTmdbRows(force = false)
    }

    // ------------------------------------------------------------ TMDB rows (trending, popular, genres)

    private val _tmdbLists = MutableStateFlow(TmdbLists())
    private val _tmdbRowsBusy = MutableStateFlow(false)
    val tmdbRowsBusy: StateFlow<Boolean> = _tmdbRowsBusy

    private val matcherLock = Any()

    private fun matcherOf(cat: Catalogue): LibraryMatcher {
        fun ready() = matchers.firstOrNull { it.first.first === cat.movies && it.first.second === cat.series }?.second
        // Built once, however many rows ask at the same time (never called from the interface thread).
        return ready() ?: synchronized(matcherLock) {
            ready() ?: LibraryMatcher(cat).also { matchers = (listOf((cat.movies to cat.series) to it) + matchers).take(2) }
        }
    }

    /** Rows matched against what this profile can see (hidden categories/languages respected). */
    val tmdbRows: StateFlow<TmdbRows> = combine(
        _tmdbLists,
        // Only when the films or series change: not for every guide or status update.
        visible.map { it.withoutGuide() }.distinctUntilChanged { a, b -> a.movies === b.movies && a.series === b.series },
    ) { lists, cat ->
        if (lists.defs.isEmpty() || (cat.movies.isEmpty() && cat.series.isEmpty())) return@combine TmdbRows(updatedAt = lists.updatedAt)
        buildTmdbRows(lists, matcherOf(cat))
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, TmdbRows())

    private var rowsJob: Job? = null

    /** Shows the saved lists straight away, then keeps them fresh while the app runs. */
    private fun startTmdbRows() {
        if (rowsJob?.isActive == true) return
        rowsJob = scope.launch {
            loadTmdbLists(cachedOnly = true, force = false)
            // Rows from last time are showing: check TMDB for newer ones once things are quiet.
            if (_tmdbLists.value.items.isNotEmpty()) { Background.settle(30_000); Background.awaitNoPlayback() }
            while (true) {
                loadTmdbLists(cachedOnly = false, force = false)
                kotlinx.coroutines.delay(60 * 60 * 1000L) // only lists past their refresh age are fetched again
            }
        }
    }

    /** Settings → Refresh now (or after the TMDB key changes). */
    fun refreshTmdbRows(force: Boolean = true) {
        rowsJob?.cancel()
        rowsJob = scope.launch {
            loadTmdbLists(cachedOnly = false, force = force)
            while (true) {
                kotlinx.coroutines.delay(60 * 60 * 1000L)
                loadTmdbLists(cachedOnly = false, force = false)
            }
        }
    }

    private suspend fun loadTmdbLists(cachedOnly: Boolean, force: Boolean) {
        val client = tmdbClient() ?: return
        _tmdbRowsBusy.value = !cachedOnly
        try {
            fun age(def: Long) = when { cachedOnly -> Long.MAX_VALUE; force -> 0L; else -> def }
            val defs = ArrayList(TmdbRowDefs.fixed())
            val genreNames = HashMap<String, String>()
            for (tv in listOf(false, true)) {
                runCatching { client.genres(tv) }.getOrNull()?.forEach { (id, name) ->
                    genreNames[(if (tv) "t" else "m") + id] = name
                    TmdbRowDefs.genre(tv, id, name)?.let(defs::add)
                }
            }
            val items = HashMap<String, List<TmdbListItem>>()
            for (def in defs) {
                val list = runCatching { client.list(def, age(def.maxAgeMs)) }
                    .onFailure { if (!cachedOnly) Log.w(TAG, "TMDB list ${def.id}", it) }.getOrNull()
                    ?: _tmdbLists.value.items[def.id]
                if (list != null) items[def.id] = list
                if (!cachedOnly) kotlinx.coroutines.delay(30)
            }
            if (items.isNotEmpty()) _tmdbLists.value = TmdbLists(defs, items, System.currentTimeMillis(), genreNames)
        } finally {
            _tmdbRowsBusy.value = false
        }
    }

    /** Screenshot tests only. */
    fun setTmdbListsForPreview(lists: TmdbLists) { rowsJob?.cancel(); _tmdbLists.value = lists }

    // ------------------------------------------------------------ TMDB-first artwork for any title

    private val artCache = java.util.concurrent.ConcurrentHashMap<String, TmdbArt>()
    private val artMisses = java.util.Collections.synchronizedSet(HashSet<String>())
    private val artPending = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<TmdbArt?>>()
    private val artGate = kotlinx.coroutines.sync.Semaphore(4)

    private val titledCache = java.util.concurrent.ConcurrentHashMap<String, TitledArt>()
    private val titledPending = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<TitledArt?>>()

    fun knownTitledArt(tv: Boolean, id: Int): TitledArt? = titledCache[(if (tv) "t" else "m") + id]

    /** English titled backdrop (or plain backdrop + logo) for a row card; looked up once, cached 2 weeks on disk. */
    suspend fun titledArt(tv: Boolean, id: Int): TitledArt? {
        val k = (if (tv) "t" else "m") + id
        titledCache[k]?.let { return it }
        val client = tmdbClient() ?: return null
        val job = titledPending.getOrPut(k) {
            scope.async {
                try {
                    artGate.withPermit {
                        runCatching { client.titledArt(tv, id) }.onFailure { Log.w(TAG, "TMDB images $k", it) }.getOrNull()
                            ?.also { titledCache[k] = it }
                    }
                } finally { titledPending.remove(k) }
            }
        }
        return job.await()
    }

    /** TMDB artwork already known for a title (no network), or null. */
    fun knownArt(key: String): TmdbArt? =
        artCache[key] ?: tmdbRows.value.art[key] ?: _tmdb.value[key]?.let { TmdbArt(it.poster, it.backdrop) }

    fun artMissing(key: String): Boolean = key in artMisses || tmdbClient() == null

    /** Looks up a title's TMDB artwork once (shared by every card showing it). */
    suspend fun artFor(key: String, tv: Boolean, tmdbId: Int?, name: String, year: String?): TmdbArt? {
        knownArt(key)?.let { return it }
        if (key in artMisses) return null
        val client = tmdbClient() ?: return null
        val job = artPending.getOrPut(key) {
            scope.async {
                try {
                    artGate.withPermit {
                        val t = runCatching { client.art(tv, tmdbId, name, year) }.getOrNull()
                        if (t == null) { artMisses.add(key); null }
                        else TmdbArt(t.poster, t.backdrop).also { artCache[key] = it }
                    }
                } finally { artPending.remove(key) }
            }
        }
        return job.await()
    }

    private fun remember(key: String, info: TmdbInfo?): TmdbInfo? {
        if (info == null) tmdbMisses.add(key) else _tmdb.update { it + (key to info) }
        return info
    }

    /** Looks up what Home shows first (continue watching, hero, first shelves) in the background. */
    private fun enrichInBackground(cat: Catalogue) {
        if (tmdbClient() == null) return
        enrichJob?.cancel()
        enrichJob = scope.launch {
            // What you're in the middle of first; the newest titles once Home has settled.
            val progressRefs = store.progress.value.values.sortedByDescending { it.updatedAt }.map { it.refKey }.distinct().take(12)
            enrich(progressRefs.mapNotNull { cat.seriesByKey[it] }, progressRefs.mapNotNull { cat.movieByKey[it] })
            Background.settle(12_000)
            Background.awaitNoPlayback()
            enrich(cat.series.take(24), cat.movies.take(24))
        }
    }

    /** Looks these up and publishes them together: each change to [tmdb] redraws Home. */
    private suspend fun enrich(series: List<SeriesItem>, movies: List<VodItem>) {
        val client = tmdbClient() ?: return
        val found = HashMap<String, TmdbInfo>()
        fun publish() {
            if (found.isEmpty()) return
            val add = HashMap(found)
            found.clear()
            _tmdb.update { it + add }
        }
        suspend fun look(key: String, ask: () -> TmdbInfo?) {
            if (key in _tmdb.value || key in tmdbMisses) return
            val info = runCatching(ask).getOrNull()
            if (info == null) tmdbMisses.add(key) else found[key] = info
            if (found.size >= 8) publish()
            kotlinx.coroutines.delay(60)
        }
        try {
            for (s in series) look(s.key) { client.series(s.name, s.year) }
            for (m in movies) look(m.key) { client.movie(m.name, m.year) }
        } finally {
            publish()
        }
    }

    /** Swaps provider logos for clean ones from the tv-logos collection where there's a match. */
    /**
     * Logos, best first: the open tv-logos collection (by name and country), then the provider's
     * own, then the TV guide's channel icon for channels with neither.
     */
    private fun withCleanLogos(list: List<Channel>): List<Channel> {
        if (com.bscott.glasstv.PreviewMode.enabled) return list
        ChannelLogos.init(context)
        loadEpgIcons()
        val memo = HashMap<String, String?>()
        return list.map { ch ->
            val url = memo.getOrPut(ch.name + "\u0000" + ch.group) { ChannelLogos.find(ch.name, ch.group) }
            when {
                url != null && url != ch.logo -> ch.copy(logo = url)
                url == null && ch.logo.isNullOrBlank() -> ChannelLogos.epgIcons[ch.key]?.let { ch.copy(logo = it) } ?: ch
                else -> ch
            }
        }
    }

    private val epgIconsFile = File(context.filesDir, "epg-icons-v1.tsv")
    @Volatile private var epgIconsLoaded = false

    private fun loadEpgIcons() {
        if (epgIconsLoaded) return
        epgIconsLoaded = true
        runCatching {
            if (epgIconsFile.exists()) epgIconsFile.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) ChannelLogos.epgIcons[line.substring(0, tab)] = line.substring(tab + 1)
            }
        }
    }

    /** Keeps guide icons for channels without a logo (so they show at the next start too). */
    private fun saveEpgIcons(icons: Map<String, String>) {
        runCatching {
            val tmp = File(epgIconsFile.path + ".tmp")
            tmp.bufferedWriter().use { w -> icons.forEach { (k, v) -> w.write(k); w.write("\t"); w.write(v); w.write("\n") } }
            if (!tmp.renameTo(epgIconsFile)) { epgIconsFile.delete(); tmp.renameTo(epgIconsFile) }
        }
    }

    // ------------------------------------------------------------ programme artwork (On Now cards)

    private val programmeCache = java.util.concurrent.ConcurrentHashMap<String, TmdbArt>()
    private val programmeMisses = java.util.Collections.synchronizedSet(HashSet<String>())

    fun knownProgrammeArt(title: String): TmdbArt? = programmeCache[TmdbClient.programmeKey(title)]
    fun programmeArtMissing(title: String): Boolean = TmdbClient.programmeKey(title) in programmeMisses || tmdbClient() == null

    /** Wide TMDB artwork for what's on (by programme title, exact matches only), cached. */
    suspend fun programmeArt(title: String): TmdbArt? = withContext(Dispatchers.IO) {
        val k = TmdbClient.programmeKey(title)
        if (k.isBlank()) return@withContext null
        programmeCache[k]?.let { return@withContext it }
        if (k in programmeMisses) return@withContext null
        val client = tmdbClient() ?: return@withContext null
        artGate.withPermit {
            val t = runCatching { client.programmeArt(title) }.getOrNull()
            if (t?.backdrop == null) { programmeMisses.add(k); null }
            else TmdbArt(t.poster, t.backdrop).also { programmeCache[k] = it }
        }
    }

    /** Applies a stream-test fix (streaming address / live format) to a provider's stream URL. */
    // ---- Catch-up ----

    private val serverZones = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Catch-up copies of a past programme, one per source that supports it (failover order kept). */
    suspend fun catchupSources(ch: Channel, p: Programme): List<StreamSource> = withContext(Dispatchers.IO) {
        val minutes = (((p.end - p.start) + 59_999) / 60_000).toInt() + 5
        ch.sources.mapNotNull { s ->
            val parts = XtreamClient.liveParts(s.url) ?: return@mapNotNull null
            s.copy(url = XtreamClient.timeshiftUrl(parts, p.start, minutes, serverZone(s, parts)))
        }
    }

    /** The provider's time zone from player_api's server_info (cached); the device's if unknown. */
    private fun serverZone(s: StreamSource, parts: XtreamClient.Companion.LiveParts): java.util.TimeZone {
        val id = serverZones.getOrPut(s.providerId) {
            fun plain(x: String) = runCatching { java.net.URLDecoder.decode(x.replace("+", "%2B"), "UTF-8") }.getOrDefault(x)
            fun enc(x: String) = java.net.URLEncoder.encode(x, "UTF-8")
            val url = "${parts.base}/player_api.php?username=${enc(plain(parts.user))}&password=${enc(plain(parts.pass))}"
            runCatching {
                org.json.JSONObject(cache.fetch(url, s.userAgent, XtreamClient.CACHE_MS).readText())
                    .optJSONObject("server_info")?.optString("timezone")
            }.getOrNull()?.trim().orEmpty()
        }
        return if (id.isEmpty()) java.util.TimeZone.getDefault() else java.util.TimeZone.getTimeZone(id)
    }

    fun rewriteStreamUrl(providerId: String, url: String): String {
        val cfg = store.providers.value.firstOrNull { it.id == providerId } ?: return url
        if (cfg.type != ProviderType.XTREAM) return url
        var u = url
        store.streamBase(providerId)?.let { nb ->
            val base = XtreamClient.normalizeBase(cfg.url)
            if (u.startsWith(base)) u = nb + u.removePrefix(base)
        }
        store.streamFormat(providerId)?.let { f -> if (u.contains("/live/")) u = u.replace(Regex("\\.(ts|m3u8)$"), ".$f") }
        return u
    }

    /** Screenshot tests only: show a fixed catalogue instead of loading providers. */
    fun setCatalogueForPreview(c: Catalogue) {
        loadJob?.cancel()
        _catalogue.value = c
    }

    fun setKidsForPreview(k: KidsSet?) { _kids.value = k }
    fun setCollectionsForPreview(list: List<FilmCollection>) { _collections.value = list }

    companion object {
        /** Bump when display-title, version-ordering or logo rules change, so saved libraries get re-tidied. */
        const val TITLES_VERSION = 6
        private const val TAG = "Repository"
        /** Saved library older than this is refreshed quietly in the background. */
        private const val SNAPSHOT_REFRESH_MS = 8 * 60 * 60 * 1000L
    }
}


private val SPORT_NAMES = Regex("(?i)sport|dazn|espn|bein|eurosport|laliga|premier ?league|\\bnfl\\b|\\bnba\\b|\\bnhl\\b|\\bmlb\\b|\\bufc\\b|mutv|lfc ?tv|racing ?tv|sky ?sports|tnt ?sports|\\bpdc\\b|golf|cricket|f1|formula")
private val LIVE_EVENT = Regex("(?i)\\blive\\b|\\bv\\.?\\s|\\svs\\.?\\s")
private val LIVE_WORD = Regex("(?i)^\\s*live:?\\s*|\\s*\\(live\\)|\\blive\\b")

internal fun isSportChannel(ch: Channel): Boolean =
    SPORT_NAMES.containsMatchIn(ch.name) || (ch.group?.let { SPORT_NAMES.containsMatchIn(it) } == true)

/** Kid-safe library for kids profiles: keys of films and series, best first. */
data class KidsSet(val films: List<String>, val series: List<String>)

/** A film series ("The Dark Knight Collection") with the parts you have, in release order. */
data class FilmCollection(
    val id: Int,
    val name: String,
    val overview: String?,
    val poster: String?,
    val backdrop: String?,
    val filmKeys: List<String>,
)

private fun org.json.JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

private val KIDS_CATEGORY = Regex("(?i)\\bkids?\\b|kidz|child|family|famil|animat|cartoon|disney|pixar|dreamworks|junior|\\bjr\\b|nick|cbeebies|enfant|infantil")
private val KIDS_CHANNEL = Regex("(?i)\\bkids?\\b|kidz|children|cbeebies|cbbc|nick ?jr|nickelodeon|nicktoons|cartoon|boomerang|cartoonito|disney ?(junior|jr|channel|xd)|baby ?tv|babyfirst|tiny ?pop|\\bpop\\b(?!\\s*(music|hits|rock|up))|\\bkix\\b|jim ?jam|duck ?tv|da ?vinci|junior|toons")
private val ADULT = Regex("(?i)adult|xxx|18\\+|porn|after ?dark|playboy|hustler|red ?hot|babes")

internal fun isKidsChannel(ch: Channel): Boolean {
    val text = ch.name + " " + (ch.group ?: "")
    return KIDS_CHANNEL.containsMatchIn(text) && !ADULT.containsMatchIn(text)
}

private val QUALITY_4K = Regex("(?<![a-z0-9])(4k|uhd|2160p?|dolby ?vision|hdr10\\+?|hdr)(?![a-z0-9])")
private val QUALITY_FHD = Regex("(?<![a-z0-9])(fhd|1080p?|full ?hd)(?![a-z0-9])")
private val QUALITY_HD = Regex("(?<![a-z0-9])(hd|720p?)(?![a-z0-9])")

/** TMDB's genres, in the order the genre tiles show them. */
val MOVIE_GENRES: List<Pair<Int, String>> = listOf(
    28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime", 99 to "Documentary",
    18 to "Drama", 10751 to "Family", 14 to "Fantasy", 36 to "History", 27 to "Horror", 10402 to "Music",
    9648 to "Mystery", 10749 to "Romance", 878 to "Science Fiction", 53 to "Thriller", 10752 to "War", 37 to "Western",
)
val TV_GENRES: List<Pair<Int, String>> = listOf(
    10759 to "Action & Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime", 99 to "Documentary", 18 to "Drama",
    10751 to "Family", 10762 to "Kids", 9648 to "Mystery", 10764 to "Reality", 10765 to "Sci-Fi & Fantasy",
    10766 to "Soap", 10768 to "War & Politics", 37 to "Western",
)

/** Provider genre text ("Drama, Crime", "Sci-Fi & Fantasy") → TMDB genre ids. */
internal fun providerGenreIds(tv: Boolean, text: String?): Set<Int> {
    if (text.isNullOrBlank()) return emptySet()
    val t = text.lowercase()
    val out = HashSet<Int>()
    fun has(vararg words: String) = words.any { w -> Regex("(?<![a-z])" + Regex.escape(w) + "(?![a-z])").containsMatchIn(t) }
    if (has("action")) out.add(if (tv) 10759 else 28)
    if (has("adventure")) out.add(if (tv) 10759 else 12)
    if (has("animation", "animated", "anime", "cartoon")) out.add(16)
    if (has("comedy")) out.add(35)
    if (has("crime")) out.add(80)
    if (has("documentary", "docu")) out.add(99)
    if (has("drama")) out.add(18)
    if (has("family")) out.add(10751)
    if (has("fantasy")) out.add(if (tv) 10765 else 14)
    if (has("sci-fi", "science fiction", "scifi", "sci fi")) out.add(if (tv) 10765 else 878)
    if (has("history", "historical")) out.add(if (tv) 18 else 36)
    if (has("horror")) out.add(if (tv) 9648 else 27)
    if (has("music", "musical")) out.add(if (tv) 18 else 10402)
    if (has("mystery")) out.add(9648)
    if (has("romance", "romantic")) out.add(if (tv) 18 else 10749)
    if (has("thriller", "suspense")) out.add(if (tv) 9648 else 53)
    if (has("war", "politics")) out.add(if (tv) 10768 else 10752)
    if (has("western")) out.add(37)
    if (tv && has("kids", "children")) out.add(10762)
    if (tv && has("reality")) out.add(10764)
    if (tv && has("soap")) out.add(10766)
    return out
}

/** Shared film universes built from TMDB keyword tags (id, title, exact TMDB keyword). */
private val UNIVERSES = listOf(
    Triple(-1001, "Marvel Cinematic Universe", "marvel cinematic universe (mcu)"),
    Triple(-1002, "DC Extended Universe", "dc extended universe (dceu)"),
    Triple(-1003, "Wizarding World", "wizarding world"),
    Triple(-1004, "MonsterVerse", "monsterverse"),
    Triple(-1005, "Middle-earth", "middle-earth (tolkien)"),
)
