package com.bscott.glasstv.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** What a profile has chosen not to see. Groups are stored as "live:Name", "films:Name", "series:Name". */
data class Hidden(
    val channels: Set<String> = emptySet(),
    val groups: Set<String> = emptySet(),
    /** Hidden languages (Languages codes); applies to every category tagged with them, now or later. */
    val langs: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = channels.isEmpty() && groups.isEmpty() && langs.isEmpty()
    fun group(kind: String, name: String?) = name != null && groupKey(kind, name) in groups

    /** English only on: every non-English language is hidden, including ones detected later. */
    val englishOnly: Boolean get() = ENGLISH_ONLY in langs

    /**
     * Whether a language (Languages code) is hidden. With English only, everything except
     * English and untagged is hidden unless re-shown ("+code"); any code can also be hidden directly.
     */
    fun langHidden(code: String): Boolean =
        code in langs || (englishOnly && code !in Languages.ENGLISH && code != Languages.NONE && "+$code" !in langs)

    companion object {
        const val LIVE = "live"
        const val FILMS = "films"
        const val SERIES = "series"
        fun groupKey(kind: String, name: String) = "$kind:$name"
        const val ENGLISH_ONLY = "*"
    }
}

/** A viewer profile. Providers are shared; everything else is per profile. */
data class Profile(
    val id: String,
    val name: String,
    val colour: Int = 0,              // index into the avatar palette
    val pinHash: String? = null,
    val pinSalt: String? = null,
    val startScreen: String = START_HOME,
    /** Kids profile: kid-safe content only, its own playful look; its PIN is needed to leave, not to enter. */
    val kids: Boolean = false,
) {
    val locked: Boolean get() = pinHash != null

    companion object {
        const val START_HOME = "home"
        const val START_LIVE = "live"
    }
}

/**
 * Persisted state.
 *  - App-wide (shared by everyone): providers and the profile list.
 *  - Per profile (own prefs file): favourites, watch progress, last channel.
 * The favourites/progress flows keep their identity and swap contents when the
 * active profile changes, so screens just keep collecting them.
 */
class Store(private val context: Context) {

    private val global: SharedPreferences = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)

    private val _providers = MutableStateFlow(loadProviders())
    val providers: StateFlow<List<ProviderConfig>> = _providers

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<Profile>> = _profiles

    private val _active: MutableStateFlow<Profile>
    val active: StateFlow<Profile> get() = _active

    private var prefs: SharedPreferences

    private val _favourites: MutableStateFlow<Set<String>>
    val favourites: StateFlow<Set<String>> get() = _favourites

    private val _progress: MutableStateFlow<Map<String, WatchProgress>>
    val progress: StateFlow<Map<String, WatchProgress>> get() = _progress

    private val _hidden: MutableStateFlow<Hidden>
    /** Channels and categories this profile has hidden. */
    val hidden: StateFlow<Hidden> get() = _hidden

    /** Films and series saved for later, newest first: entries are [myListFilm]/[myListSeries] ids. */
    private val _myList: MutableStateFlow<List<String>>
    val myList: StateFlow<List<String>> get() = _myList

    /** Thumbs up (1) / down (-1) per title ([myListFilm]/[myListSeries] ids), with when they were given. */
    private val _ratings: MutableStateFlow<Map<String, Pair<Int, Long>>>
    val ratings: StateFlow<Map<String, Pair<Int, Long>>> get() = _ratings

    /** Titles taken out of Continue Watching / Up Next (refKey -> when); they return if watched again. */
    private val _continueHidden: MutableStateFlow<Map<String, Long>>
    val continueHidden: StateFlow<Map<String, Long>> get() = _continueHidden

    init {
        if (_profiles.value.isEmpty()) migrateToFirstProfile()
        val lastId = global.getString("activeProfile", null)
        val start = _profiles.value.firstOrNull { it.id == lastId } ?: _profiles.value.first()
        _active = MutableStateFlow(start)
        prefs = profilePrefs(start.id)
        _favourites = MutableStateFlow(readFavourites())
        _progress = MutableStateFlow(readProgress())
        _hidden = MutableStateFlow(readHidden())
        _myList = MutableStateFlow(readMyList())
        _ratings = MutableStateFlow(readRatings())
        _continueHidden = MutableStateFlow(readContinueHidden())
    }

    private fun readRatings(): Map<String, Pair<Int, Long>> = runCatching {
        val o = JSONObject(prefs.getString("ratings", "{}") ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getString(k).split('|').let { it[0].toInt() to (it.getOrNull(1)?.toLongOrNull() ?: 0L) } }
    }.getOrDefault(emptyMap())

    /** value: 1 like, -1 not for me, 0 clears. */
    fun rate(id: String, value: Int) {
        val map = _ratings.value.toMutableMap()
        if (value == 0) map.remove(id) else map[id] = value to System.currentTimeMillis()
        _ratings.value = map
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, "${v.first}|${v.second}") }
        prefs.edit().putString("ratings", o.toString()).apply()
    }

    private fun readContinueHidden(): Map<String, Long> = runCatching {
        val o = JSONObject(prefs.getString("continueHidden", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.getLong(it) }
    }.getOrDefault(emptyMap())

    fun hideFromContinue(refKey: String) {
        val map = _continueHidden.value + (refKey to System.currentTimeMillis())
        _continueHidden.value = map
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString("continueHidden", o.toString()).apply()
    }

    /** Hidden unless watched again since. */
    fun hiddenFromContinue(refKey: String, updatedAt: Long): Boolean = (_continueHidden.value[refKey] ?: 0L) >= updatedAt

    /** Optional TMDB key entered on the TV; overrides the one built into the APK. */
    /** Wyzie Subs API key (online subtitles); kept on this device only. */
    var wyzieKey: String
        get() = global.getString("wyzieKey", "") ?: ""
        set(v) { global.edit().putString("wyzieKey", v.trim()).apply() }

    /** Full-library TMDB checks in the background (kids check, film collections). Can be switched off in Settings. */
    var matchFrameRate: Boolean
        get() = global.getBoolean("matchFrameRate", true)
        set(v) { global.edit().putBoolean("matchFrameRate", v).apply() }

    var backgroundChecks: Boolean
        get() = global.getBoolean("backgroundChecks", true)
        set(v) { global.edit().putBoolean("backgroundChecks", v).apply() }

    var tmdbKey: String
        get() = global.getString("tmdbKey", "") ?: ""
        set(v) { global.edit().putString("tmdbKey", v.trim()).apply() }

    /** User agent that last played streams for a provider (some providers only accept certain apps). */
    /** The build Halo last ran as (0 = fresh install), for the "What's new" note after an update. */
    var lastSeenBuild: Int
        get() = global.getInt("lastSeenBuild", 0)
        set(v) { global.edit().putInt("lastSeenBuild", v).apply() }

    fun workingUserAgent(providerId: String): String? = global.getString("ua_$providerId", null)
    fun setWorkingUserAgent(providerId: String, ua: String) { global.edit().putString("ua_$providerId", ua).apply() }

    /** Streaming address/format found to work by the stream test (overrides the login address for video). */
    fun streamBase(providerId: String): String? = global.getString("streamBase_$providerId", null)
    fun streamFormat(providerId: String): String? = global.getString("streamFmt_$providerId", null)
    fun setStreamFix(providerId: String, base: String?, format: String?) {
        global.edit().apply {
            if (base == null) remove("streamBase_$providerId") else putString("streamBase_$providerId", base)
            if (format == null) remove("streamFmt_$providerId") else putString("streamFmt_$providerId", format)
        }.apply()
    }

    // ---- Programme reminders (from the Guide). Kept on the TV, not per profile.
    data class Reminder(val channelKey: String, val channelName: String, val start: Long, val title: String) {
        val id get() = "$channelKey|$start"
    }

    private val _reminders = MutableStateFlow(loadReminders())
    val reminders: StateFlow<List<Reminder>> = _reminders

    private fun loadReminders(): List<Reminder> = runCatching {
        val arr = JSONArray(global.getString("reminders", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Reminder(o.getString("ch"), o.optString("name"), o.getLong("start"), o.optString("title"))
        }.filter { it.start > System.currentTimeMillis() - 15 * 60_000 }
    }.getOrDefault(emptyList())

    private fun saveReminders(list: List<Reminder>) {
        _reminders.value = list
        val arr = JSONArray()
        list.forEach { r -> arr.put(JSONObject().apply { put("ch", r.channelKey); put("name", r.channelName); put("start", r.start); put("title", r.title) }) }
        global.edit().putString("reminders", arr.toString()).apply()
    }

    /** Adds the reminder, or removes it if it's already set. Returns true if now set. */
    fun toggleReminder(r: Reminder): Boolean {
        val list = _reminders.value
        return if (list.any { it.id == r.id }) { saveReminders(list.filterNot { it.id == r.id }); false }
        else { saveReminders((list + r).sortedBy { it.start }.take(100)); true }
    }

    fun removeReminder(id: String) = saveReminders(_reminders.value.filterNot { it.id == id })

    var lastChannelKey: String?
        get() = prefs.getString("lastChannel", null)
        set(v) { prefs.edit().putString("lastChannel", v).apply() }

    // ---------------------------------------------------------------- profiles

    /** True when the app should open on "Who's watching?". */
    val needsPicker: Boolean get() = _profiles.value.size > 1 || _profiles.value.any { it.locked }

    fun selectProfile(id: String) {
        val p = _profiles.value.firstOrNull { it.id == id } ?: return
        _active.value = p
        prefs = profilePrefs(p.id)
        _favourites.value = readFavourites()
        _progress.value = readProgress()
        _hidden.value = readHidden()
        _myList.value = readMyList()
        _ratings.value = readRatings()
        _continueHidden.value = readContinueHidden()
        global.edit().putString("activeProfile", p.id).apply()
    }

    fun newProfile(name: String): Profile =
        Profile(id = UUID.randomUUID().toString().take(8), name = name, colour = _profiles.value.size % AVATAR_COLOURS)

    fun saveProfile(p: Profile) {
        val list = _profiles.value.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = p else list.add(p)
        writeProfiles(list)
        if (_active.value.id == p.id) _active.value = p
    }

    fun deleteProfile(id: String) {
        val list = _profiles.value.filterNot { it.id == id }
        if (list.isEmpty()) return // always keep one profile
        writeProfiles(list)
        context.deleteSharedPreferences(prefsName(id))
        if (_active.value.id == id) selectProfile(list.first().id)
    }

    fun withPin(p: Profile, pin: String?): Profile {
        if (pin.isNullOrEmpty()) return p.copy(pinHash = null, pinSalt = null)
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        return p.copy(pinHash = hashPin(salt, pin), pinSalt = salt)
    }

    fun checkPin(p: Profile, pin: String): Boolean {
        val hash = p.pinHash ?: return true
        val salt = p.pinSalt ?: return false
        return MessageDigest.isEqual(hash.toByteArray(), hashPin(salt, pin).toByteArray())
    }

    /**
     * Checks a PIN with a lock-out against guessing (a 4-digit PIN is only 10,000 tries):
     * after 5 wrong tries the profile locks for 30s, doubling with each further miss (max 15 min).
     * Survives restarting Halo. Returns null when the PIN is right, else what to show.
     */
    fun tryPin(p: Profile, pin: String, now: Long = System.currentTimeMillis()): String? {
        if (p.pinHash == null) return null
        val lockedUntil = global.getLong("pinLock_${p.id}", 0L)
        if (now < lockedUntil) return "Too many tries – wait ${pinWait(lockedUntil - now)}"
        if (checkPin(p, pin)) {
            global.edit().remove("pinFails_${p.id}").remove("pinLock_${p.id}").apply()
            return null
        }
        val fails = global.getInt("pinFails_${p.id}", 0) + 1
        val e = global.edit().putInt("pinFails_${p.id}", fails)
        val msg = if (fails >= PIN_TRIES) {
            val lockMs = pinLockMs(fails)
            e.putLong("pinLock_${p.id}", now + lockMs)
            "Too many tries – wait ${pinWait(lockMs)}"
        } else "Wrong PIN – ${PIN_TRIES - fails} ${if (PIN_TRIES - fails == 1) "try" else "tries"} left"
        e.apply()
        return msg
    }

    private fun pinWait(ms: Long): String {
        val s = ((ms + 999) / 1000).coerceAtLeast(1)
        return if (s < 60) "${s}s" else "${(s + 59) / 60} min"
    }

    private fun hashPin(salt: String, pin: String): String {
        var bytes = (salt + pin).toByteArray()
        val md = MessageDigest.getInstance("SHA-256")
        repeat(5_000) { bytes = md.digest(bytes) }   // slow it down a little against guessing
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun prefsName(id: String) = "profile_$id"
    private fun profilePrefs(id: String) = context.getSharedPreferences(prefsName(id), Context.MODE_PRIVATE)

    private fun writeProfiles(list: List<Profile>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("colour", p.colour)
                put("pinHash", p.pinHash ?: ""); put("pinSalt", p.pinSalt ?: ""); put("start", p.startScreen); put("kids", p.kids)
            })
        }
        global.edit().putString("profiles", arr.toString()).apply()
        _profiles.value = list
    }

    private fun loadProfiles(): List<Profile> {
        val raw = global.getString("profiles", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Profile(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    colour = o.optInt("colour"),
                    pinHash = o.optString("pinHash").ifBlank { null },
                    pinSalt = o.optString("pinSalt").ifBlank { null },
                    startScreen = o.optString("start", Profile.START_HOME),
                    kids = o.optBoolean("kids", false),
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    /** First run after the update: the single user's data becomes the first profile. */
    private fun migrateToFirstProfile() {
        val first = Profile(id = "main", name = "Main", colour = 0)
        val target = profilePrefs(first.id).edit()
        global.getStringSet("favourites", null)?.let { target.putStringSet("favourites", it.toSet()) }
        global.getString("progress", null)?.let { target.putString("progress", it) }
        global.getString("lastChannel", null)?.let { target.putString("lastChannel", it) }
        target.apply()
        global.edit().remove("favourites").remove("progress").remove("lastChannel").apply()
        writeProfiles(listOf(first))
    }

    // ---------------------------------------------------------------- providers (shared)

    fun saveProviders(list: List<ProviderConfig>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("type", p.type.name); put("url", p.url)
                put("username", p.username); put("password", p.password); put("epgUrl", p.epgUrl)
                put("userAgent", p.userAgent); put("liveFormat", p.liveFormat)
            })
        }
        global.edit().putString("providers", arr.toString()).apply()
        _providers.value = list
    }

    private fun loadProviders(): List<ProviderConfig> {
        val raw = global.getString("providers", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ProviderConfig(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    type = runCatching { ProviderType.valueOf(o.optString("type")) }.getOrDefault(ProviderType.M3U),
                    url = o.optString("url"),
                    username = o.optString("username"),
                    password = o.optString("password"),
                    epgUrl = o.optString("epgUrl"),
                    userAgent = o.optString("userAgent"),
                    liveFormat = o.optString("liveFormat", "ts"),
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    // ---------------------------------------------------------------- My List (per profile)


    private fun readMyList(): List<String> = prefs.getString("myList", "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun inMyList(id: String): Boolean = id in _myList.value

    /** Adds (to the front) or removes; returns true when it's now in the list. */
    fun toggleMyList(id: String): Boolean {
        val now = _myList.value.toMutableList()
        val added = if (now.remove(id)) false else { now.add(0, id); true }
        prefs.edit().putString("myList", now.joinToString("\n")).apply()
        _myList.value = now
        return added
    }

    // ---------------------------------------------------------------- recent searches (per profile)

    fun recentSearches(): List<String> = prefs.getString("recentSearches", "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun addRecentSearch(q: String) {
        val t = q.trim().takeIf { it.length >= 2 } ?: return
        val list = listOf(t) + recentSearches().filterNot { it.equals(t, ignoreCase = true) }
        prefs.edit().putString("recentSearches", list.take(10).joinToString("\n")).apply()
    }

    fun clearRecentSearches() { prefs.edit().remove("recentSearches").apply() }

    // ---------------------------------------------------------------- favourites (per profile)

    private fun readFavourites(): Set<String> = prefs.getStringSet("favourites", emptySet())!!.toSet()

    fun toggleFavourite(channelKey: String): Boolean {
        val set = _favourites.value.toMutableSet()
        val added = if (channelKey in set) { set.remove(channelKey); false } else { set.add(channelKey); true }
        prefs.edit().putStringSet("favourites", set).apply()
        _favourites.value = set
        return added
    }

    // ---------------------------------------------------------------- hidden (per profile)

    private fun readHidden() = Hidden(
        channels = prefs.getStringSet("hiddenChannels", emptySet())!!.toSet(),
        groups = prefs.getStringSet("hiddenGroups", emptySet())!!.toSet(),
        langs = prefs.getStringSet("hiddenLangs", emptySet())!!.toSet().let { l ->
            // Before English only was a setting, it saved the list of languages found at the time.
            // A list of several languages with no English in it is that: turn it into the setting.
            if (Hidden.ENGLISH_ONLY !in l && l.size >= 5 && l.none { it in Languages.ENGLISH }) setOf(Hidden.ENGLISH_ONLY) else l
        },
    )

    /** Languages screen: show or hide one language. */
    fun toggleLanguage(code: String) {
        val h = _hidden.value
        val now = h.langs.toMutableSet()
        val hidden = h.langHidden(code)
        if (h.englishOnly && code !in Languages.ENGLISH && code != Languages.NONE) {
            if (hidden) now.add("+$code") else now.remove("+$code")
        } else {
            if (hidden) now.remove(code) else now.add(code)
        }
        setHiddenLanguages(now)
    }

    fun setHiddenLanguages(langs: Set<String>) {
        prefs.edit().putStringSet("hiddenLangs", langs).apply()
        _hidden.value = _hidden.value.copy(langs = langs.toSet())
    }

    fun setChannelHidden(channelKey: String, hide: Boolean) {
        val set = _hidden.value.channels.toMutableSet()
        if (hide) set.add(channelKey) else set.remove(channelKey)
        prefs.edit().putStringSet("hiddenChannels", set).apply()
        _hidden.value = _hidden.value.copy(channels = set)
    }

    /** [kind] is Hidden.LIVE, Hidden.FILMS or Hidden.SERIES. */
    fun setGroupHidden(kind: String, name: String, hide: Boolean) {
        val set = _hidden.value.groups.toMutableSet()
        val k = Hidden.groupKey(kind, name)
        if (hide) set.add(k) else set.remove(k)
        prefs.edit().putStringSet("hiddenGroups", set).apply()
        _hidden.value = _hidden.value.copy(groups = set)
    }

    fun unhideAll() {
        prefs.edit().remove("hiddenChannels").remove("hiddenGroups").remove("hiddenLangs").apply()
        _hidden.value = Hidden()
    }

    // ---------------------------------------------------------------- progress (per profile)

    // ---------------------------------------------------------------- playback preferences (per profile)

    /** Audio language to pick when a title has several (ISO code, e.g. "en"). */
    var preferredAudio: String
        get() = prefs.getString("prefAudio", "en") ?: "en"
        set(v) { prefs.edit().putString("prefAudio", v).apply() }

    /** Subtitle language to switch on automatically, or null for subtitles off. */
    var preferredSubtitles: String?
        get() = prefs.getString("prefSubs", null)
        set(v) { prefs.edit().putString("prefSubs", v).apply() }

    /** Subtitle text size: 0 small, 1 medium, 2 large. */
    var subtitleSize: Int
        get() = prefs.getInt("subSize", 1)
        set(v) { prefs.edit().putInt("subSize", v.coerceIn(0, 2)).apply() }

    var autoplayNext: Boolean
        get() = prefs.getBoolean("autoplayNext", true)
        set(v) { prefs.edit().putBoolean("autoplayNext", v).apply() }

    fun saveProgress(p: WatchProgress) {
        val map = _progress.value.toMutableMap()
        map[p.key] = p.copy(title = ChannelMatcher.displayTitle(p.title))
        val trimmed = map.values.sortedByDescending { it.updatedAt }.take(300).associateBy { it.key }
        _progress.value = trimmed
        // Called every 15s during playback: build the JSON off the main thread, in order.
        val target = prefs
        diskWriter.execute {
            val arr = JSONArray()
            trimmed.values.forEach { w ->
                arr.put(JSONObject().apply {
                    put("key", w.key); put("kind", w.kind); put("title", w.title); put("subtitle", w.subtitle)
                    put("image", w.image ?: ""); put("pos", w.positionMs); put("dur", w.durationMs)
                    put("at", w.updatedAt); put("ref", w.refKey); put("s", w.season); put("e", w.episode)
                })
            }
            target.edit().putString("progress", arr.toString()).apply()
        }
    }

    private val diskWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "halo-store").apply { isDaemon = true } }

    private fun readProgress(): Map<String, WatchProgress> {
        val raw = prefs.getString("progress", null) ?: return emptyMap()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                WatchProgress(
                    key = o.optString("key"),
                    kind = o.optString("kind"),
                    title = ChannelMatcher.displayTitle(o.optString("title")),
                    subtitle = o.optString("subtitle"),
                    image = o.optString("image").ifBlank { null },
                    positionMs = o.optLong("pos"),
                    durationMs = o.optLong("dur"),
                    updatedAt = o.optLong("at"),
                    refKey = o.optString("ref"),
                    season = o.optInt("s"),
                    episode = o.optInt("e"),
                )
            }.associateBy { it.key }
        } catch (e: Exception) { emptyMap() }
    }

    /** In-progress films and the latest episode of each series, newest first. */
    fun continueWatching(): List<WatchProgress> {
        val all = _progress.value.values.sortedByDescending { it.updatedAt }
        val seenSeries = HashSet<String>()
        return all.filter { w ->
            if (w.kind == "episode" && !seenSeries.add(w.refKey)) return@filter false
            w.fraction in 0.02f..0.92f && !hiddenFromContinue(w.refKey, w.updatedAt)
        }.take(12)
    }

    companion object {
        const val PIN_TRIES = 5
        /** Lock length after [fails] wrong PINs (from the 5th): 30s, 60s, 2 min … up to 15 min. */
        fun pinLockMs(fails: Int): Long = (30_000L shl (fails - PIN_TRIES).coerceIn(0, 5)).coerceAtMost(15 * 60_000L)

        const val AVATAR_COLOURS = 6
    }
}

fun myListFilm(key: String) = "f:$key"
fun myListSeries(key: String) = "s:$key"
