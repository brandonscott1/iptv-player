package com.bscott.glasstv.data

import android.util.JsonReader
import android.util.JsonToken
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

const val DEFAULT_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

object Net {
    val client: OkHttpClient = OkHttpClient.Builder()
        // OkHttp's default is 5 requests at once per host: a grid of posters from image.tmdb.org
        // queued behind TMDB lookups. 10 keeps the Stick's CPU/network busy without flooding it.
        .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 48; maxRequestsPerHost = 10 })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()
}

/**
 * Downloads URLs to files and reuses them while fresh, so the app opens
 * instantly from cache and refreshes in the background.
 */
class DiskCache(private val dir: File) {

    init { dir.mkdirs() }

    fun fileFor(url: String): File = File(dir, sha1(url))

    fun isFresh(url: String, maxAgeMs: Long): Boolean {
        val f = fileFor(url)
        return f.exists() && f.length() > 0 && System.currentTimeMillis() - f.lastModified() < maxAgeMs
    }

    /** Returns a local copy of [url]; falls back to a stale copy if the download fails. */
    fun fetch(url: String, userAgent: String, maxAgeMs: Long, force: Boolean = false, headers: Map<String, String> = emptyMap()): File {
        val f = fileFor(url)
        if (!force && isFresh(url, maxAgeMs)) return f
        try {
            download(url, userAgent, f, headers)
        } catch (e: IOException) {
            if (f.exists() && f.length() > 0) return f
            throw e
        }
        return f
    }

    private fun download(url: String, userAgent: String, target: File, headers: Map<String, String>) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent.ifBlank { DEFAULT_USER_AGENT })
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        Net.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for ${redact(url)}")
            val body = resp.body ?: throw IOException("Empty response")
            val tmp = File(target.path + ".part")
            body.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
            if (tmp.length() == 0L) { tmp.delete(); throw IOException("Empty response from ${redact(url)}") }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("Could not write cache file")
            }
        }
    }

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /**
     * Keeps the cache under [maxBytes] (it holds a TMDB answer per title plus provider lists, so it
     * grows with the library): oldest files go first, anything used in the last hour stays, and
     * half-finished downloads are removed. Returns the bytes freed.
     */
    fun trim(maxBytes: Long, keepUnderBytes: Long = maxBytes * 3 / 4, now: Long = System.currentTimeMillis()): Long {
        // Each file is looked at once (tens of thousands of TMDB answers: re-reading dates while
        // sorting was a storm of disk reads on the Stick).
        class Entry(val file: File, val time: Long, val size: Long)
        val entries = dir.listFiles()?.mapNotNull { f -> if (f.isFile) Entry(f, f.lastModified(), f.length()) else null } ?: return 0
        var freed = 0L
        val live = ArrayList<Entry>(entries.size)
        for (e in entries) {
            if (e.file.name.endsWith(".part") && now - e.time > 60 * 60 * 1000L) { if (e.file.delete()) freed += e.size }
            else live.add(e)
        }
        var total = live.sumOf { it.size }
        if (total <= maxBytes) return freed
        live.sortBy { it.time }
        for (e in live) {
            if (total <= keepUnderBytes) break
            if (now - e.time < 60 * 60 * 1000L) continue
            if (e.file.delete()) { total -= e.size; freed += e.size }
        }
        return freed
    }

    companion object {
        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Hides credentials in URLs before they appear in error messages. */
        fun redact(url: String): String = url
            .replace(Regex("""(username|password|api_key|key)=[^&]*"""), "$1=***")
            .replace(Regex("""(/(live|movie|series)/)[^/]+/[^/]+/"""), "$1***/***/")

        /** Opens a file, transparently un-gzipping .gz content. */
        fun openMaybeGzip(file: File): InputStream {
            val input = BufferedInputStream(file.inputStream(), 64 * 1024)
            input.mark(2)
            val b1 = input.read()
            val b2 = input.read()
            input.reset()
            return if (b1 == 0x1f && b2 == 0x8b) BufferedInputStream(GZIPInputStream(input, 64 * 1024), 64 * 1024) else input
        }
    }
}

/** Low-memory JSON reading for very large Xtream lists. */
object JsonStream {

    /** Calls [onItem] for each object in a top-level array (or object of objects). */
    fun forEachObject(input: InputStream, onItem: (Map<String, String>) -> Unit) {
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            r.isLenient = true
            when (r.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        if (r.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(r)) else r.skipValue()
                    }
                    r.endArray()
                }
                JsonToken.BEGIN_OBJECT -> {
                    r.beginObject()
                    while (r.hasNext()) {
                        r.nextName()
                        if (r.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(r)) else r.skipValue()
                    }
                    r.endObject()
                }
                else -> r.skipValue()
            }
        }
    }

    /** Reads one object, keeping primitive fields; arrays keep their first primitive value. */
    private fun readFlat(r: JsonReader): Map<String, String> {
        val m = HashMap<String, String>()
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            when (r.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> m[name] = r.nextString()
                JsonToken.BOOLEAN -> m[name] = r.nextBoolean().toString()
                JsonToken.NULL -> r.nextNull()
                JsonToken.BEGIN_ARRAY -> {
                    r.beginArray()
                    var first: String? = null
                    while (r.hasNext()) {
                        val t = r.peek()
                        if (first == null && (t == JsonToken.STRING || t == JsonToken.NUMBER)) first = r.nextString()
                        else r.skipValue()
                    }
                    r.endArray()
                    if (first != null) m[name] = first
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return m
    }
}
