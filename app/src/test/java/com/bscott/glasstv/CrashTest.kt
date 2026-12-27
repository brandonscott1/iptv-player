package com.bscott.glasstv

import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import coil.Coil
import coil.ImageLoader
import coil.test.FakeImageLoaderEngine
import com.bscott.glasstv.data.CastMember
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.data.Diag
import com.bscott.glasstv.data.Episode
import com.bscott.glasstv.data.FilmCollection
import com.bscott.glasstv.data.KidsSet
import com.bscott.glasstv.data.Programme
import com.bscott.glasstv.data.ProviderConfig
import com.bscott.glasstv.data.ProviderType
import com.bscott.glasstv.data.SeriesItem
import com.bscott.glasstv.data.StreamSource
import com.bscott.glasstv.data.TmdbListItem
import com.bscott.glasstv.data.TmdbLists
import com.bscott.glasstv.data.TmdbRowDef
import com.bscott.glasstv.data.VodItem
import com.bscott.glasstv.data.WatchProgress
import com.bscott.glasstv.ui.*
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random

/**
 * Tries to crash Halo. The real app, with the worst data a provider could send (repeats, blanks,
 * missing pictures, programmes that end before they start), is opened on every screen, then driven
 * with thousands of random remote presses while its library is swapped underneath it.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CrashTest {

    @get:Rule val compose = createComposeRule()

    private val repo get() = GlassApp.repo
    private val now = System.currentTimeMillis()
    private fun src(n: Int) = StreamSource("p1", "Provider", "http://a/movie/$n.mp4", "", "HD", "Drama")

    private fun film(i: Int, name: String, poster: String? = null, cat: String? = "Drama", year: String? = "2020", key: String = "film$i-$year") =
        VodItem(key, "p1", name, poster, cat, listOf("7.1", null, "abc", "")[i % 4], year, 1000L - i, null, if (i % 9 == 8) emptyList() else listOf(src(i), src(i + 5000)).take(1 + i % 2), null, null, null)

    private fun episode(series: String, s: Int, e: Int, n: Int) =
        Episode("$series:$s:$e", s, e, listOf("Pilot", "", "Episode $e", "A very long title ".repeat(12))[n % 4], if (n % 3 == 0) null else 1500, null, null, src(9000 + n))

    /** Everything wrong at once. */
    private fun awful(size: Int = 60, seed: Int = 1): Catalogue {
        val r = Random(seed)
        val names = listOf("Halloween", "", " ", "???", "Ünïcödé — ★ 电影", "A".repeat(300), "2012", "S01E01", "[4K]", "The Same Name", "The Same Name")
        val cats = listOf("Drama", "All", "Discover", "My List", "Collections", "Genres", "Favourites", "", "Kids", null, "EN | " + "Long category ".repeat(8))
        val films = List(size) { i -> film(i, names[i % names.size], cat = cats[i % cats.size], year = listOf("2020", null, "0", "20xx")[i % 4]) }
        val series = List(size / 2) { i ->
            val k = "s:show$i"
            val eps = when (i % 4) {
                0 -> listOf(episode(k, 1, 1, 0), episode(k, 1, 1, 1), episode(k, 1, 1, 1), episode(k, 1, 2, 2), episode(k, 0, 0, 3), episode(k, 0, 0, 4), episode(k, 3, 7, 5)) // repeats, season 0, gaps
                1 -> emptyList()
                2 -> List(40) { n -> episode(k, 1 + n / 20, 1, n) } // every episode numbered 1
                else -> List(12) { n -> episode(k, 1, n + 1, n) }
            }
            SeriesItem(k, "p1", names[(i + 3) % names.size], null, null, if (i % 2 == 0) null else "Plot ".repeat(400), if (i % 3 == 0) "," else "Drama, Crime", if (i % 2 == 0) null else "2019", null, cats[(i + 2) % cats.size], i.toLong(), null, m3uEpisodes = eps)
        }
        val channels = List(size) { i ->
            Channel("ch$i", if (i % 5 == 0) 0 else i, names[i % names.size], if (i % 3 == 0) "http://x/$i.png" else null, cats[(i + 1) % cats.size], emptyList(), if (i % 7 == 6) emptyList() else listOf(src(i)), if (i % 2 == 0) "4K" else null, i % 2 == 0)
        }
        val epg = channels.filterIndexed { i, _ -> i % 4 != 3 }.associate { ch ->
            ch.key to List(r.nextInt(0, 30)) { n ->
                val start = now - 3_600_000L + n * 900_000L + (if (n % 5 == 0) -900_000L else 0L) // overlaps and repeats
                val len = listOf(1_800_000L, 0L, 60_000L, -600_000L, 90_000_000L)[n % 5]
                Programme(start, start + len, listOf("News", "", "Film ".repeat(60))[n % 3], if (n % 2 == 0) null else "")
            }
        }
        return Catalogue(
            channels = channels, channelGroups = channels.mapNotNull { it.group }.distinct(),
            movies = films, movieCategories = films.mapNotNull { it.category }.distinct(),
            series = series, seriesCategories = series.mapNotNull { it.category }.distinct(), epg = epg,
        )
    }

    private fun lists(c: Catalogue): TmdbLists {
        fun item(i: Int, m: VodItem) = TmdbListItem(i % 7, false, m.name, m.name, m.year, null, null, null, listOf(16))
        fun item(i: Int, s: SeriesItem) = TmdbListItem(i % 5, true, s.name, s.name, s.year, null, null, "8.0")
        val defs = listOf("f-trending", "f-popular", "f-top", "f-g16").map { TmdbRowDef(it, it, false, "", emptyMap(), 0, 1) } +
            listOf("s-trending", "s-popular").map { TmdbRowDef(it, it, true, "", emptyMap(), 0, 1) }
        return TmdbLists(defs, defs.associate { d -> d.id to if (d.tv) c.series.mapIndexed(::item) else c.movies.mapIndexed(::item) }, now)
    }

    @Before
    fun setUp() {
        PreviewMode.enabled = true
        PreviewMode.typed = "same"
        androidx.test.espresso.IdlingPolicies.setMasterPolicyTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        val ctx = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        Coil.setImageLoader(
            ImageLoader.Builder(ctx)
                .components { add(FakeImageLoaderEngine.Builder().default(ColorDrawable(0xFF1A2030.toInt())).build()) }
                .dispatcher(Dispatchers.Unconfined).crossfade(false).build(),
        )
        Thread.sleep(300)
        Diag.clear()
        val store = repo.store
        store.saveProviders(listOf(ProviderConfig("p1", "Provider", ProviderType.M3U, "http://127.0.0.1:9/x.m3u")))
        store.saveProfile(store.active.value.copy(name = "Brandon", kids = false))
        show(awful())
        repo.setCastForPreview(List(9) { CastMember(it % 4, "Someone", if (it % 2 == 0) null else "", null) }) // people listed twice
        repo.setCollectionsForPreview(List(6) { FilmCollection(it % 3, "Collection $it", null, null, null, listOf("film0-2020", "film4-2020", "film4-2020", "gone")) })
        repo.setKidsForPreview(KidsSet(listOf("film0-2020", "film0-2020", "film4-2020"), listOf("s:show0", "s:show2", "s:show3")))
        listOf("f:film0-2020", "f:film4-2020", "s:show0", "f:gone").forEach { store.toggleMyList(it) }
        store.toggleFavourite("ch1"); store.toggleFavourite("gone")
        store.lastChannelKey = "ch2"
        listOf(
            WatchProgress("m:film0-2020", "movie", "", "", null, 600_000, 6_000_000, now, "film0-2020"),
            WatchProgress("m:gone", "movie", "Gone", "", null, 600_000, 6_000_000, now - 1, "gone"),
            WatchProgress("s:show0:1:1", "episode", "Show", "S1 E1", null, 1_000_000, 1_000_000, now - 2, "s:show0", 1, 1),
            WatchProgress("s:show2:1:1", "episode", "Show", "S1 E1", null, 400_000, 1_000_000, now - 3, "s:show2", 1, 1),
            WatchProgress("s:gone:1:1", "episode", "Show", "", null, 400_000, 1_000_000, now - 4, "s:gone", 0, 0),
            WatchProgress("m:film8-2020", "movie", "No length", "", null, 5, 0, now - 5, "film8-2020"),
        ).forEach(store::saveProgress)
    }

    @org.junit.After fun tearDown() { PreviewMode.typed = null }

    private fun show(c: Catalogue) {
        repo.setCatalogueForPreview(c)
        repo.setTmdbListsForPreview(lists(c))
    }

    private fun settle(ms: Long = 250) {
        compose.waitForIdle(); Thread.sleep(ms); compose.waitForIdle()
    }

    private fun press(k: Key) {
        // The top window: a menu or dialog when one is open.
        compose.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(k) }
    }

    /** Errors Halo swallowed to stay open: still bugs, so the tests fail on them. */
    private fun assertNothingHidden() {
        val hidden = Diag.all().filter { "Recovered from an error" in it.message }
        assertTrue("Halo stayed open but hit errors:\n" + hidden.joinToString("\n") { "${it.tag}: ${it.message}" }, hidden.isEmpty())
    }

    @Composable
    private fun screen(nav: Navigator, r: Route) = when (r) {
        Route.Home -> HomeScreen(nav)
        is Route.Live -> LiveScreen(nav, r)
        Route.Guide -> GuideScreen(nav)
        Route.Films -> FilmsScreen(nav)
        is Route.Film -> FilmDetailScreen(nav, r.key)
        Route.SeriesList -> SeriesListScreen(nav)
        is Route.SeriesInfo -> SeriesDetailScreen(nav, r.key)
        is Route.Play -> VodPlayerScreen(nav, r.req)
        Route.Search -> SearchScreen(nav)
        Route.Settings -> SettingsScreen(nav)
        Route.Profiles -> ProfilesScreen(nav)
        Route.Hidden -> HiddenScreen(nav)
        Route.Languages -> LanguagesScreen(nav)
        Route.StreamTest -> StreamTestScreen(nav)
        Route.Diagnostics -> DiagnosticsScreen(nav)
        Route.KidsHome -> KidsHomeScreen(nav)
        is Route.KidsSeries -> KidsSeriesScreen(nav, r.key)
        is Route.Collection -> CollectionScreen(nav, r.id)
        is Route.Genre -> GenreScreen(nav, r.tv, r.id)
        is Route.ProfileEdit -> ProfileEditScreen(nav, r.id)
    }

    private fun play(kind: String, ref: String, sources: List<StreamSource>) =
        Route.Play(PlayRequest("x", kind, "", "", null, sources, ref, 1, 1))

    private val everything: List<Route> by lazy {
        listOf(
            Route.Home, Route.Live(null, true), Route.Live("ch6", false), Route.Live("gone", true), Route.Guide, Route.Films, Route.SeriesList,
            Route.Film("film0-2020"), Route.Film("film8-2020"), Route.Film("gone"),
            Route.SeriesInfo("s:show0"), Route.SeriesInfo("s:show1"), Route.SeriesInfo("s:show2"), Route.SeriesInfo("gone"),
            play("movie", "film0-2020", listOf(src(1))), play("episode", "s:show0", emptyList()), play("episode", "gone", listOf(src(2))),
            Route.Search, Route.Settings, Route.Profiles, Route.Hidden, Route.Languages, Route.StreamTest, Route.Diagnostics,
            Route.KidsHome, Route.KidsSeries("s:show0"), Route.KidsSeries("gone"), Route.Collection(0), Route.Collection(99),
            Route.Genre(false, 18), Route.Genre(true, 80), Route.Genre(true, -5), Route.ProfileEdit(null), Route.ProfileEdit("gone"),
        )
    }

    /** Every screen opens with awful data, survives the library vanishing, coming back and changing. */
    @Test fun everyScreenSurvivesAwfulData() {
        var at by mutableStateOf(0)
        compose.setContent {
            MaterialTheme { CalmScrolling { Box(Modifier.fillMaxSize().background(G.Bg)) {
                key(at) { screen(Navigator(listOf(Route.Home, everything[at])), everything[at]) }
            } } }
        }
        for (i in everything.indices) {
            val where = everything[i].toString().take(60)
            try {
                compose.runOnIdle { at = i }
                settle()
                press(Key.DirectionDown); press(Key.DirectionRight); press(Key.DirectionDown)
                show(Catalogue()); settle(150)
                press(Key.DirectionDown); press(Key.DirectionUp)
                show(awful(24, i)); settle(150)
                press(Key.DirectionDown); press(Key.DirectionRight)
                show(awful()); settle(100)
            } catch (t: Throwable) {
                throw AssertionError("Crashed on $where: $t", t)
            }
        }
        assertNothingHidden()
    }

    private fun drive(seed: Int, seconds: Int) {
        val r = Random(seed)
        val home = if (repo.store.active.value.kids) Route.KidsHome else Route.Home
        val nav = Navigator(listOf(home))
        compose.setContent { GlassTvApp(nav) }
        settle(500)
        val until = System.currentTimeMillis() + seconds * 1000L
        var lastBack = 0L
        var steps = 0
        val recent = ArrayDeque<String>()
        val seen = java.util.TreeMap<String, Int>()
        while (System.currentTimeMillis() < until) {
            steps++
            seen.merge(com.bscott.glasstv.data.Smoothness.screen, 1, Int::plus)
            var k = when (r.nextInt(100)) {
                in 0..27 -> Key.DirectionDown
                in 28..45 -> Key.DirectionRight
                in 46..58 -> Key.DirectionUp
                in 59..68 -> Key.DirectionLeft
                in 69..88 -> Key.DirectionCenter
                in 89..93 -> Key.Back
                94 -> Key.Menu
                95 -> Key.MediaPlayPause
                96 -> Key.MediaFastForward
                97 -> Key.MediaRewind
                98 -> Key.ChannelUp
                else -> Key.ChannelDown
            }
            // Two Backs in a row on the first screen would (rightly) close the app.
            if (k == Key.Back && !nav.canGoBack) { if (System.currentTimeMillis() - lastBack < 3_000) k = Key.DirectionDown else lastBack = System.currentTimeMillis() }
            recent.addLast("${com.bscott.glasstv.data.Smoothness.screen}:${k.keyCode shr 32}")
            if (recent.size > 25) recent.removeFirst()
            try {
                press(k)
                // Somewhere else: every screen gets its share of presses.
                if (steps % 40 == 0) compose.runOnIdle {
                    if (nav.stack.size > 8) nav.tab(home)
                    nav.go(everything[r.nextInt(everything.size)])
                }
                if (r.nextInt(12) == 0) Thread.sleep(40) // time for background work to land
                // The library updating while you're using it.
                when (r.nextInt(60)) {
                    0 -> show(awful(24, steps))
                    1 -> show(awful(60, steps))
                    2 -> { show(Catalogue()); press(Key.DirectionDown); show(awful()) }
                    3 -> repo.setCatalogueForPreview(repo.catalogue.value.copy(epg = emptyMap()))
                }
                if (steps % 10 == 0) compose.waitForIdle()
            } catch (t: Throwable) {
                throw AssertionError("Crashed after $steps presses (seed $seed). Last: ${recent.joinToString(" ")}\n$t", t)
            }
        }
        java.io.File("build/robot.txt").appendText("Robot $seed: $steps presses without a crash. Presses per screen: $seen\n")
        assertNothingHidden()
    }

    @Test fun robotOne() = drive(1, 60)
    @Test fun robotTwo() = drive(2, 60)
    @Test fun robotThree() = drive(3, 60)

    @Test fun robotOnKidsProfile() {
        repo.store.saveProfile(repo.store.active.value.copy(kids = true))
        drive(4, 45)
    }
    @Test fun robotOnKidsProfileAgain() {
        repo.store.saveProfile(repo.store.active.value.copy(kids = true))
        drive(System.currentTimeMillis().toInt(), 45)
    }
    /** A different route every build. */
    @Test fun robotSomewhereNew() = drive((System.currentTimeMillis() / 1000).toInt(), 60)
}
