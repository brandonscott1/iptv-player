package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.BuildConfig
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Diag
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings → Diagnostics: device, library and provider state, and recent problems. */
@Composable
fun DiagnosticsScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val cat by repo.catalogue.collectAsState()
    val providers by repo.store.providers.collectAsState()
    val logVersion by Diag.version.collectAsState()
    val log = remember(logVersion) { Diag.all() }
    val kidsCheck by repo.kidsCheck.collectAsState()
    val tmdb by produceState("Checking…") { value = repo.verifyTmdb()?.let { "Not working – $it" } ?: "Working" }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(fr) }
    val time = remember { SimpleDateFormat("EEE d MMM HH:mm:ss", Locale.UK) }
    val date = remember { SimpleDateFormat("d MMM yyyy", Locale.UK) }
    val rt = Runtime.getRuntime()

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        Row {
            T("Diagnostics", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            PillButton("Clear log", Icons.Filled.Delete, { Diag.clear() }, focusRequester = fr)
        }
        T("What the app knows about itself, and recent problems. Logins are never shown.", size = 13.sp, color = G.TextDim)
        Spacer(Modifier.height(14.dp))

        Section("App and device") {
            Line("Halo", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
            Line("Device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            Line("Memory", "${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} MB used of ${rt.maxMemory() / 1_048_576} MB")
            val smooth = produceState<Int?>(null) { while (true) { value = com.bscott.glasstv.data.Smoothness.slowPercent(); kotlinx.coroutines.delay(2_000) } }.value
            Line("Smoothness", smooth?.let { "$it% slow frames in the last minute" + if (it <= 5) " · good" else if (it <= 15) " · a bit choppy" else " · laggy" } ?: "Move around the app to measure")
            Line("Background work", if (com.bscott.glasstv.data.Background.paused) "Paused (remote in use, playing, or memory tight)" else "Running (low priority)")
            val ps = com.bscott.glasstv.player.PlaybackStats
            ps.summary()?.let { Line("Playback", it) }
            if (ps.video.isNotEmpty()) Line("Video", ps.video + if (ps.videoDecoder.isNotEmpty()) " · " + ps.videoDecoder else "")
            if (ps.audio.isNotEmpty()) Line("Sound", ps.audio + if (ps.audioDecoder.isNotEmpty()) " · " + ps.audioDecoder else "")
            val mode = (androidx.compose.ui.platform.LocalContext.current as? android.app.Activity)?.window?.decorView?.display?.mode
            mode?.let { Line("TV mode", "%d×%d @ %.3f Hz".format(it.physicalWidth, it.physicalHeight, it.refreshRate)) }
            Line("TMDB", tmdb)
        }
        Section("Library") {
            Line("Channels", "${cat.channels.size} · guide for ${cat.epg.size}${if (cat.epgLoading) " (loading)" else ""}")
            Line("Films", "${cat.movies.size}")
            Line("Series", "${cat.series.size}")
            kidsCheck?.let { (done, total, safe) ->
                Line(
                    "Library check",
                    if (done >= total) "Done · $total titles checked (genres, ratings, collections) · $safe kid-safe"
                    else "Checking on TMDB… $done of $total titles · $safe kid-safe so far",
                )
            }
            if (cat.status.isNotBlank()) Line("Status", cat.status)
        }
        Section("Providers") {
            if (providers.isEmpty()) Line("None", "Add one in Settings")
            providers.forEach { p ->
                val a = cat.accounts[p.id]
                val detail = if (a == null) p.type.name.lowercase().replaceFirstChar { it.uppercase() }
                else listOfNotNull(
                    a.status,
                    if (a.activeConnections != null || a.maxConnections != null) "connections ${a.activeConnections ?: "?"}/${a.maxConnections ?: "?"}" else null,
                    a.expires?.let { "expires ${date.format(Date(it))}" },
                ).joinToString(" · ")
                Line(p.name, detail)
            }
        }
        if (cat.errors.isNotEmpty()) Section("Last load") { cat.errors.forEach { Line("Problem", it) } }
        Section("Recent events") {
            if (log.isEmpty()) T("Nothing has gone wrong recently.", size = 12.sp, color = G.TextDim)
            log.take(80).forEach { e -> Line("${time.format(Date(e.time))}  ${e.tag}", e.message) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    T(title, size = 17.sp, weight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Column(Modifier.fillMaxWidth().glass(corner = 14.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun Line(label: String, value: String) {
    Row {
        T(label, size = 12.sp, weight = FontWeight.SemiBold, modifier = Modifier.width(250.dp))
        T(value, size = 12.sp, color = G.TextDim, maxLines = 3, modifier = Modifier.weight(1f))
    }
}
