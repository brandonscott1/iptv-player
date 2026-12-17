package com.bscott.glasstv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URI

/**
 * Settings → Stream test: asks the provider for one live channel and one film in every
 * likely way (login address vs. the streaming server it names, .ts vs .m3u8) and reports
 * exactly what came back. If a combination works it's saved and used from then on.
 */
object StreamTest {

    data class Line(val label: String, val result: String, val ok: Boolean)
    data class Report(val provider: String, val lines: List<Line>, val summary: String)

    private val noRedirects by lazy { Net.client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    suspend fun run(repo: Repository): List<Report> = withContext(Dispatchers.IO) {
        val providers = repo.store.providers.value.filter { it.type == ProviderType.XTREAM }
        if (providers.isEmpty()) return@withContext listOf(Report("", emptyList(), "Stream test works with Xtream logins only."))
        val cat = repo.catalogue.value
        providers.map { cfg -> runOne(repo, cfg, cat) }
    }

    private fun runOne(repo: Repository, cfg: ProviderConfig, cat: Catalogue): Report {
        val lines = ArrayList<Line>()
        val base = XtreamClient.normalizeBase(cfg.url)
        val ua = repo.store.workingUserAgent(cfg.id) ?: cfg.userAgent.ifBlank { DEFAULT_USER_AGENT }
        fun hide(s: String): String {
            var t = s
            listOf(cfg.username.trim(), cfg.password.trim()).filter { it.length >= 2 }.forEach { secret ->
                t = t.replace(secret, "•••").replace(java.net.URLEncoder.encode(secret, "UTF-8"), "•••")
            }
            return t
        }

        // 1. Account + the streaming server the provider names.
        var serverBase: String? = null
        val apiUrl = "$base/player_api.php?username=${java.net.URLEncoder.encode(cfg.username.trim(), "UTF-8")}&password=${java.net.URLEncoder.encode(cfg.password.trim(), "UTF-8")}"
        val api = probe(apiUrl, ua, ::hide, wantJson = true)
        runCatching {
            val json = JSONObject(api.body)
            val u = json.optJSONObject("user_info")
            serverBase = XtreamClient(cfg, repo.cache).serverBase(json.optJSONObject("server_info"))
            lines.add(Line("Login (${host(base)})", "${u?.optString("status") ?: "?"} · connections ${u?.optString("active_cons")}/${u?.optString("max_connections")} · formats ${u?.optJSONArray("allowed_output_formats")}", true))
        }.onFailure { lines.add(Line("Login (${host(base)})", api.text, false)) }
        lines.add(Line("Streaming server named by provider", serverBase?.let { if (host(it) == host(base)) "${host(it)} (same as login)" else host(it) } ?: "none given", true))

        // 2. One live channel and one film from this provider.
        val live = cat.channels.asSequence().flatMap { it.sources.asSequence() }.firstOrNull { it.providerId == cfg.id && it.url.contains("/live/") }
        val film = cat.movies.asSequence().flatMap { it.sources.asSequence() }.firstOrNull { it.providerId == cfg.id }
        if (live == null && film == null) return Report(cfg.name, lines, "No channels or films loaded for ${cfg.name} yet.")

        val bases = listOfNotNull(base, serverBase, serverBase?.takeIf { it.startsWith("http://") }?.replace(Regex(":\\d+$"), "")).distinct()
        var fix: Pair<String, String>? = null
        for (b in bases) {
            if (live != null) for (fmt in listOf("ts", "m3u8")) {
                val url = b + live.url.removePrefix(base).replace(Regex("\\.(ts|m3u8)$"), ".$fmt")
                val r = probe(url, ua, ::hide)
                lines.add(Line("Live .$fmt via ${host(b)}", r.text, r.ok))
                if (r.ok && fix == null) fix = b to fmt
            }
            if (film != null) {
                val r = probe(b + film.url.removePrefix(base), ua, ::hide)
                lines.add(Line("Film via ${host(b)}", r.text, r.ok))
            }
        }

        val summary = when {
            fix != null -> {
                val (b, fmt) = fix!!
                repo.store.setStreamFix(cfg.id, b.takeIf { it != base }, fmt)
                if (b == base && lines.any { it.label.startsWith("Live .ts") && it.ok }) "Streams answer normally here. If a channel still won't play, try it again now."
                else "Found a working combination: ${host(b)} with .$fmt. Saved – try playing something now."
            }
            lines.all { !it.ok || it.label.startsWith("Login") || it.label.startsWith("Streaming") } && lines.any { it.result.contains("511") } ->
                "Every stream request gets HTTP 511. The login works, so the provider (or something on your network) is refusing video to this connection – " +
                    "check whether the same login plays in another app on this Fire Stick, and whether a VPN or your broadband's content filter is on."
            else -> "No combination played. The details above show what the server said."
        }
        return Report(cfg.name, lines, summary)
    }

    private class Probe(val ok: Boolean, val text: String, val body: String)

    /** One request with redirects followed by hand so each hop is shown. */
    private fun probe(start: String, ua: String, hide: (String) -> String, wantJson: Boolean = false): Probe {
        var url = start
        val hops = ArrayList<String>()
        try {
            repeat(6) {
                val req = Request.Builder().url(url).header("User-Agent", ua)
                    .apply { if (!wantJson && !url.contains(".m3u8")) header("Range", "bytes=0-4095") }
                    .build()
                noRedirects.newCall(req).execute().use { resp ->
                    if (resp.code in 300..399) {
                        val loc = resp.header("Location") ?: return Probe(false, "HTTP ${resp.code} with no destination", "")
                        val next = URI(url).resolve(loc).toString()
                        hops.add("HTTP ${resp.code} → ${host(next)}")
                        url = next
                        return@repeat
                    }
                    val bytes = resp.body?.byteStream()?.use { s -> val buf = ByteArray(4096); val n = s.read(buf); if (n > 0) buf.copyOf(n) else ByteArray(0) } ?: ByteArray(0)
                    val text = String(bytes, Charsets.UTF_8)
                    val isTs = bytes.isNotEmpty() && bytes[0] == 0x47.toByte()
                    val isHls = text.trimStart().startsWith("#EXTM3U")
                    val type = resp.header("Content-Type").orEmpty()
                    val ok = resp.code in 200..299 && (wantJson || isTs || isHls || type.startsWith("video") || type.contains("octet") || type.contains("mpegurl"))
                    val what = when {
                        isTs -> "video data received ✓"
                        isHls -> "playlist received ✓"
                        ok -> "video data received ✓ ($type)"
                        else -> text.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(120).let { if (it.isEmpty()) "" else "\"$it\"" }
                    }
                    val server = resp.header("Server")?.let { " · server $it" }.orEmpty()
                    val chain = if (hops.isEmpty()) "" else hops.joinToString(" · ") + " · "
                    return Probe(ok, hide("$chain${if (ok) "HTTP ${resp.code} · $what" else "HTTP ${resp.code}$server ${what}".trim()}"), text)
                }
            }
            return Probe(false, hide(hops.joinToString(" · ") + " · too many redirects"), "")
        } catch (e: Exception) {
            val chain = if (hops.isEmpty()) "" else hops.joinToString(" · ") + " · "
            return Probe(false, hide(chain + (e.message ?: e.javaClass.simpleName).take(120)), "")
        }
    }

    private fun host(url: String): String = runCatching { URI(url).let { u -> u.host + if (u.port > 0) ":${u.port}" else "" } }.getOrDefault(url)
}
