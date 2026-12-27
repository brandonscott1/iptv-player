package com.bscott.glasstv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Settings → Diagnostics: a short log of what went wrong (provider and guide loads, playback
 * failures, failovers, crashes). Kept on the device only; logins are removed before saving.
 */
object Diag {
    data class Entry(val time: Long, val tag: String, val message: String)

    private const val MAX = 200
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "halo-diag").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val entries = ArrayDeque<Entry>()
    private var file: File? = null
    private val _version = MutableStateFlow(0)
    /** Bumps whenever the log changes (screens re-read [all]). */
    val version: StateFlow<Int> = _version

    /** Usernames/passwords of the configured providers, to blank out of messages. */
    @Volatile var secrets: () -> List<String> = { emptyList() }

    private var prefs: android.content.SharedPreferences? = null

    /** Remembers a crash or freeze so Halo can show it the next time it opens. */
    fun recordProblem(text: String) {
        runCatching { prefs?.edit()?.putString("lastProblem", redact(text).take(600))?.putLong("lastProblemAt", System.currentTimeMillis())?.commit() }
    }

    /** The problem from last time (once), or null. */
    fun takeLastProblem(): String? {
        val p = prefs ?: return null
        val text = p.getString("lastProblem", null) ?: return null
        val at = p.getLong("lastProblemAt", 0L)
        p.edit().remove("lastProblem").apply()
        val time = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.UK).format(java.util.Date(at))
        return "$time · $text"
    }

    @Synchronized
    fun init(context: Context) {
        prefs = context.getSharedPreferences("halo-diag", Context.MODE_PRIVATE)
        val f = File(context.filesDir, "diagnostics.log")
        file = f
        runCatching {
            if (f.exists()) f.readLines().takeLast(MAX).forEach { line ->
                val p = line.split('\t', limit = 3)
                if (p.size == 3) p[0].toLongOrNull()?.let { entries.addLast(Entry(it, p[1], p[2])) }
            }
        }
    }

    @Synchronized
    fun log(tag: String, message: String) {
        val e = Entry(System.currentTimeMillis(), tag, redact(message).replace(Regex("[\\t\\r\\n]+"), " ").take(400))
        entries.addLast(e)
        while (entries.size > MAX) entries.removeFirst()
        val snapshot = if (file?.let { it.length() > 120_000 } == true) entries.toList() else null
        // Disk writes on one background thread, in order (callers are often on the main thread).
        file?.let { f ->
            writer.execute {
                runCatching {
                    if (snapshot != null) f.writeText(snapshot.joinToString("") { "${it.time}\t${it.tag}\t${it.message}\n" })
                    else f.appendText("${e.time}\t${e.tag}\t${e.message}\n")
                }
            }
        }
        _version.value++
    }

    /**
     * For app-wide coroutine scopes: an unexpected error in background work is logged (and shown in
     * Diagnostics) instead of closing Halo.
     */
    fun coroutineHandler(area: String) = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        unexpected(area, e)
    }

    /** What went wrong and the lines of Halo's code it happened in. */
    fun describe(e: Throwable): String {
        // The cause says more than the wrapper around it.
        val root = generateSequence(e) { it.cause }.take(8).last()
        val where = root.stackTrace.filter { it.className.startsWith("com.bscott") }.take(4)
            .ifEmpty { e.stackTrace.filter { it.className.startsWith("com.bscott") }.take(4) }
            .ifEmpty { root.stackTrace.take(4).toList() }
            .joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
        return "${root.javaClass.simpleName}${root.message?.let { ": " + it.take(160) }.orEmpty()} · $where"
    }

    /** Something failed that Halo carried on from: kept for Diagnostics. */
    fun unexpected(area: String, e: Throwable) {
        runCatching {
            android.util.Log.w("Halo", "$area failed", e)
            log(area, "Recovered from an error: ${describe(e)}")
        }
    }

    /** Whether Halo itself noted a problem after [time]. */
    fun hasProblemSince(time: Long): Boolean =
        prefs?.let { it.contains("lastProblem") && it.getLong("lastProblemAt", 0L) >= time } == true

    /** Newest first. */
    @Synchronized
    fun all(): List<Entry> = entries.reversed()

    @Synchronized
    fun clear() {
        entries.clear()
        file?.let { f -> writer.execute { runCatching { f.delete() } } }
        _version.value++
    }

    fun redact(s: String): String {
        var t = s.replace(Regex("(?i)\\b(username|password|key|api_key)=[^&\\s]*"), "$1=•••")
        t = t.replace(Regex("/(live|movie|series|timeshift)/[^/\\s]+/[^/\\s]+/"), "/$1/•••/•••/")
        runCatching { secrets() }.getOrDefault(emptyList()).filter { it.length >= 3 }.forEach { secret ->
            t = t.replace(secret, "•••").replace(java.net.URLEncoder.encode(secret, "UTF-8"), "•••")
        }
        return t
    }
}
