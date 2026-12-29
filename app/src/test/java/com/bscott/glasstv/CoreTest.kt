package com.bscott.glasstv

import com.bscott.glasstv.data.Diag
import com.bscott.glasstv.data.Store
import com.bscott.glasstv.data.Updater
import com.bscott.glasstv.ui.FrameRateMatch
import com.bscott.glasstv.ui.whatsNewText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Security and logic checks that need Android classes (org.json, SharedPreferences). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreTest {

    private val release = """
        {"body": "Build 140 from abc123\n\nFaster genres\n\n- Fixed titles\nCo-Authored-By: Someone <a@b>",
         "assets": [
           {"name": "notes.txt", "browser_download_url": "https://example.com/n.txt"},
           {"name": "GlassTV.apk", "size": 3354959,
            "digest": "sha256:7D0290A61921C6C2773C053F9A21B2A1E1A8192257E86F91876C4575156A4757",
            "browser_download_url": "https://github.com/x/y/releases/download/latest/GlassTV.apk"}
         ]}
    """.trimIndent()

    @Test fun readsReleaseWithChecksum() {
        val r = Updater.parseRelease(release)
        assertEquals(140, r.build)
        assertEquals("https://github.com/x/y/releases/download/latest/GlassTV.apk", r.apkUrl)
        assertEquals("7d0290a61921c6c2773c053f9a21b2a1e1a8192257e86f91876c4575156a4757", r.sha256)
        assertEquals(3354959L, r.size)
        assertTrue(r.notes.startsWith("Faster genres"))
    }

    @Test fun refusesInsecureUpdateLink() {
        val bad = release.replace("https://github.com/x/y", "http://github.com/x/y")
        try { Updater.parseRelease(bad); fail("http link accepted") } catch (e: java.io.IOException) { }
    }

    @Test fun missingChecksumIsNull() {
        val r = Updater.parseRelease(release.replace("\"digest\": \"sha256:7D0290A61921C6C2773C053F9A21B2A1E1A8192257E86F91876C4575156A4757\",", ""))
        assertNull(r.sha256)
    }

    @Test fun whatsNewDropsTrailers() {
        val text = whatsNewText(Updater.parseRelease(release).notes)
        assertTrue(text.contains("• Fixed titles"))
        assertFalse(text.contains("Co-Authored-By"))
    }

    @Test fun pinLockGrows() {
        assertEquals(30_000L, Store.pinLockMs(5))
        assertEquals(60_000L, Store.pinLockMs(6))
        assertEquals(15 * 60_000L, Store.pinLockMs(20))
    }

    @Test fun pinLocksAfterFiveWrongTries() {
        val store = Store(RuntimeEnvironment.getApplication())
        val p = store.withPin(store.profiles.value.first(), "1234")
        val t = 1_000_000L
        repeat(4) { assertTrue(store.tryPin(p, "0000", t)!!.startsWith("Wrong PIN")) }
        assertTrue(store.tryPin(p, "0000", t)!!.startsWith("Too many tries"))
        // Even the right PIN is refused while locked…
        assertTrue(store.tryPin(p, "1234", t + 1_000)!!.startsWith("Too many tries"))
        // …and accepted afterwards, which resets the count.
        assertNull(store.tryPin(p, "1234", t + 31_000))
        assertTrue(store.tryPin(p, "0000", t + 32_000)!!.contains("4 tries left"))
    }

    @Test fun diagnosticsHideLogins() {
        Diag.secrets = { listOf("brandon99", "p@ss word") }
        val out = Diag.redact("GET http://host:8080/movie/brandon99/p%40ss+word/123.mkv failed; player_api.php?username=brandon99&password=x")
        assertFalse(out.contains("brandon99"))
        assertFalse(out.contains("p%40ss"))
        assertTrue(out.contains("123.mkv"))
        Diag.secrets = { emptyList() }
    }

    @Test fun frameRateChoice() {
        val modes = listOf(23.976f, 24f, 25f, 29.97f, 50f, 59.94f, 60f)
        assertEquals(23.976f, FrameRateMatch.choose(60f, modes, 23.976f))
        assertEquals(24f, FrameRateMatch.choose(60f, modes, 24f))
        assertEquals(50f, FrameRateMatch.choose(60f, modes, 25f))
        assertNull(FrameRateMatch.choose(50f, modes, 25f))          // already smooth
        assertEquals(59.94f, FrameRateMatch.choose(60f, modes, 29.97f))
        assertNull(FrameRateMatch.choose(60f, listOf(60f), 23.976f)) // TV can't do it: stay
        assertNull(FrameRateMatch.choose(60f, modes, -1f))           // unknown frame rate
    }

    @Test fun cacheTrimKeepsRecentFiles() {
        val dir = java.nio.file.Files.createTempDirectory("cache").toFile()
        val cache = com.bscott.glasstv.data.DiskCache(dir)
        val now = 10_000_000_000L
        fun file(name: String, kb: Int, ageMin: Long) = java.io.File(dir, name).apply {
            writeBytes(ByteArray(kb * 1024)); setLastModified(now - ageMin * 60_000)
        }
        val old1 = file("old1", 400, 600)
        val old2 = file("old2", 400, 300)
        val recent = file("recent", 400, 10)
        val part = file("x.part", 10, 120)
        cache.trim(maxBytes = 1000L * 1024, now = now)
        assertFalse(old1.exists())          // oldest goes first
        assertFalse(old2.exists())          // still over 750 KB after one: next oldest
        assertTrue(recent.exists())         // used in the last hour: kept
        assertFalse(part.exists())          // abandoned download
        dir.deleteRecursively()
    }

    @Test fun measuredFrameRates() {
        fun gaps(us: Long, n: Int = 60) = List(n) { us }
        assertEquals(25f, FrameRateMatch.fromGaps(gaps(40_000)))           // UK TV
        assertEquals(50f, FrameRateMatch.fromGaps(gaps(20_000)))           // UK sport/news 50p
        assertEquals(23.976f, FrameRateMatch.fromGaps(gaps(41_708)))       // film
        assertEquals(29.97f, FrameRateMatch.fromGaps(gaps(33_367)))        // US TV
        assertEquals(59.94f, FrameRateMatch.fromGaps(gaps(16_683)))
        // A few odd gaps (a dropped frame, a jump) don't change the answer.
        assertEquals(25f, FrameRateMatch.fromGaps(gaps(40_000) + listOf(80_000L, 120_000L, 5_000L)))
        assertEquals(-1f, FrameRateMatch.fromGaps(gaps(40_000, 5)))         // not enough frames
        assertEquals(-1f, FrameRateMatch.fromGaps(gaps(37_000)))           // 27 fps isn't a real rate
    }

    @Test fun sleepTimerSteps() {
        val t = 1_000_000L
        com.bscott.glasstv.player.SleepTimer.cancel()
        assertEquals("Sleep timer: 30 min", com.bscott.glasstv.player.SleepTimer.cycle(t))
        assertEquals("Sleep timer: 60 min", com.bscott.glasstv.player.SleepTimer.cycle(t))
        assertEquals("Sleep timer: 90 min", com.bscott.glasstv.player.SleepTimer.cycle(t))
        assertEquals("Sleep timer: 120 min", com.bscott.glasstv.player.SleepTimer.cycle(t))
        assertEquals("Sleep timer: off", com.bscott.glasstv.player.SleepTimer.cycle(t))
        // 50 minutes later with 60 set: 10 left, pressing goes to 30.
        com.bscott.glasstv.player.SleepTimer.cycle(t); com.bscott.glasstv.player.SleepTimer.cycle(t)
        assertEquals("Sleep timer: 30 min", com.bscott.glasstv.player.SleepTimer.cycle(t + 50 * 60_000L))
        com.bscott.glasstv.player.SleepTimer.cancel()
    }

    @Test fun channelLogosByCountry() {
        val logos = com.bscott.glasstv.data.ChannelLogos
        logos.init(RuntimeEnvironment.getApplication())
        fun file(name: String, group: String? = null) = logos.find(name, group)?.substringAfterLast("/countries/")
        assertEquals("united-kingdom/bbc-one-uk.png", file("UK: BBC One HD"))
        assertEquals("united-kingdom/bbc-one-uk.png", file("BBC ONE FHD", "UK | Entertainment"))
        assertTrue(file("DE: ARD")!!.startsWith("germany/"))
        assertTrue(file("ARD", "Germany")!!.startsWith("germany/"))
        assertTrue(file("IT: Rai 1")!!.startsWith("italy/"))
        // A country tag is only a known code, not any short word.
        assertEquals(listOf("united-kingdom", "united-states", "ireland", "international", "world-europe"), logos.countriesFor("BBC - One", null))
        assertNull(file("Totally Unknown Channel 123"))
    }

    // ------------------------------------------------------------ staying open

    private fun ep(n: Int, key: String, url: String) = com.bscott.glasstv.data.Episode(
        key, 1, n, "E$n", null, null, null, com.bscott.glasstv.data.StreamSource("p", "P", url, ""),
    )

    /** A provider listing an episode twice used to close Halo when the series was opened. */
    @Test fun repeatedEpisodesGetTheirOwnKeys() {
        val eps = com.bscott.glasstv.data.uniqueEpisodes(
            listOf(ep(1, "s:1:1", "http://a/1"), ep(1, "s:1:1", "http://a/1"), ep(1, "s:1:1", "http://a/1hd"), ep(2, "s:1:2", "http://a/2")),
        )
        assertEquals(listOf("s:1:1", "s:1:1#2", "s:1:2"), eps.map { it.key })
    }

    @Test fun updateWaitsForAQuietMoment() {
        fun ok(ageH: Int, openS: Int, idleS: Int, playing: Boolean = false, onScreen: Boolean = true) =
            com.bscott.glasstv.data.Background.refreshMoment(ageH * 3_600_000L, openS * 1000L, idleS * 1000L, playing, onScreen)
        assertFalse(ok(10, 5, 5))                      // just opened
        assertFalse(ok(10, 400, 3))                    // using the remote
        assertFalse(ok(100, 4000, 4000, playing = true)) // never during a video
        assertTrue(ok(10, 160, 31))
        assertTrue(ok(30, 95, 11))                     // a day old: less patient
        assertTrue(ok(72, 61, 6))
        assertTrue(ok(10, 10, 1, onScreen = false))    // behind something else
    }

    @Test fun reopensOnceNotForever() {
        val now = 10_000_000L
        assertTrue(CrashGuard.mayReopen(true, 0L, now))
        assertFalse(CrashGuard.mayReopen(true, now - 20_000, now))
        assertTrue(CrashGuard.mayReopen(true, now - 61_000, now))
        assertFalse(CrashGuard.mayReopen(false, 0L, now)) // not over another app
    }

    @Test fun knowsWhyAndroidClosedIt() {
        assertTrue(CrashGuard.exitReason(android.app.ApplicationExitInfo.REASON_ANR, true)!!.contains("stopped responding"))
        assertTrue(CrashGuard.exitReason(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, true)!!.contains("memory"))
        assertNull(CrashGuard.exitReason(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, false)) // normal tidy-up in the background
        assertNull(CrashGuard.exitReason(android.app.ApplicationExitInfo.REASON_USER_REQUESTED, true))
    }

    /** The quick title index must give exactly what the full rules give. */
    @Test fun quickTitleKeysMatchTheFullRules() {
        val keys = com.bscott.glasstv.data.TitleKeys()
        val titles = listOf(
            "The Matrix", "Spider-Man: No Way Home", "Mission: Impossible", "Fast & Furious 9", "Dr. Strangelove", "Se7en", "WALL-E", "Amélie",
            "Sub Zero", "9-1-1", "24", "1080", "Raw", "The Raid 2", "Marvel's Agents of S.H.I.E.L.D.", "What’s Love Got to Do with It?", "Law & Order", "",
        )
        val before = listOf("", "EN - ", "UK: ", "[EN] ", "TOP - ", "33. ", " 7. ", "P+ - ", "NEW-", "Best: ")
        val after = listOf("", " (2022)", " [4K]", " HD", " 1080p", " S01E02", " h.264", " + More", "!", " - 2019")
        for (b in before) for (t in titles) for (a in after) {
            val name = b + t + a
            val want = com.bscott.glasstv.data.LibraryMatcher.key(name)
            assertEquals(name, want, keys.key(name))
            assertEquals(name, want.hashCode(), keys.hash(name))
        }
    }

    /** Screens must use SafeEffect/safeState/rememberSafeScope: an error in the originals closes the app. */
    @Test fun screensOnlyUseSafeWork() {
        val ui = java.io.File("src/main/java/com/bscott/glasstv/ui")
        assertTrue(ui.isDirectory)
        val raw = Regex("\\b(LaunchedEffect|produceState|rememberCoroutineScope)\\s*[<(]")
        val bad = ui.listFiles()!!.filter { it.name != "Safe.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (raw.containsMatchIn(l)) "${f.name}:${i + 1}" else null }
        }
        assertEquals(emptyList<String>(), bad)
    }

    // ------------------------------------------------------------ missing episodes

    /** "group season number title", as a provider lists them. */
    private fun listed(vararg rows: String) = rows.map { r ->
        val p = r.split(' ', limit = 4)
        com.bscott.glasstv.data.ListedEpisode(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toIntOrNull(), p.getOrNull(3))
    }
    private fun placed(vararg rows: String) = com.bscott.glasstv.data.placeEpisodes(listed(*rows))
    private fun gaps(vararg rows: String) = listed(*rows).let { com.bscott.glasstv.data.episodeGaps(it, com.bscott.glasstv.data.placeEpisodes(it)) }

    @Test fun findsAnEpisodeTheProviderMisnumbered() {
        // Title says 9, number says 10 (so two tens), or a second 8.
        assertEquals(listOf(7, 8, 9, 10), placed("1 1 7 X S01E07", "1 1 8 X S01E08", "1 1 10 X S01E09", "1 1 10 X S01E10").map { it.second })
        assertEquals(listOf(7, 8, 9, 10), placed("1 1 7 X S01E07", "1 1 8 X S01E08", "1 1 8 X S01E09", "1 1 10 X S01E10").map { it.second })
        // Everything after 8 is one too high.
        assertEquals(listOf(7, 8, 9, 10, 11), placed("1 1 7 X S01E07", "1 1 8 X S01E08", "1 1 10 X S01E09", "1 1 11 X S01E10", "1 1 12 X S01E11").map { it.second })
        // Listed in season 2 but labelled season 1.
        assertEquals(listOf(2 to 1, 2 to 2, 2 to 3, 2 to 4), placed("2 2 1", "2 2 2", "2 1 3", "2 2 4"))
    }

    @Test fun leavesGoodNumberingAlone() {
        // All seasons lumped into one group: the episodes' own seasons are right.
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1, 2 to 2, 2 to 3), placed("1 1 1", "1 1 2", "1 1 3", "1 2 1", "1 2 2", "1 2 3"))
        // Titles that number differently from start to end don't move anything.
        assertEquals(listOf(1, 2, 3), placed("1 1 1 X S01E11", "1 1 2 X S01E12", "1 1 3 X S01E13").map { it.second })
        assertEquals(listOf(1, 2, 3), placed("1 1 x A", "1 1 x B", "1 1 x C").map { it.second }) // no numbers at all
    }

    @Test fun saysWhichEpisodeIsMissing() {
        assertEquals(mapOf(1 to listOf(9)), gaps("1 1 7", "1 1 8", "1 1 10"))
        assertEquals(emptyMap<Int, List<Int>>(), gaps("1 1 7 X S01E07", "1 1 8 X S01E08-E09", "1 1 10 X S01E10")) // a double episode
        assertEquals(emptyMap<Int, List<Int>>(), gaps("1 1 101", "1 1 201", "1 1 301")) // its own numbering
        assertEquals("Episode 9 hasn't been sent by your provider", com.bscott.glasstv.data.gapNote(listOf(9), 1))
        assertEquals("Episodes 3, 4 and 9 aren't in this version – try another above", com.bscott.glasstv.data.gapNote(listOf(3, 4, 9), 2))
        assertNull(com.bscott.glasstv.data.gapNote(emptyList(), 1))
    }

    /** Two episodes given the same link are still two episodes (build 139 hid the second). */
    @Test fun sharedLinkDoesNotHideAnEpisode() {
        val eps = com.bscott.glasstv.data.uniqueEpisodes(listOf(ep(8, "s:1:8", "http://a/8"), ep(9, "s:1:9", "http://a/8"), ep(10, "s:1:10", "http://a/10")))
        assertEquals(listOf(8, 9, 10), eps.map { it.episode })
    }

    @Test fun readsAProvidersSeriesPage() {
        val dir = java.io.File(System.getProperty("java.io.tmpdir"), "halo-series-test")
        val client = com.bscott.glasstv.data.XtreamClient(
            com.bscott.glasstv.data.ProviderConfig("p", "P", com.bscott.glasstv.data.ProviderType.XTREAM, "http://h.example", "u", "p"), com.bscott.glasstv.data.DiskCache(dir),
        )
        val item = com.bscott.glasstv.data.SeriesItem("s:x", "p", "X", null, null, null, null, null, null, null, 1L, "5")
        fun e(id: Int, n: String, t: String) = """{"id":"$id","episode_num":$n,"season":1,"title":"$t","container_extension":"mkv"}"""
        val d = client.parseSeries(item, org.json.JSONObject("""{"episodes":{"1":[${e(1, "1", "X - S01E01 - One")},${e(2, "\"2\"", "X - S01E02 - Two")},${e(4, "4", "X - S01E04 - Four")}]}}"""))
        assertEquals(listOf(1, 2, 4), d.seasons.getValue(1).map { it.episode })
        assertEquals("Two", d.seasons.getValue(1)[1].title)
        assertEquals(mapOf(1 to listOf(3)), d.gaps)
    }

    // ------------------------------------------------------------ subtitles inside the video

    private fun text(language: String?, label: String? = null, flags: Int = 0, mime: String = "application/x-subrip") =
        androidx.media3.common.Format.Builder().setId("${language}$label$flags").setSampleMimeType(mime).setLanguage(language).setLabel(label).setSelectionFlags(flags).build()
    private val forcedDefault = androidx.media3.common.C.SELECTION_FLAG_FORCED or androidx.media3.common.C.SELECTION_FLAG_DEFAULT
    private fun tracks(vararg f: androidx.media3.common.Format) = f.mapIndexedNotNull { i, x -> com.bscott.glasstv.player.SubtitleTracks.of(x, i, 0) }

    /** What the player library itself picks from these tracks, set up as Halo sets it up. */
    private fun libraryPicks(ignoreDefault: Boolean, vararg f: androidx.media3.common.Format): String? {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(ctx)
        selector.parameters = selector.buildUponParameters().setPreferredTextLanguage("en")
            .apply { if (ignoreDefault) setIgnoredTextSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT) }.build()
        selector.init({ }, androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(ctx).build())
        val renderer = object : androidx.media3.exoplayer.RendererCapabilities {
            override fun getName() = "text"
            override fun getTrackType() = androidx.media3.common.C.TRACK_TYPE_TEXT
            override fun supportsFormat(format: androidx.media3.common.Format) = androidx.media3.exoplayer.RendererCapabilities.create(androidx.media3.common.C.FORMAT_HANDLED)
            override fun supportsMixedMimeTypeAdaptation() = androidx.media3.exoplayer.RendererCapabilities.ADAPTIVE_NOT_SUPPORTED
        }
        val groups = androidx.media3.exoplayer.source.TrackGroupArray(*f.map { androidx.media3.common.TrackGroup(it.id!!, it) }.toTypedArray())
        val r = selector.selectTracks(arrayOf(renderer), groups, androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(Any()), androidx.media3.common.Timeline.EMPTY)
        return r.selections[0]?.selectedFormat?.id
    }

    /** The cause of "subtitles don't show every time someone talks". */
    @Test fun fullSubtitlesBeatForcedOnes() {
        val forced = text("eng", "English (Forced)", forcedDefault)
        val full = text("eng", "English")
        assertEquals(forced.id, libraryPicks(false, forced, full)) // left to itself, the library picks the forced one
        assertEquals(full.id, libraryPicks(true, forced, full))
        assertEquals("English", com.bscott.glasstv.player.SubtitleTracks.full(tracks(forced, full), "en")?.label)
    }

    @Test fun picksSubtitleTracksSensibly() {
        val t = com.bscott.glasstv.player.SubtitleTracks
        // Only a forced track, or only other languages: nothing full, so Halo looks online.
        assertNull(t.full(tracks(text("eng", null, forcedDefault)), "en"))
        assertNull(t.full(tracks(text("eng", "Signs & Songs")), "en"))
        assertNull(t.full(tracks(text("ara"), text("fra", "French")), "en"))
        assertNull(t.full(tracks(text("eng", "Director's commentary")), "en"))
        // ...with the partial one kept for when online has nothing either.
        assertEquals(true, t.fallback(tracks(text("ara"), text("eng", null, forcedDefault)), "en")?.partial)
        assertNull(t.fallback(tracks(text("ara")), "en"))
        // Regular before SDH; SDH if that's all there is; the name counts when there's no language.
        assertEquals("English", t.full(tracks(text("eng", "English [SDH]"), text("en-GB", "English")), "en")?.label)
        assertEquals("English [SDH]", t.full(tracks(text("eng", "English [SDH]")), "en")?.label)
        assertEquals("English", t.full(tracks(text(null, "English")), "en")?.label)
        // The caption track every .ts file claims to have isn't subtitles.
        assertTrue(tracks(text(null, null, 0, "application/cea-608")).isEmpty())
    }

    @Test fun noticesAnUnlabelledPartialTrack() {
        val t = com.bscott.glasstv.player.SubtitleTracks
        assertTrue(t.quiet(3, 120_000) && t.missingLines(3, 24))
        assertFalse(t.quiet(20, 120_000))       // plenty of lines
        assertFalse(t.missingLines(2, 3))       // a quiet scene: the full one is quiet too
        assertFalse(t.missingLines(15, 24))     // same lines, split differently
        // One disc of a two-disc film.
        val half = List(900) { com.bscott.glasstv.data.Cue(it * 5_000L, it * 5_000L + 2_000, "x") }
        assertTrue(com.bscott.glasstv.data.SubtitleParser.looksPartial(half, 152 * 60_000L))
        assertFalse(com.bscott.glasstv.data.SubtitleParser.looksPartial(half, 80 * 60_000L))
    }
}
