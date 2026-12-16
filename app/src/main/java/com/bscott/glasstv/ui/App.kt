package com.bscott.glasstv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

class Navigator(initial: Route) {
    private var nextId = 0
    val stack = mutableStateListOf(nextId++ to initial)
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

    /** Pops the top screen and returns its id so its saved state can be dropped. */
    fun back(): Int? {
        if (stack.size <= 1) return null
        return stack.removeAt(stack.lastIndex).first
    }
}

@Composable
fun GlassTvApp() {
    val repo = GlassApp.repo
    val nav = remember {
        Navigator(if (repo.store.providers.value.isEmpty()) Route.Settings else Route.Home)
    }
    val holder = rememberSaveableStateHolder()

    MaterialTheme(colorScheme = darkColorScheme(primary = G.Accent, background = G.Bg, surface = G.Bg)) {
        Box(Modifier.fillMaxSize().background(G.Bg)) {
            BackHandler(enabled = nav.canGoBack) {
                nav.back()?.let { holder.removeState(it) }
            }
            val (id, route) = nav.top
            key(id) {
                holder.SaveableStateProvider(id) {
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
                    }
                }
            }
            NoticeHost(Modifier.align(Alignment.TopCenter).padding(top = G.SafeV))
        }
    }
}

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
            T(text.orEmpty(), size = 13.sp)
        }
    }
}
