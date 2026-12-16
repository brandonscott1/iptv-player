package com.bscott.glasstv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Small persisted state: providers, favourites, watch progress, last channel. */
class Store(context: Context) {

    private val prefs = context.getSharedPreferences("glasstv", Context.MODE_PRIVATE)

    private val _providers = MutableStateFlow(loadProviders())
    val providers: StateFlow<List<ProviderConfig>> = _providers

    private val _favourites = MutableStateFlow(prefs.getStringSet("favourites", emptySet())!!.toSet())
    val favourites: StateFlow<Set<String>> = _favourites

    private val _progress = MutableStateFlow(loadProgress())
    val progress: StateFlow<Map<String, WatchProgress>> = _progress

    var lastChannelKey: String?
        get() = prefs.getString("lastChannel", null)
        set(v) { prefs.edit().putString("lastChannel", v).apply() }

    // ---- providers ----

    fun saveProviders(list: List<ProviderConfig>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("type", p.type.name); put("url", p.url)
                put("username", p.username); put("password", p.password); put("epgUrl", p.epgUrl)
                put("userAgent", p.userAgent); put("liveFormat", p.liveFormat)
            })
        }
        prefs.edit().putString("providers", arr.toString()).apply()
        _providers.value = list
    }

    private fun loadProviders(): List<ProviderConfig> {
        val raw = prefs.getString("providers", null) ?: return emptyList()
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

    // ---- favourites ----

    fun toggleFavourite(channelKey: String): Boolean {
        val set = _favourites.value.toMutableSet()
        val added = if (channelKey in set) { set.remove(channelKey); false } else { set.add(channelKey); true }
        prefs.edit().putStringSet("favourites", set).apply()
        _favourites.value = set
        return added
    }

    // ---- progress ----

    fun saveProgress(p: WatchProgress) {
        val map = _progress.value.toMutableMap()
        map[p.key] = p
        // Keep the newest 300 entries.
        val trimmed = map.values.sortedByDescending { it.updatedAt }.take(300).associateBy { it.key }
        _progress.value = trimmed
        val arr = JSONArray()
        trimmed.values.forEach { w ->
            arr.put(JSONObject().apply {
                put("key", w.key); put("kind", w.kind); put("title", w.title); put("subtitle", w.subtitle)
                put("image", w.image ?: ""); put("pos", w.positionMs); put("dur", w.durationMs)
                put("at", w.updatedAt); put("ref", w.refKey); put("s", w.season); put("e", w.episode)
            })
        }
        prefs.edit().putString("progress", arr.toString()).apply()
    }

    private fun loadProgress(): Map<String, WatchProgress> {
        val raw = prefs.getString("progress", null) ?: return emptyMap()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                WatchProgress(
                    key = o.optString("key"),
                    kind = o.optString("kind"),
                    title = o.optString("title"),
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
            w.fraction in 0.02f..0.92f
        }.take(12)
    }
}
