package com.bscott.glasstv.ui

import androidx.compose.runtime.mutableIntStateOf

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.runtime.mutableLongStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Profile
import com.bscott.glasstv.data.Store
import com.bscott.glasstv.data.StreamSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

sealed interface Route {
    data object Home : Route
    data class Live(val channelKey: String? = null, val showList: Boolean = true) : Route
    data object Guide : Route
    data object Films : Route
    data class Film(val key: String) : Route
    data object SeriesList : Route
    data class SeriesInfo(val key: String) : Route
    data class Play(val req: PlayRequest) : Route
    data object Search : Route
    data object Settings : Route
    data object Profiles : Route
    data object Hidden : Route
    data object Languages : Route
    data object StreamTest : Route
    data object Diagnostics : Route
    data object KidsHome : Route
    data class KidsSeries(val key: String) : Route
    data class Collection(val id: Int) : Route
    data class Genre(val tv: Boolean, val id: Int) : Route
    data class ProfileEdit(val id: String?) : Route
}

/** Everything the VOD player needs, including what to save for Continue Watching. */
data class PlayRequest(
    val progressKey: String,
    val kind: String,           // "movie" | "episode"
    val title: String,
    val subtitle: String,
    val image: String?,
    val sources: List<StreamSource>,
    val refKey: String,
    val season: Int = 0,
    val episode: Int = 0,
    val startMs: Long = 0,
)

class Navigator(initial: List<Route>) {
    private var nextId = 0
    val stack = mutableStateListOf<Pair<Int, Route>>().apply { initial.forEach { add(nextId++ to it) } }
    val top: Pair<Int, Route> get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun go(route: Route) { stack.add(nextId++ to route) }

    /** Replaces the current screen (e.g. Guide → Live so Back returns to Home). */
    fun replace(route: Route) {
        stack.removeAt(stack.lastIndex)
        stack.add(nextId++ to route)
    }

    fun home() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (stack.last().second != Route.Home) {
            stack.clear(); stack.add(nextId++ to Route.Home)
        }
    }

    /** Top-tab navigation: Home stays underneath so Back returns to it. */
    fun tab(route: Route) {
        stack.clear()
        stack.add(nextId++ to Route.Home)
        if (route != Route.Home) stack.add(nextId++ to route)
    }

    /** Opens the app for a profile: Home, plus Live TV on top if that's its start screen. */
    /** Bumped each time a profile is opened from the picker: shows the Halo start-up screen. */
    var profileEntries by mutableIntStateOf(0)
        private set

    fun enterProfile(profile: Profile) {
        SplashGate.requestedAt = System.currentTimeMillis()
        profileEntries++
        stack.clear()
        stack.addAll(startRoutes(profile).map { nextId++ to it })
    }

    /** Leaves a kids profile for the profile picker. */
    fun toProfiles() {
        stack.clear()
        stack.add(nextId++ to Route.Profiles)
    }

    /** Pops the top screen and returns its id so its saved state can be dropped. */
    fun back(): Int? {
        if (stack.size <= 1) return null
        return stack.removeAt(stack.lastIndex).first
    }
}

fun startRoutes(profile: Profile): List<Route> =
    if (profile.kids) listOf(Route.KidsHome)
    else if (profile.startScreen == Profile.START_LIVE) listOf(Route.Home, Route.Live(null, showList = false)) else listOf(Route.Home)

/** Where to go once providers exist: the profile picker, or straight in. */
fun entryRoutes(store: Store): List<Route> =
    // A kids profile stays in kids mode across restarts (leaving needs its PIN).
    if (store.active.value.kids) startRoutes(store.active.value)
    else if (store.needsPicker) listOf(Route.Profiles) else startRoutes(store.active.value)

@Composable
fun GlassTvApp() {
    val repo = GlassApp.repo
    val nav = remember {
        Navigator(if (repo.store.providers.value.isEmpty()) listOf(Route.Settings) else entryRoutes(repo.store))
    }
    val holder = rememberSaveableStateHolder()

    MaterialTheme(colorScheme = darkColorScheme(primary = G.Accent, background = G.Bg, surface = G.Bg)) { CalmScrolling {
        Box(Modifier.fillMaxSize().background(G.Bg)) {
            BackHandler(enabled = nav.canGoBack) {
                nav.back()?.let { holder.removeState(it) }
            }
            // On the first screen, Back once shows a hint; twice within 2.5s leaves the app.
            val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
            var exitArmedAt by remember { mutableLongStateOf(0L) }
            BackHandler(enabled = !nav.canGoBack) {
                val t = System.currentTimeMillis()
                if (t - exitArmedAt < 2_500) activity?.finish()
                else { exitArmedAt = t; GlassApp.playback.notify("Press Back again to exit") }
            }
            val (id, route) = nav.top
            key(id) {
                holder.SaveableStateProvider(id) {
                    androidx.compose.runtime.SideEffect { com.bscott.glasstv.data.Smoothness.screen = route::class.simpleName ?: "?" }
                    when (route) {
                        Route.Home -> HomeScreen(nav)
                        is Route.Live -> LiveScreen(nav, route)
                        Route.Guide -> GuideScreen(nav)
                        Route.Films -> FilmsScreen(nav)
                        is Route.Film -> FilmDetailScreen(nav, route.key)
                        Route.SeriesList -> SeriesListScreen(nav)
                        is Route.SeriesInfo -> SeriesDetailScreen(nav, route.key)
                        is Route.Play -> VodPlayerScreen(nav, route.req)
                        Route.Search -> SearchScreen(nav)
                        Route.Settings -> SettingsScreen(nav)
                        Route.Profiles -> ProfilesScreen(nav)
                        Route.Hidden -> HiddenScreen(nav)
                        Route.Languages -> LanguagesScreen(nav)
                        Route.StreamTest -> StreamTestScreen(nav)
                        Route.Diagnostics -> DiagnosticsScreen(nav)
                        Route.KidsHome -> KidsHomeScreen(nav)
                        is Route.KidsSeries -> KidsSeriesScreen(nav, route.key)
                        is Route.Collection -> CollectionScreen(nav, route.id)
                        is Route.Genre -> GenreScreen(nav, route.tv, route.id)
                        is Route.ProfileEdit -> ProfileEditScreen(nav, route.id)
                    }
                }
            }
            // Top-right, under the clock: clear of the Live TV list and tab bar.
            NoticeHost(Modifier.align(Alignment.TopEnd).padding(top = G.SafeV + 34.dp, end = G.SafeH).widthIn(max = 460.dp))
            // Programme reminders set in the Guide: a minute before it starts, offer to switch.
            var dueReminder by remember { mutableStateOf<com.bscott.glasstv.data.Store.Reminder?>(null) }
            LaunchedEffect(Unit) {
                if (com.bscott.glasstv.PreviewMode.enabled) return@LaunchedEffect
                val shown = HashSet<String>()
                while (true) {
                    val t = System.currentTimeMillis()
                    val store = GlassApp.repo.store
                    val list = store.reminders.value
                    list.filter { it.start + 15 * 60_000 < t }.forEach { store.removeReminder(it.id) }
                    if (dueReminder == null) {
                        list.firstOrNull { it.start - 60_000 <= t && t < it.start + 10 * 60_000 && it.id !in shown }?.let {
                            shown.add(it.id); dueReminder = it
                        }
                    }
                    kotlinx.coroutines.delay(15_000)
                }
            }
            dueReminder?.let { r ->
                ReminderDialog(
                    r,
                    onWatch = { GlassApp.repo.store.removeReminder(r.id); dueReminder = null; nav.go(Route.Live(r.channelKey, showList = false)) },
                    onDismiss = { GlassApp.repo.store.removeReminder(r.id); dueReminder = null },
                )
            }
            // A crash or freeze from last time: shown once so it can be reported.
            var lastProblem by remember { mutableStateOf(if (com.bscott.glasstv.PreviewMode.enabled) null else com.bscott.glasstv.data.Diag.takeLastProblem()) }
            lastProblem?.let { text -> ProblemDialog(text) { lastProblem = null } }
            // After an update: what changed (from the release notes), once.
            var whatsNew by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                if (com.bscott.glasstv.PreviewMode.enabled) return@LaunchedEffect
                val store = GlassApp.repo.store
                val before = store.lastSeenBuild
                val now = com.bscott.glasstv.data.Updater.currentBuild
                if (before == now) {
                    // No update just installed: look for a newer build (at most twice a day) and
                    // mention it once per build, after start-up has settled.
                    val prefs = GlassApp.instance.getSharedPreferences("halo-cache", android.content.Context.MODE_PRIVATE)
                    if (System.currentTimeMillis() - prefs.getLong("updateCheckedAt", 0L) < 12 * 60 * 60 * 1000L) return@LaunchedEffect
                    kotlinx.coroutines.delay(20_000)
                    val r = runCatching { com.bscott.glasstv.data.Updater.latest() }.getOrNull() ?: return@LaunchedEffect
                    prefs.edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply()
                    if (r.build > now && prefs.getInt("updateNotified", 0) != r.build) {
                        prefs.edit().putInt("updateNotified", r.build).apply()
                        GlassApp.playback.notify("Halo update available · Settings → Update to install")
                    }
                    return@LaunchedEffect
                }
                store.lastSeenBuild = now
                com.bscott.glasstv.data.Updater.cleanUp(GlassApp.instance)
                // 0 = first run of a build with this feature: an update if the app was installed earlier.
                val updatedOver = runCatching {
                    val pi = GlassApp.instance.packageManager.getPackageInfo(GlassApp.instance.packageName, 0)
                    pi.lastUpdateTime > pi.firstInstallTime + 60_000
                }.getOrDefault(false)
                if ((before == 0 && !updatedOver) || before > now) return@LaunchedEffect
                val r = runCatching { com.bscott.glasstv.data.Updater.latest() }.getOrNull() ?: return@LaunchedEffect
                if (r.build == now && r.notes.isNotBlank()) whatsNew = r.notes
            }
            if (lastProblem == null) whatsNew?.let { notes -> WhatsNewDialog(notes) { whatsNew = null } }
            // Start-up screen only when a profile is opened from the picker: it stays while the
            // library loads behind it (at least long enough for the ring, at most 8s).
            var splash by remember { mutableStateOf(false) }
            LaunchedEffect(nav.profileEntries) {
                if (nav.profileEntries == 0 || com.bscott.glasstv.PreviewMode.enabled) return@LaunchedEffect
                // Exactly once per profile choice, and only straight after it: never when moving
                // between screens, whatever recomposes.
                val req = SplashGate.requestedAt
                if (req == 0L || req == SplashGate.shownFor || System.currentTimeMillis() - req > 3_000) { splash = false; return@LaunchedEffect }
                SplashGate.shownFor = req
                try {
                    splash = true
                    delay(1_100)
                    var waited = 0
                    // Until the library is in (at most ~4s more), or straight away if a button is pressed.
                    while (waited < 4_000 && com.bscott.glasstv.data.Background.lastInputAt < req + 1_100 &&
                        repo.catalogue.value.let { it.channels.isEmpty() && it.movies.isEmpty() && it.series.isEmpty() && it.errors.isEmpty() }
                    ) {
                        delay(100); waited += 100
                    }
                } finally {
                    splash = false // always cleared, even if interrupted
                }
            }
            LaunchedEffect(splash) { if (splash) { delay(6_000); splash = false } }
            AnimatedVisibility(visible = splash, enter = fadeIn(initialAlpha = 1f), exit = fadeOut(androidx.compose.animation.core.tween(450))) { HaloSplash() }
        }
    }
}}

/** Shows failover notices ("Provider A failed – switched to Provider B") for a few seconds. */
@Composable
private fun NoticeHost(modifier: Modifier) {
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        GlassApp.playback.notices.collectLatest { msg ->
            text = msg
            delay(4_500)
            if (text == msg) text = null
        }
    }
    AnimatedVisibility(visible = text != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Box(Modifier.glass(corner = 20.dp, tint = G.GlassStrong).padding(horizontal = 18.dp, vertical = 9.dp)) {
            T(text.orEmpty(), size = 13.sp, maxLines = 2)
        }
    }
}

/** "Halo had a problem last time" with the details, until OK. */
@Composable
private fun ProblemDialog(text: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; requestFocusSafely(fr) }
        androidx.compose.foundation.layout.Column(
            Modifier.widthIn(max = 640.dp).glass(corner = 22.dp).padding(28.dp),
        ) {
            T("Halo had a problem last time", size = 20.sp, weight = androidx.compose.ui.text.font.FontWeight.Bold)
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            T(text, size = 13.sp, color = G.TextDim, maxLines = 10)
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            T("Take a photo of this and send it over – it says exactly where it went wrong.", size = 12.sp, color = G.TextFaint, maxLines = 2)
            androidx.compose.foundation.layout.Spacer(Modifier.height(18.dp))
            PillButton("OK", null, onDismiss, focusRequester = fr)
        }
    }
}

@Composable
private fun ReminderDialog(r: com.bscott.glasstv.data.Store.Reminder, onWatch: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; requestFocusSafely(fr) }
        androidx.compose.foundation.layout.Column(Modifier.widthIn(max = 640.dp).glass(corner = 22.dp).padding(28.dp)) {
            val mins = ((r.start - System.currentTimeMillis()) / 60_000).toInt()
            T(if (mins >= 1) "Starting in $mins min" else "Starting now", size = 13.sp, color = G.TextDim)
            androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
            T(r.title, size = 22.sp, weight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 2)
            T(r.channelName, size = 14.sp, color = G.TextDim)
            androidx.compose.foundation.layout.Spacer(Modifier.height(18.dp))
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                PillButton("Watch", null, onWatch, focusRequester = fr)
                PillButton("Dismiss", null, onDismiss)
            }
        }
    }
}

@Composable
private fun WhatsNewDialog(notes: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; requestFocusSafely(fr) }
        androidx.compose.foundation.layout.Column(
            Modifier.widthIn(max = 720.dp).glass(corner = 22.dp).padding(28.dp),
        ) {
            T("Halo ${com.bscott.glasstv.data.Updater.currentVersion} · what's new", size = 20.sp, weight = androidx.compose.ui.text.font.FontWeight.Bold)
            androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            T(whatsNewText(notes), size = 14.sp, color = G.TextDim, maxLines = 18)
            androidx.compose.foundation.layout.Spacer(Modifier.height(18.dp))
            PillButton("OK", null, onDismiss, focusRequester = fr)
        }
    }
}

/** Release notes as the TV shows them: commit-style bullets tidied, internal trailers dropped. */
internal fun whatsNewText(notes: String): String = notes.lines()
    .map { it.trimEnd() }
    .filterNot { it.startsWith("Co-Authored-By", ignoreCase = true) || it.startsWith("Signed-off-by", ignoreCase = true) }
    .joinToString("\n") { line -> if (line.trimStart().startsWith("- ")) "• " + line.trimStart().removePrefix("- ") else line }
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()
    .take(1_500)

/** Remembers which profile choice the start-up screen was last shown for (survives recomposition). */
private object SplashGate {
    @Volatile var requestedAt = 0L
    @Volatile var shownFor = 0L
}
