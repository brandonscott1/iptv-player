package com.bscott.glasstv.data

enum class ProviderType { XTREAM, M3U }

/** A provider the user has added. Order in the saved list = failover priority. */
data class ProviderConfig(
    val id: String,
    val name: String,
    val type: ProviderType,
    val url: String,
    val username: String = "",
    val password: String = "",
    val epgUrl: String = "",
    val userAgent: String = "",
    /** Xtream live stream container: "ts" or "m3u8". */
    val liveFormat: String = "ts",
)

/** One playable URL for something, from one provider. */
data class StreamSource(
    val providerId: String,
    val providerName: String,
    val url: String,
    val userAgent: String,
    /** For films with several versions: "4K · Netflix Films" etc. (shown in the version picker). */
    val label: String? = null,
    /** Provider category this copy sits in (language filtering works per copy). */
    val category: String? = null,
) : java.io.Serializable

/** A live channel exactly as one provider lists it. */
data class RawChannel(
    val providerId: String,
    val name: String,
    val logo: String?,
    val group: String?,
    val epgId: String?,
    val number: Int?,
    val url: String,
    val catchup: Boolean,
)

/** A live channel after merging every provider: one entry, several sources (failover order). */
data class Channel(
    val key: String,
    val number: Int,
    val name: String,
    val logo: String?,
    val group: String?,
    val epgIds: List<String>,
    val sources: List<StreamSource>,
    val quality: String?,
    val catchup: Boolean,
) : java.io.Serializable

data class Programme(
    val start: Long,
    val end: Long,
    val title: String,
    val desc: String?,
) : java.io.Serializable

data class VodItem(
    val key: String,
    val providerId: String,
    val name: String,
    val poster: String?,
    val category: String?,
    val rating: String?,
    val year: String?,
    val added: Long,
    /** Xtream stream id (null for M3U entries). */
    val streamId: String?,
    /** Same film on every provider that has it, in priority order. */
    val sources: List<StreamSource>,
    /** Wide artwork, when known (TMDB or provider detail). */
    val backdrop: String? = null,
    /** TMDB id when the provider lists it (exact matching for rows and artwork). */
    val tmdbId: Int? = null,
    val plot: String? = null,
) : java.io.Serializable

data class Episode(
    val key: String,
    val season: Int,
    val episode: Int,
    val title: String,
    val durationSecs: Int?,
    val image: String?,
    val plot: String?,
    val source: StreamSource,
) : java.io.Serializable

/**
 * Episodes with a different key each. Some providers list an episode twice (or number several the
 * same): exact repeats are dropped, different copies are kept under their own key. Two different
 * numbers are always both kept, even if the provider gave them the same link. Two cards with
 * one key in a row used to close the app when the series was opened.
 */
internal fun uniqueEpisodes(eps: List<Episode>): List<Episode> {
    val links = HashSet<Pair<String, String>>()
    val seen = HashMap<String, Int>()
    return eps.filter { links.add(it.key to it.source.url) }.map { e ->
        val n = (seen[e.key] ?: 0) + 1
        seen[e.key] = n
        if (n == 1) e else e.copy(key = "${e.key}#$n")
    }
}

data class SeriesItem(
    val key: String,
    val providerId: String,
    val name: String,
    val cover: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val year: String?,
    val rating: String?,
    val category: String?,
    val added: Long,
    /** Xtream series id (null for M3U-derived series). */
    val seriesId: String?,
    /** TMDB id when the provider lists it. */
    val tmdbId: Int? = null,
    /** Pre-parsed episodes for M3U-derived series. */
    val m3uEpisodes: List<Episode>? = null,
    /** Every copy of this series the provider(s) list (merged duplicates); empty for a single copy. */
    val versions: List<SeriesVersion> = emptyList(),
) : java.io.Serializable

data class MovieDetail(
    val item: VodItem,
    val plot: String?,
    val genre: String?,
    val year: String?,
    val durationSecs: Int?,
    val backdrop: String?,
    val cast: String?,
    val director: String?,
)

data class SeriesDetail(
    val item: SeriesItem,
    val plot: String?,
    val genre: String?,
    val year: String?,
    val backdrop: String?,
    val seasons: Map<Int, List<Episode>>,
    /** Episode numbers each season skips. */
    val gaps: Map<Int, List<Int>> = emptyMap(),
)

/** Xtream account details as the provider reports them. */
data class AccountInfo(
    val status: String,
    val expires: Long?,
    val activeConnections: Int?,
    val maxConnections: Int?,
    val formats: List<String>,
    /** Streaming server the provider names in server_info (may differ from the login address). */
    val streamBase: String? = null,
) : java.io.Serializable {
    val active: Boolean get() = status.equals("Active", ignoreCase = true)
    val full: Boolean get() = activeConnections != null && maxConnections != null && maxConnections > 0 && activeConnections >= maxConnections

    /** Keeps the chosen live format if the account allows it, otherwise the one it does allow. */
    fun liveFormat(preferred: String): String {
        val p = preferred.ifBlank { "ts" }
        if (formats.isEmpty() || p in formats) return p
        return listOf("ts", "m3u8").firstOrNull { it in formats } ?: p
    }
}

/** Saved playback position for films/episodes (drives Continue Watching and watched ticks). */
data class WatchProgress(
    val key: String,
    val kind: String,            // "movie" | "episode"
    val title: String,
    val subtitle: String,
    val image: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val refKey: String,          // VodItem.key or SeriesItem.key
    val season: Int = 0,
    val episode: Int = 0,
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val watched: Boolean get() = fraction >= 0.92f
}

/** One provider copy of a series (its own episodes come from [seriesId]). */
data class SeriesVersion(
    val providerId: String,
    val seriesId: String,
    val category: String?,
    val label: String,
) : java.io.Serializable

/** Short label for one copy of a title: its quality and the provider's category ("4K · Netflix Films"). */
fun versionLabel(rawName: String, category: String?): String =
    listOfNotNull(ChannelMatcher.quality(rawName), category?.let { ChannelMatcher.cleanLabel(it) }?.takeIf { it.isNotBlank() })
        .joinToString(" · ").ifBlank { "Standard" }
