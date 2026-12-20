package com.bscott.glasstv.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Everything needed to show the library instantly on the next launch. */
class Snapshot(
    val savedAt: Long,
    val providersSig: String,
    val channels: List<Channel>,
    val channelGroups: List<String>,
    val movies: List<VodItem>,
    val movieCategories: List<String>,
    val series: List<SeriesItem>,
    val seriesCategories: List<String>,
    val epg: Map<String, List<Programme>>,
    val accounts: Map<String, AccountInfo>,
)

/**
 * Hand-written binary format for the saved library. Java serialization (used before) walks
 * every object reflectively and is very slow on a Fire Stick for 200k+ items; this reads
 * fields directly and stores each distinct string once (provider names, user agents,
 * categories and logo hosts repeat thousands of times), so files are smaller and reading
 * also shares those strings in memory.
 */
object SnapshotCodec {
    private const val MAGIC = 0x48414C4F // "HALO"
    private const val VERSION = 2

    fun write(out: DataOutputStream, s: Snapshot) {
        val w = Writer(out)
        out.writeInt(MAGIC); out.writeInt(VERSION)
        out.writeLong(s.savedAt); w.str(s.providersSig)
        w.list(s.channels) { ch ->
            w.str(ch.key); w.int(ch.number); w.str(ch.name); w.str(ch.logo); w.str(ch.group)
            w.list(ch.epgIds) { w.str(it) }
            w.list(ch.sources) { w.source(it) }
            w.str(ch.quality); out.writeBoolean(ch.catchup)
        }
        w.list(s.channelGroups) { w.str(it) }
        w.list(s.movies) { m ->
            w.str(m.key); w.str(m.providerId); w.str(m.name); w.str(m.poster); w.str(m.category); w.str(m.rating)
            w.str(m.year); out.writeLong(m.added); w.str(m.streamId); w.list(m.sources) { w.source(it) }
            w.str(m.backdrop); w.int(m.tmdbId ?: -1); w.str(m.plot)
        }
        w.list(s.movieCategories) { w.str(it) }
        w.list(s.series) { x ->
            w.str(x.key); w.str(x.providerId); w.str(x.name); w.str(x.cover); w.str(x.backdrop); w.str(x.plot)
            w.str(x.genre); w.str(x.year); w.str(x.rating); w.str(x.category); out.writeLong(x.added); w.str(x.seriesId)
            w.int(x.tmdbId ?: -1)
            w.list(x.versions) { v -> w.str(v.providerId); w.str(v.seriesId); w.str(v.category); w.str(v.label) }
            val eps = x.m3uEpisodes
            out.writeBoolean(eps != null)
            if (eps != null) w.list(eps) { e ->
                w.str(e.key); w.int(e.season); w.int(e.episode); w.str(e.title); w.int(e.durationSecs ?: -1)
                w.str(e.image); w.str(e.plot); w.source(e.source)
            }
        }
        w.list(s.seriesCategories) { w.str(it) }
        w.list(s.epg.entries.toList()) { (k, progs) ->
            w.str(k)
            w.list(progs) { p -> out.writeLong(p.start); out.writeLong(p.end); w.str(p.title); w.str(p.desc) }
        }
        w.list(s.accounts.entries.toList()) { (k, a) ->
            w.str(k); w.str(a.status); out.writeLong(a.expires ?: Long.MIN_VALUE)
            w.int(a.activeConnections ?: -1); w.int(a.maxConnections ?: -1)
            w.list(a.formats) { w.str(it) }; w.str(a.streamBase)
        }
    }

    /**
     * [onLibrary] gets the channels, films and series as soon as they're read – before the guide,
     * which is the slowest part – so Home can show the library a few seconds sooner.
     */
    fun read(input: DataInputStream, onLibrary: ((Snapshot) -> Unit)? = null): Snapshot {
        val r = Reader(input)
        if (input.readInt() != MAGIC || input.readInt() != VERSION) throw IOException("Unknown library format")
        val savedAt = input.readLong()
        val sig = r.str()!!
        val channels = r.list {
            Channel(
                key = r.str()!!, number = r.int(), name = r.str()!!, logo = r.str(), group = r.str(),
                epgIds = r.list { r.str()!! }, sources = r.list { r.source() }, quality = r.str(), catchup = input.readBoolean(),
            )
        }
        val channelGroups = r.list { r.str()!! }
        val movies = r.list {
            VodItem(
                key = r.str()!!, providerId = r.str()!!, name = r.str()!!, poster = r.str(), category = r.str(), rating = r.str(),
                year = r.str(), added = input.readLong(), streamId = r.str(), sources = r.list { r.source() },
                backdrop = r.str(), tmdbId = r.int().takeIf { it >= 0 }, plot = r.str(),
            )
        }
        val movieCategories = r.list { r.str()!! }
        val series = r.list {
            val key = r.str()!!; val providerId = r.str()!!; val name = r.str()!!; val cover = r.str(); val backdrop = r.str()
            val plot = r.str(); val genre = r.str(); val year = r.str(); val rating = r.str(); val category = r.str()
            val added = input.readLong(); val seriesId = r.str(); val tmdbId = r.int().takeIf { it >= 0 }
            val versions = r.list { SeriesVersion(r.str()!!, r.str()!!, r.str(), r.str()!!) }
            val eps = if (input.readBoolean()) r.list {
                Episode(
                    key = r.str()!!, season = r.int(), episode = r.int(), title = r.str()!!, durationSecs = r.int().takeIf { it >= 0 },
                    image = r.str(), plot = r.str(), source = r.source(),
                )
            } else null
            SeriesItem(key, providerId, name, cover, backdrop, plot, genre, year, rating, category, added, seriesId, tmdbId, eps, versions)
        }
        val seriesCategories = r.list { r.str()!! }
        onLibrary?.invoke(Snapshot(savedAt, sig, channels, channelGroups, movies, movieCategories, series, seriesCategories, emptyMap(), emptyMap()))
        val epg = HashMap<String, List<Programme>>()
        repeat(r.int()) {
            val k = r.str()!!
            epg[k] = r.list { Programme(input.readLong(), input.readLong(), r.str()!!, r.str()) }
        }
        val accounts = HashMap<String, AccountInfo>()
        repeat(r.int()) {
            val k = r.str()!!
            val status = r.str()!!
            val expires = input.readLong().takeIf { it != Long.MIN_VALUE }
            val active = r.int().takeIf { it >= 0 }
            val max = r.int().takeIf { it >= 0 }
            accounts[k] = AccountInfo(status, expires, active, max, r.list { r.str()!! }, r.str())
        }
        return Snapshot(savedAt, sig, channels, channelGroups, movies, movieCategories, series, seriesCategories, epg, accounts)
    }

    /** Strings go out once; repeats are written as a reference to the first. 0 = null. */
    private class Writer(val out: DataOutputStream) {
        private val ids = HashMap<String, Int>()
        fun int(v: Int) {
            // zig-zag varint: small numbers (counts, references) take 1–2 bytes
            var x = (v shl 1) xor (v shr 31)
            while (x and 0x7F.inv() != 0) { out.writeByte((x and 0x7F) or 0x80); x = x ushr 7 }
            out.writeByte(x)
        }
        fun str(s: String?) {
            if (s == null) { int(0); return }
            val id = ids[s]
            if (id != null) { int(id); return }
            val next = ids.size + 1
            ids[s] = next
            int(-next) // negative: a new string follows
            val bytes = s.toByteArray(Charsets.UTF_8)
            int(bytes.size); out.write(bytes)
        }
        fun source(s: StreamSource) { str(s.providerId); str(s.providerName); str(s.url); str(s.userAgent); str(s.label); str(s.category) }
        inline fun <T> list(items: List<T>, each: (T) -> Unit) { int(items.size); items.forEach(each) }
    }

    private class Reader(val input: DataInputStream) {
        private val pool = ArrayList<String>(1 shl 16)
        private var buf = ByteArray(256)
        fun int(): Int {
            var shift = 0; var x = 0
            while (true) {
                val b = input.readUnsignedByte()
                x = x or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            return (x ushr 1) xor -(x and 1)
        }
        fun str(): String? {
            val id = int()
            if (id == 0) return null
            if (id > 0) return pool[id - 1]
            val len = int()
            if (buf.size < len) buf = ByteArray(maxOf(len, buf.size * 2))
            input.readFully(buf, 0, len)
            return String(buf, 0, len, Charsets.UTF_8).also { pool.add(it) }
        }
        fun source(): StreamSource = StreamSource(str()!!, str()!!, str()!!, str()!!, str(), str())
        inline fun <T> list(each: () -> T): List<T> { val n = int(); return ArrayList<T>(n).apply { repeat(n) { add(each()) } } }
    }
}
