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
}
