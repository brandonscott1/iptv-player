package com.bscott.glasstv

import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performKeyInput
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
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
@OptIn(ExperimentalRoborazziApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val art = listOf(
        "cw0", "cw1", "cw2", "cw3", "ep0", "ep1", "ep2", "ep3", "football", "lighthouse", "news", "racing", "whale",
        "logo101", "logo102", "logo103", "logo104", "logo105", "logo106", "logo107", "logo108",
    )

    /** Real Creative Commons artwork downloaded by CI (see tools/fetch_preview_art.py). */
    private val real: Set<String> by lazy {
        val stream = javaClass.classLoader!!.getResourceAsStream("art/real/manifest.json") ?: return@lazy emptySet()
        val json = org.json.JSONObject(stream.bufferedReader().readText())
        json.keys().asSequence().toSet()
    }

    /** Real artwork for [slot] when available, otherwise a bundled fallback image. */
    private fun img(slot: String, fallback: String): String = if (slot in real) "art://real/$slot" else "art://$fallback"

    /** A real still if one was found, else null. */
    private fun still(film: String, n: Int = 1): String? =
        listOf("${film}_$n", "${film}_1", "${film}_2").firstOrNull { it in real }?.let { "art://real/$it" }

    /** Real still, else the real poster, else bundled fallback art. */
    private fun wide(film: String, fallback: String, n: Int = 1): String =
        still(film, n) ?: if ("${film}_poster" in real) "art://real/${film}_poster" else "art://$fallback"

    private fun poster(film: String, fallback: String): String =
        if ("${film}_poster" in real) "art://real/${film}_poster" else wide(film, fallback)

    private fun drawable(model: String): Drawable {
        val ctx = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(ctx.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        val path = model.removePrefix("art://")
        val stream = javaClass.classLoader!!.getResourceAsStream("art/$path.jpg")
            ?: javaClass.classLoader!!.getResourceAsStream("art/$path.png")
            ?: return ColorDrawable(0xFF1A2030.toInt())
        return BitmapDrawable(ctx.resources, stream.use { BitmapFactory.decodeStream(it) })
    }

    @Before
    fun setUp() {
        PreviewMode.enabled = true
        PreviewMode.video = wide("sintel", "football", 2)
        val ctx = RuntimeEnvironment.getApplication()
        val engine = FakeImageLoaderEngine.Builder()
            .apply {
                art.forEach { intercept("art://$it", drawable("art://$it")) }
                real.forEach { intercept("art://real/$it", drawable("art://real/$it")) }
            }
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
        val c = catalogue()
        repo.setCatalogueForPreview(c)
        repo.setTmdbListsForPreview(previewLists(c))
        // Age rating badges (normally from TMDB).
        val ages = listOf("12A", "PG", "U", "15", "18")
        c.movies.forEachIndexed { i, m -> repo.setAgeRatingForPreview(m.key, ages[i % ages.size]) }
        c.series.forEach { repo.setAgeRatingForPreview(it.key, "U") }
        store.lastChannelKey = key("OPEN CINEMA")
        listOf("OPEN CINEMA", "ARENA 01", "LUMA ONE", "WILDFRAME", "NORTHLINE", "SOLSTICE").forEach { store.toggleFavourite(key(it)) }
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
            Ch(100, "OPEN CINEMA", "Films", "4K", true, true, listOf(Triple(-20, 30, "Sintel"), Triple(30, 45, "Coffee Run"), Triple(45, 100, "Spring"), Triple(100, 160, "Elephants Dream"))),
            Ch(101, "LUMA ONE", "News", "4K", true, true, listOf(Triple(-30, 0, "Evening Briefing"), Triple(0, 60, "The Evening Edit"), Triple(60, 150, "Parallel Lives"))),
            Ch(102, "NORTHLINE", "Entertainment", "HD", true, false, listOf(Triple(-30, 0, "City Stories"), Triple(0, 60, "City After Dark"), Triple(60, 150, "Night Shift"))),
            Ch(103, "ARENA 01", "Sports", "HD", true, true, listOf(Triple(-30, 45, "Westhaven v Eastborough"), Triple(45, 90, "The Final Whistle"), Triple(90, 180, "Sport Tonight"))),
            Ch(104, "WILDFRAME", "Documentaries", "4K", true, true, listOf(Triple(-30, 0, "Coastal Trails"), Triple(0, 60, "Wild Atlantic"), Triple(60, 150, "The Deep"))),
            Ch(105, "LITTLE ORBIT", "Kids", "HD", true, false, listOf(Triple(-30, 0, "Caminandes"), Triple(0, 30, "Big Buck Bunny"), Triple(30, 60, "Little Explorers"), Triple(60, 150, "Dreamscape"))),
            Ch(106, "VELOCITY", "Sports", "HD", false, true, listOf(Triple(-30, 0, "Grid Report"), Triple(0, 60, "Night Circuit"), Triple(60, 150, "Race Review"))),
            Ch(107, "SOLSTICE", "Entertainment", "HD", true, false, listOf(Triple(-30, 0, "Golden Hour"), Triple(0, 60, "Sunset Sessions"), Triple(60, 150, "Afterglow"))),
            Ch(108, "PULSE 24", "Music", "HD", true, true, listOf(Triple(-30, 0, "Music Brief"), Triple(0, 60, "The Late Mix"), Triple(60, 150, "Night Tracks"))),
            Ch(109, "HARBOUR TV", "UK", null, false, false, listOf(Triple(-30, 30, "Harbour Lights"), Triple(30, 120, "Coast Watch"))),
            Ch(111, "GLOBE NEWS", "News", "HD", false, false, listOf(Triple(-30, 30, "World Tonight"), Triple(30, 90, "Business Hour"))),
            Ch(112, "TRACKSIDE", "Sports", "HD", false, true, listOf(Triple(-15, 75, "Motor Weekly"), Triple(75, 165, "Pit Lane"))),
        )
        val channels = defs.map { d ->
            Channel(
                key = key(d.name), number = d.n, name = d.name,
                logo = if (d.n in 101..108) "art://logo${d.n}" else null,
                group = d.group, epgIds = emptyList(),
                sources = if (d.backup) listOf(a(d.n), b(d.n)) else listOf(a(d.n)),
                quality = d.q, catchup = d.catchup,
            )
        }
        val descs = mapOf(
            "Sintel" to "A lone traveller crosses a frozen wilderness in search of the young dragon she once raised.",
            "Westhaven v Eastborough" to "Live from Westhaven Park. National Premier League.",
        )
        val epg = defs.associate { d ->
            key(d.name) to d.shows.map { (s, e, t) -> Programme(at(s), at(e), t, descs[t] ?: "$t on ${d.name}.") }
        }

        data class Film(val slot: String, val name: String, val year: String, val genre: String, val rating: String, val fallback: String, val plot: String)
        val films = listOf(
            Film("sintel", "Sintel", "2010", "Fantasy", "7.4", "cw0", "A lone traveller crosses a frozen wilderness in search of the young dragon she once raised, and learns what the search has cost her."),
            Film("spring", "Spring", "2019", "Fantasy", "7.2", "cw3", "A shepherd girl and her dog face ancient spirits to bring spring back to the mountains."),
            Film("sprite", "Sprite Fright", "2021", "Comedy horror", "7.0", "ep2", "A weekend in the woods goes badly wrong when a group of teenagers upsets the locals."),
            Film("bbb", "Big Buck Bunny", "2008", "Comedy", "6.5", "cw1", "A gentle giant of a rabbit takes his comic revenge on three bullying rodents."),
            Film("ed", "Elephants Dream", "2006", "Sci-fi", "6.1", "ep1", "Two men wander a vast, shifting machine that seems to have a mind of its own."),
            Film("coffee", "Coffee Run", "2020", "Animation", "6.8", "cw2", "One young woman's coffee run becomes a race through her own memories."),
            Film("charge", "Charge", "2022", "Action", "6.9", "racing", "A tense standoff over the last working power source in a frozen industrial wasteland."),
            Film("cosmos", "Cosmos Laundromat", "2015", "Drama", "7.1", "whale", "A weary sheep on a barren island meets a salesman who promises him any life he wants."),
        )
        val movies = films.mapIndexed { i, f ->
            VodItem(
                key = ChannelMatcher.vodKey(f.name, f.year), providerId = "p2", name = f.name,
                poster = poster(f.slot, f.fallback),
                category = f.genre.split(' ').first().replaceFirstChar { it.uppercase() }, rating = f.rating,
                year = f.year, added = 1000L - i, streamId = null,
                sources = listOf(StreamSource("p2", "Provider B", "http://b/m/$i.mp4", ""), StreamSource("p1", "Provider A", "http://a/m/$i.mp4", "")),
                backdrop = if (real.isEmpty()) wide(f.slot, f.fallback) else still(f.slot, if (f.slot == "sintel") 2 else 1),
                plot = f.plot,
            )
        }

        val cam = listOf("Llama Drama" to 90, "Gran Dillama" to 150, "Llamigos" to 150)
        val camEps = cam.mapIndexed { i, (t, secs) ->
            Episode("s:caminandes:1:${i + 1}", 1, i + 1, t, secs, wide("caminandes", "ep${i % 4}", (i % 2) + 1), null, StreamSource("p2", "Provider B", "http://b/s/c$i.mp4", ""))
        }
        val agentEps = listOf("Operation Barbershop").mapIndexed { i, t ->
            Episode("s:agent327:1:${i + 1}", 1, i + 1, t, 230, wide("agent327", "ep${i % 4}", i + 1), null, StreamSource("p2", "Provider B", "http://b/s/a$i.mp4", ""))
        }
        val series = listOf(
            SeriesItem(
                "s:caminandes", "p2", "Caminandes", poster("caminandes", "ep0"), wide("caminandes", "lighthouse"),
                "Koro the llama keeps finding new ways to get into trouble on the plains of Patagonia.",
                "Animation, Comedy", "2016", "7.3", "Kids", 10, null, m3uEpisodes = camEps,
            ),
            SeriesItem(
                "s:cosmoslaundromat", "p2", "Cosmos Laundromat", poster("cosmos", "whale"), wide("cosmos", "whale", 2),
                "A weary sheep on a barren island is offered any life he wants, one cycle at a time.",
                "Drama, Fantasy", "2015", "7.1", "Drama", 8, null, m3uEpisodes = emptyList(),
            ),
        )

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

    /** Stand-in for TMDB's lists, using the fixture films' own artwork. */
    private fun previewLists(c: Catalogue): com.bscott.glasstv.data.TmdbLists {
        fun item(m: VodItem, i: Int) = com.bscott.glasstv.data.TmdbListItem(i + 1, false, m.name, m.name, m.year, m.poster, m.backdrop, m.rating)
        val films = c.movies.mapIndexed { i, m -> item(m, i) }
        val defs = listOf(
            com.bscott.glasstv.data.TmdbRowDef("f-trending", "Trending films", false, "", emptyMap(), 0, 1),
            com.bscott.glasstv.data.TmdbRowDef("f-popular", "Popular in the UK", false, "", emptyMap(), 0, 1),
            com.bscott.glasstv.data.TmdbRowDef("f-g16", "Animation", false, "", emptyMap(), 0, 1),
            com.bscott.glasstv.data.TmdbRowDef("f-top", "Top rated films", false, "", emptyMap(), 0, 1),
        )
        return com.bscott.glasstv.data.TmdbLists(
            defs,
            mapOf(
                "f-trending" to films,
                "f-popular" to films.reversed(),
                "f-g16" to films.filterIndexed { i, _ -> i % 2 == 0 },
                "f-top" to films.sortedByDescending { it.rating },
            ),
            System.currentTimeMillis(),
        )
    }

    private fun seedProgress() {
        val store = GlassApp.repo.store
        val now = System.currentTimeMillis()
        listOf(1 to 90, 2 to 150).forEach { (e, secs) ->
            store.saveProgress(WatchProgress("s:caminandes:1:$e", "episode", "Caminandes", "S1 E$e", null, secs * 1000L, secs * 1000L, now - 100_000L + e, "s:caminandes", 1, e))
        }
        store.saveProgress(WatchProgress("m:${ChannelMatcher.vodKey("Sprite Fright", "2021")}", "movie", "Sprite Fright", "2021 · Comedy horror", wide("sprite", "ep2"), 3 * 60_000L, 10 * 60_000L, now - 40_000L, ChannelMatcher.vodKey("Sprite Fright", "2021")))
        store.saveProgress(WatchProgress("m:${ChannelMatcher.vodKey("Spring", "2019")}", "movie", "Spring", "2019 · Fantasy", wide("spring", "cw3"), 2 * 60_000L, 8 * 60_000L, now - 30_000L, ChannelMatcher.vodKey("Spring", "2019")))
        store.saveProgress(WatchProgress("m:${ChannelMatcher.vodKey("Sintel", "2010")}", "movie", "Sintel", "2010 · Fantasy", wide("sintel", "cw0"), 9 * 60_000L, 15 * 60_000L, now - 20_000L, ChannelMatcher.vodKey("Sintel", "2010")))
        store.saveProgress(WatchProgress("s:caminandes:1:3", "episode", "Caminandes", "S1 E3 · Llamigos", wide("caminandes", "cw0", 2), 60_000L, 150_000L, now - 10_000L, "s:caminandes", 1, 3))
    }

    // ------------------------------------------------------------ helpers

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = G.Accent, background = G.Bg, surface = G.Bg)) {
                com.bscott.glasstv.ui.CalmScrolling { Box(Modifier.fillMaxSize().background(G.Bg)) { content() } }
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
        val r = Route.Live(key("OPEN CINEMA"), showList = true)
        LiveScreen(nav(r), r)
    }

    @Test fun s03_banner() = shot("03-channel-banner") {
        val r = Route.Live(key("OPEN CINEMA"), showList = false)
        LiveScreen(nav(r), r)
    }

    @Test fun s04_guide() = shot("04-tv-guide") { GuideScreen(nav(Route.Guide)) }

    @Test fun s05_seriesDetail() = shot("05-series-detail") {
        SeriesDetailScreen(nav(Route.SeriesInfo("s:caminandes")), "s:caminandes")
    }

    @Test fun s06_films() = shot("06-films") { FilmsScreen(nav(Route.Films)) }

    @Test fun s07_filmDetail() = shot("07-film-detail") {
        val k = ChannelMatcher.vodKey("Sintel", "2010")
        FilmDetailScreen(nav(Route.Film(k)), k)
    }

    /** Down to "More like this", back Up to Play: the whole title must be visible again. */
    @Test fun s07b_filmDetailBackUp() {
        val k = ChannelMatcher.vodKey("Sintel", "2010")
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = G.Accent, background = G.Bg, surface = G.Bg)) {
                com.bscott.glasstv.ui.CalmScrolling { Box(Modifier.fillMaxSize().background(G.Bg)) { FilmDetailScreen(nav(Route.Film(k)), k) } }
            }
        }
        repeat(3) { compose.waitForIdle(); Thread.sleep(400) }
        compose.onNode(androidx.compose.ui.test.isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        repeat(3) { compose.waitForIdle(); Thread.sleep(300) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNode(androidx.compose.ui.test.isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }
        repeat(3) { compose.waitForIdle(); Thread.sleep(300) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/07b-film-detail-back-up.png")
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

    @Test fun s12_hidden() {
        val store = GlassApp.repo.store
        store.setGroupHidden(com.bscott.glasstv.data.Hidden.LIVE, "Music", true)
        store.setGroupHidden(com.bscott.glasstv.data.Hidden.LIVE, "UK", true)
        store.setChannelHidden(key("GLOBE NEWS"), true)
        shot("12-hidden") { com.bscott.glasstv.ui.HiddenScreen(nav(Route.Hidden)) }
    }

    @Test fun s13_channelOptions() = shot("13-channel-options") {
        val r = Route.Live(key("OPEN CINEMA"), showList = true)
        LiveScreen(nav(r), r)
        com.bscott.glasstv.ui.OptionsDialog(
            title = "100  OPEN CINEMA", subtitle = "Films",
            options = listOf(
                com.bscott.glasstv.ui.MenuOption("Remove from favourites") {},
                com.bscott.glasstv.ui.MenuOption("Hide this channel") {},
                com.bscott.glasstv.ui.MenuOption("Hide category “Films”") {},
            ),
            onDismiss = {},
        )
    }

    @Test fun hidingRemovesChannelsAndCategories() {
        val repo = GlassApp.repo
        repo.store.setGroupHidden(com.bscott.glasstv.data.Hidden.LIVE, "Sports", true)
        repo.store.setChannelHidden(key("LUMA ONE"), true)
        repo.store.setGroupHidden(com.bscott.glasstv.data.Hidden.FILMS, "Fantasy", true)
        fun done(c: com.bscott.glasstv.data.Catalogue) = c.channels.none { it.group == "Sports" || it.key == key("LUMA ONE") } &&
            c.movies.none { it.category == "Fantasy" }
        var v = repo.visible.value
        repeat(60) { if (!done(v)) { Thread.sleep(50); v = repo.visible.value } }
        org.junit.Assert.assertTrue(v.channels.none { it.group == "Sports" })
        org.junit.Assert.assertTrue(v.channels.none { it.key == key("LUMA ONE") })
        org.junit.Assert.assertFalse("Sports" in v.channelGroups)
        org.junit.Assert.assertTrue(v.movies.none { it.category == "Fantasy" })
        org.junit.Assert.assertTrue(repo.catalogue.value.channels.any { it.group == "Sports" }) // full list untouched
        repo.store.unhideAll()
        repeat(50) { if (repo.visible.value.channels.none { it.group == "Sports" }) Thread.sleep(50) }
        org.junit.Assert.assertTrue(repo.visible.value.channels.any { it.group == "Sports" })
    }

    @Test fun s15_filmsAll() = shot("15-films-all") {
        val n = nav(Route.Films)
        FilmsScreen(n)
    }

    @Test fun s16_filmPlayer() = shot("16-film-player") {
        com.bscott.glasstv.ui.VodPlayerScreen(
            nav(Route.Films),
            com.bscott.glasstv.ui.PlayRequest("m:sintel", "movie", "EN - Sintel", "2010 · Fantasy", null, emptyList(), "sintel"),
        )
    }

    @Test fun s14_languages() = shot("14-languages") { com.bscott.glasstv.ui.LanguagesScreen(nav(Route.Languages)) }

    @Test fun s17_splash() = shot("17-splash") { com.bscott.glasstv.ui.HaloSplash(animate = false) }

    @Test fun s18_diagnostics() = shot("18-diagnostics") {
        com.bscott.glasstv.data.Diag.log("Playback", "Sintel · Demo: HTTP 404 at http://h.example/movie/user/pass/1.mp4?username=a&password=b")
        com.bscott.glasstv.ui.DiagnosticsScreen(nav(Route.Settings))
    }

    @Test fun s19_subtitles() = shot("19-subtitles") {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0xFF6C7A89), androidx.compose.ui.graphics.Color(0xFFD9D2C5)))
            )
        ) {
            com.bscott.glasstv.ui.NetflixSubtitle(
                "- Did you hear that?\n- <i>Stay where you are.</i>", 1,
                androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 58.dp),
            )
        }
    }

    private fun useKidsProfile() {
        val repo = GlassApp.repo
        val store = repo.store
        val kp = store.newProfile("Maya").copy(kids = true, colour = 3)
        store.saveProfile(kp)
        store.selectProfile(kp.id)
        val c = repo.catalogue.value
        repo.setKidsForPreview(com.bscott.glasstv.data.KidsSet(c.movies.map { it.key }, c.series.map { it.key }))
        store.saveProgress(WatchProgress("s:caminandes:1:2", "episode", "Caminandes", "S1 E2", wide("caminandes", "cw0", 2), 60_000L, 150_000L, System.currentTimeMillis(), "s:caminandes", 1, 2))
        Thread.sleep(500)
    }

    @Test fun s20_kidsHome() {
        useKidsProfile()
        shot("20-kids-home") { com.bscott.glasstv.ui.KidsHomeScreen(Navigator(listOf(Route.KidsHome))) }
    }

    @Test fun s21_kidsSeries() {
        useKidsProfile()
        shot("21-kids-series") { com.bscott.glasstv.ui.KidsSeriesScreen(nav(Route.KidsSeries("s:caminandes")), "s:caminandes") }
    }

    @Test fun s22_collection() {
        val repo = GlassApp.repo
        val films = repo.catalogue.value.movies.take(4)
        repo.setCollectionsForPreview(
            listOf(com.bscott.glasstv.data.FilmCollection(1, "Open Movie Collection", "Short films from the Blender Foundation, in the order they were released.", films.firstOrNull()?.poster, films.firstOrNull()?.backdrop, films.map { it.key }))
        )
        Thread.sleep(300)
        shot("22-collection") { com.bscott.glasstv.ui.CollectionScreen(nav(Route.Collection(1)), 1) }
    }

    @Test fun s23_kidsPlayer() {
        useKidsProfile()
        shot("23-kids-player") {
            com.bscott.glasstv.ui.VodPlayerScreen(
                nav(Route.Play(com.bscott.glasstv.ui.PlayRequest("s:caminandes:1:2", "episode", "Caminandes", "S1 E2 · Gran Dillama", wide("caminandes", "cw0", 2), emptyList(), "s:caminandes", 1, 2, 40_000))),
                com.bscott.glasstv.ui.PlayRequest("s:caminandes:1:2", "episode", "Caminandes", "S1 E2 · Gran Dillama", wide("caminandes", "cw0", 2), emptyList(), "s:caminandes", 1, 2, 40_000),
            )
        }
    }

    @Test fun s24_kidsUpNext() {
        useKidsProfile()
        shot("24-kids-up-next") {
            Box(Modifier.fillMaxSize()) {
                coil.compose.AsyncImage(model = wide("caminandes", "lighthouse"), contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                val c = GlassApp.repo.catalogue.value
                val picks = listOf(com.bscott.glasstv.ui.KidsPick("next", wide("caminandes", "ep1", 2), null, "Llamigos", "Next episode · 3") {}) +
                    c.movies.take(4).map { m -> com.bscott.glasstv.ui.KidsPick(m.key, m.backdrop, null, m.name, m.year) {} }
                com.bscott.glasstv.ui.KidsUpNext("Up next", picks, 7, androidx.compose.ui.focus.FocusRequester(), {})
            }
        }
    }

    @Test fun s25_filmRated() {
        val k = ChannelMatcher.vodKey("Sintel", "2010")
        GlassApp.repo.store.rate(com.bscott.glasstv.data.myListFilm(k), 1)
        shot("25-film-rated") { FilmDetailScreen(nav(Route.Film(k)), k) }
    }

    @Test fun s26_xray() {
        GlassApp.repo.setCastForPreview(
            listOf(
                com.bscott.glasstv.data.CastMember(1, "Ava Morgan", "Sintel", null),
                com.bscott.glasstv.data.CastMember(2, "Theo Lund", "Shaman", null),
                com.bscott.glasstv.data.CastMember(3, "Mira Haas", "Young Sintel", null),
                com.bscott.glasstv.data.CastMember(4, "Jonas Weber", "Scales (voice)", null),
                com.bscott.glasstv.data.CastMember(5, "Lena Ortiz", "Gatekeeper", null),
            )
        )
        val k = ChannelMatcher.vodKey("Sintel", "2010")
        val req = com.bscott.glasstv.ui.PlayRequest("m:$k", "movie", "Sintel", "2010", wide("sintel", "cw0"), emptyList(), k)
        shot("26-xray") {
            Box(Modifier.fillMaxSize()) {
                coil.compose.AsyncImage(model = wide("sintel", "cw0"), contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                com.bscott.glasstv.ui.XRayPanel(req, nav(Route.Play(req)))
            }
        }
    }

    @Test fun s27_genres() = shot("27-genres") {
        GlassApp.repo.genreArtForPreview = mapOf(
            28 to wide("charge", "racing"), 12 to wide("sintel", "cw0", 2), 16 to wide("coffee", "cw2"), 35 to wide("bbb", "cw1"),
            14 to wide("spring", "cw3"), 18 to wide("cosmos", "whale"), 27 to wide("sprite", "ep2"), 878 to wide("ed", "ep1"),
        )
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(com.bscott.glasstv.ui.G.Bg)) {
            com.bscott.glasstv.ui.GenresGrid(false, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), nav(Route.Films))
        }
    }
}
