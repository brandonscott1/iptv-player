package com.bscott.glasstv

import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import coil.Coil
import coil.ImageLoader
import coil.test.FakeImageLoaderEngine
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Channel
import com.bscott.glasstv.data.ChannelMatcher
import com.bscott.glasstv.data.Episode
import com.bscott.glasstv.data.Programme
import com.bscott.glasstv.data.ProviderConfig
import com.bscott.glasstv.data.ProviderType
import com.bscott.glasstv.data.SeriesItem
import com.bscott.glasstv.data.StreamSource
import com.bscott.glasstv.data.VodItem
import com.bscott.glasstv.data.WatchProgress
import com.bscott.glasstv.ui.FilmDetailScreen
import com.bscott.glasstv.ui.FilmsScreen
import com.bscott.glasstv.ui.G
import com.bscott.glasstv.ui.GuideScreen
import com.bscott.glasstv.ui.HomeScreen
import com.bscott.glasstv.ui.LiveScreen
import com.bscott.glasstv.ui.Navigator
import com.bscott.glasstv.ui.PinPad
import com.bscott.glasstv.ui.ProfilesScreen
import com.bscott.glasstv.ui.Route
import com.bscott.glasstv.ui.SeriesDetailScreen
import com.bscott.glasstv.ui.SeriesListScreen
import com.bscott.glasstv.ui.SettingsScreen
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every main screen at 1920×1080 (960×540dp @2x, like the Fire TV)
 * with realistic fake data, into app/build/outputs/roborazzi/.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val art = listOf(
        "cw0", "cw1", "cw2", "cw3", "ep0", "ep1", "ep2", "ep3", "football", "lighthouse", "news", "racing", "whale",
        "logo101", "logo102", "logo103", "logo104", "logo105", "logo106", "logo107", "logo108",
    )

    private fun drawable(name: String): Drawable {
        val ctx = RuntimeEnvironment.getApplication()
        val stream = javaClass.classLoader!!.getResourceAsStream("art/$name.jpg")
            ?: javaClass.classLoader!!.getResourceAsStream("art/$name.png")
            ?: return ColorDrawable(0xFF1A2030.toInt())
        return BitmapDrawable(ctx.resources, stream.use { BitmapFactory.decodeStream(it) })
    }

    @Before
    fun setUp() {
        PreviewMode.enabled = true
        PreviewMode.video = "art://football"
        val ctx = RuntimeEnvironment.getApplication()
        val engine = FakeImageLoaderEngine.Builder()
            .apply { art.forEach { intercept("art://$it", drawable(it)) } }
            .default(ColorDrawable(0xFF1A2030.toInt()))
            .build()
        Coil.setImageLoader(
            ImageLoader.Builder(ctx)
                .components { add(engine) }
                .dispatcher(Dispatchers.Unconfined)
                .crossfade(false)
                .build()
        )

        Thread.sleep(300) // let the app's startup load (no providers) finish first
        val repo = GlassApp.repo
        val store = repo.store
        store.saveProviders(
            listOf(
                ProviderConfig("p1", "Provider A", ProviderType.XTREAM, "http://line.provider-a.tv:8080", "brandon", "secret"),
                ProviderConfig("p2", "Provider B", ProviderType.M3U, "http://provider-b.tv/get.php?username=brandon&password=secret"),
            )
        )
        store.saveProfile(store.active.value.copy(name = "Brandon"))
        repo.setCatalogueForPreview(catalogue())
        store.lastChannelKey = key("ARENA 01")
        listOf("ARENA 01", "LUMA ONE", "WILDFRAME", "NORTHLINE", "SOLSTICE").forEach { store.toggleFavourite(key(it)) }
        seedProgress()
    }

    // ------------------------------------------------------------ fixtures

    private fun key(name: String) = ChannelMatcher.normalize(name)
    private val half = 30 * 60_000L
    private val base = System.currentTimeMillis().let { it - it % half }
    private fun at(min: Int) = base + min * 60_000L

    private fun catalogue(): Catalogue {
        val a = { n: Int -> StreamSource("p1", "Provider A", "http://a/live/$n.ts", "") }
        val b = { n: Int -> StreamSource("p2", "Provider B", "http://b/live/$n.ts", "") }
        data class Ch(val n: Int, val name: String, val group: String, val q: String?, val catchup: Boolean, val backup: Boolean, val shows: List<Triple<Int, Int, String>>)
        val defs = listOf(
            Ch(101, "LUMA ONE", "News", "4K", true, true, listOf(Triple(-30, 0, "Evening Briefing"), Triple(0, 60, "The Evening Edit"), Triple(60, 150, "Parallel Lives"))),
            Ch(102, "NORTHLINE", "Entertainment", "HD", true, false, listOf(Triple(-30, 0, "City Stories"), Triple(0, 60, "City After Dark"), Triple(60, 150, "Night Shift"))),
            Ch(103, "ARENA 01", "Sports", "HD", true, true, listOf(Triple(-30, 45, "Westhaven v Eastborough"), Triple(45, 90, "The Final Whistle"), Triple(90, 180, "Sport Tonight"))),
            Ch(104, "WILDFRAME", "Documentaries", "4K", true, true, listOf(Triple(-30, 0, "Coastal Trails"), Triple(0, 60, "Wild Atlantic"), Triple(60, 150, "The Deep"))),
            Ch(105, "LITTLE ORBIT", "Kids", "HD", true, false, listOf(Triple(-30, 0, "Starlight Club"), Triple(0, 30, "Moonbase Makers"), Triple(30, 60, "Little Explorers"), Triple(60, 150, "Dreamscape"))),
            Ch(106, "VELOCITY", "Sports", "HD", false, true, listOf(Triple(-30, 0, "Grid Report"), Triple(0, 60, "Night Circuit"), Triple(60, 150, "Race Review"))),
            Ch(107, "SOLSTICE", "Entertainment", "HD", true, false, listOf(Triple(-30, 0, "Golden Hour"), Triple(0, 60, "Sunset Sessions"), Triple(60, 150, "Afterglow"))),
            Ch(108, "PULSE 24", "Music", "HD", true, true, listOf(Triple(-30, 0, "Music Brief"), Triple(0, 60, "The Late Mix"), Triple(60, 150, "Night Tracks"))),
            Ch(109, "HARBOUR TV", "UK", null, false, false, listOf(Triple(-30, 30, "Harbour Lights"), Triple(30, 120, "Coast Watch"))),
            Ch(110, "CINEMAX ONE", "Films", "FHD", false, true, listOf(Triple(-60, 40, "Meridian"), Triple(40, 160, "Open Water"))),
            Ch(111, "GLOBE NEWS", "News", "HD", false, false, listOf(Triple(-30, 30, "World Tonight"), Triple(30, 90, "Business Hour"))),
            Ch(112, "TRACKSIDE", "Sports", "HD", false, true, listOf(Triple(-15, 75, "Motor Weekly"), Triple(75, 165, "Pit Lane"))),
        )
        val channels = defs.map { d ->
            Channel(
                key = key(d.name), number = d.n, name = d.name,
                logo = if (d.n <= 108) "art://logo${d.n}" else null,
                group = d.group, epgIds = emptyList(),
                sources = if (d.backup) listOf(a(d.n), b(d.n)) else listOf(a(d.n)),
                quality = d.q, catchup = d.catchup,
            )
        }
        val epg = defs.associate { d ->
            key(d.name) to d.shows.map { (s, e, t) ->
                Programme(at(s), at(e), t, if (t == "Westhaven v Eastborough") "Live from Westhaven Park. National Premier League." else "$t on ${d.name}.")
            }
        }

        val films = listOf(
            Triple("Meridian", "art://cw1", "2025"), Triple("Open Water", "art://cw2", "2024"), Triple("Beyond the Ridge", "art://cw3", "2026"),
            Triple("Night Circuit", "art://racing", "2023"), Triple("The Deep", "art://whale", "2025"), Triple("The Final Whistle", "art://football", "2024"),
            Triple("Low Tide", "art://ep1", "2022"), Triple("The Signal", "art://ep2", "2025"), Triple("Coast Road", "art://ep3", "2026"),
            Triple("Anchor Desk", "art://news", "2023"), Triple("Silent Harbour", "art://ep0", "2026"), Triple("Grid Report", "art://racing", "2021"),
            Triple("Wild Atlantic", "art://whale", "2024"), Triple("Last Orders", null, "2020"),
        )
        val movies = films.mapIndexed { i, (name, img, year) ->
            VodItem(
                key = ChannelMatcher.vodKey(name, year), providerId = "p2", name = name, poster = img,
                category = listOf("Drama", "Thriller", "Documentary", "Action")[i % 4], rating = listOf("7.4", "6.9", "8.1", null)[i % 4],
                year = year, added = 1000L - i, streamId = null,
                sources = if (i % 3 == 0) listOf(StreamSource("p2", "Provider B", "http://b/m/$i.mp4", ""), StreamSource("p1", "Provider A", "http://a/m/$i.mp4", "")) else listOf(StreamSource("p2", "Provider B", "http://b/m/$i.mp4", "")),
            )
        }

        val titlesS2 = listOf("The Return" to 48, "Low Tide" to 51, "The Signal" to 46, "A Line in the Water" to 52, "Undertow" to 49, "Breakwater" to 50, "Fog Bank" to 47, "The Last Light" to 58)
        val titlesS1 = listOf("Homecoming", "Salt", "The Keeper", "Night Ferry", "Driftwood", "The Inquest", "Spring Tide", "Beacon")
        val eps = titlesS1.mapIndexed { i, t ->
            Episode("s:thelastlight:1:${i + 1}", 1, i + 1, t, 2880 + i * 60, "art://ep${i % 4}", null, StreamSource("p2", "Provider B", "http://b/s/1$i.mp4", ""))
        } + titlesS2.mapIndexed { i, (t, m) ->
            Episode("s:thelastlight:2:${i + 1}", 2, i + 1, t, m * 60, "art://ep${i % 4}", null, StreamSource("p2", "Provider B", "http://b/s/2$i.mp4", ""))
        }
        val lastLight = SeriesItem(
            key = "s:thelastlight", providerId = "p2", name = "The Last Light",
            cover = "art://ep0", backdrop = "art://lighthouse",
            plot = "A missing boat. A town that will not talk. Detective Mara Vale returns to the coast she thought she had left behind.",
            genre = "Mystery, Drama", year = "2026", rating = "8.4", category = "Drama", added = 10, seriesId = null, m3uEpisodes = eps,
        )
        val otherSeries = listOf(
            Triple("Silent Harbour", "art://ep2", "Crime"), Triple("Open Water", "art://cw2", "Adventure"), Triple("Beyond the Ridge", "art://cw3", "Drama"),
            Triple("Grid Life", "art://racing", "Sport"), Triple("Blue Planet Deep", "art://whale", "Documentary"), Triple("The Newsroom Hour", "art://news", "Drama"),
            Triple("Matchday", "art://football", "Sport"), Triple("Cliffside", "art://ep1", "Mystery"),
        ).mapIndexed { i, (n, img, g) ->
            SeriesItem("s:" + ChannelMatcher.normalize(n), "p2", n, img, img, "$n — a GlassTV preview series.", g, (2020 + i).toString(), null, g, 5L - i, null, emptyList())
        }
        val series = listOf(lastLight) + otherSeries

        return Catalogue(
            channels = channels,
            channelGroups = channels.mapNotNull { it.group }.distinct(),
            movies = movies,
            movieCategories = movies.mapNotNull { it.category }.distinct(),
            series = series,
            seriesCategories = series.mapNotNull { it.category }.distinct(),
            epg = epg,
        )
    }

    private fun seedProgress() {
        val store = GlassApp.repo.store
        val now = System.currentTimeMillis()
        // Watched S2E1–E3, S2E4 at 45%.
        listOf(1 to 48, 2 to 51, 3 to 46).forEach { (e, m) ->
            store.saveProgress(WatchProgress("s:thelastlight:2:$e", "episode", "The Last Light", "S2 E$e", "art://ep${e - 1}", m * 60_000L, m * 60_000L, now - 100_000L + e, "s:thelastlight", 2, e))
        }
        store.saveProgress(WatchProgress("m:${ChannelMatcher.vodKey("Beyond the Ridge", "2026")}", "movie", "Beyond the Ridge", "2026 · Drama", "art://cw3", 70 * 60_000L, 96 * 60_000L, now - 40_000L, ChannelMatcher.vodKey("Beyond the Ridge", "2026")))
        store.saveProgress(WatchProgress("e:openwater:1:2", "episode", "Open Water", "S1 E2 · Deep Current", "art://cw2", 16 * 60_000L, 50 * 60_000L, now - 30_000L, "s:openwater", 1, 2))
        store.saveProgress(WatchProgress("m:${ChannelMatcher.vodKey("Meridian", "2025")}", "movie", "Meridian", "S1 E5 · Fault Lines", "art://cw1", 40 * 60_000L, 88 * 60_000L, now - 20_000L, ChannelMatcher.vodKey("Meridian", "2025")))
        store.saveProgress(WatchProgress("s:thelastlight:2:4", "episode", "The Last Light", "S2 E4 · A Line in the Water", "art://cw0", (52 * 60_000L * 0.45).toLong(), 52 * 60_000L, now - 10_000L, "s:thelastlight", 2, 4))
    }

    // ------------------------------------------------------------ helpers

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = G.Accent, background = G.Bg, surface = G.Bg)) {
                Box(Modifier.fillMaxSize().background(G.Bg)) { content() }
            }
        }
        repeat(3) {
            compose.waitForIdle()
            Thread.sleep(400)
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun nav(route: Route) = Navigator(listOf(Route.Home, route))

    // ------------------------------------------------------------ screens

    @Test fun s01_home() = shot("01-home") { HomeScreen(Navigator(listOf(Route.Home))) }

    @Test fun s02_liveList() = shot("02-live-tv") {
        val r = Route.Live(key("ARENA 01"), showList = true)
        LiveScreen(nav(r), r)
    }

    @Test fun s03_banner() = shot("03-channel-banner") {
        val r = Route.Live(key("ARENA 01"), showList = false)
        LiveScreen(nav(r), r)
    }

    @Test fun s04_guide() = shot("04-tv-guide") { GuideScreen(nav(Route.Guide)) }

    @Test fun s05_seriesDetail() = shot("05-series-detail") {
        SeriesDetailScreen(nav(Route.SeriesInfo("s:thelastlight")), "s:thelastlight")
    }

    @Test fun s06_films() = shot("06-films") { FilmsScreen(nav(Route.Films)) }

    @Test fun s07_filmDetail() = shot("07-film-detail") {
        val k = ChannelMatcher.vodKey("Meridian", "2025")
        FilmDetailScreen(nav(Route.Film(k)), k)
    }

    @Test fun s08_seriesList() = shot("08-series") { SeriesListScreen(nav(Route.SeriesList)) }

    @Test fun s09_profiles() {
        val store = GlassApp.repo.store
        store.saveProfile(store.withPin(store.newProfile("Mia").copy(colour = 3), "1234"))
        store.saveProfile(store.newProfile("Kids").copy(colour = 2))
        shot("09-profiles") { ProfilesScreen(Navigator(listOf(Route.Profiles))) }
    }

    @Test fun s10_pin() {
        val store = GlassApp.repo.store
        store.saveProfile(store.withPin(store.newProfile("Mia").copy(colour = 3), "1234"))
        shot("10-pin") {
            ProfilesScreen(Navigator(listOf(Route.Profiles)))
            PinPad(title = "Enter PIN for Mia", error = null, onPin = {}, onCancel = {})
        }
    }

    @Test fun s11_settings() = shot("11-settings") { SettingsScreen(nav(Route.Settings)) }
}
