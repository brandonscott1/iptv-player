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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.StreamTest

/** Settings → Stream test: what the provider actually answers for a channel and a film. */
@Composable
fun StreamTestScreen(nav: Navigator) {
    var run by remember { mutableIntStateOf(0) }
    var reports by remember { mutableStateOf<List<StreamTest.Report>?>(null) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(run) {
        reports = null
        GlassApp.playback.stop() // the test needs the account's connection free
        reports = StreamTest.run(GlassApp.repo)
    }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(fr) }

    Column(Modifier.fillMaxSize().background(G.BgBrush).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Stream test", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            PillButton("Run again", Icons.Filled.Refresh, { run++ }, focusRequester = fr)
        }
        T("Tries one channel and one film every likely way and shows what the server answered. Logins are hidden.", size = 13.sp, color = G.TextDim)
        Spacer(Modifier.height(14.dp))
        val list = reports
        if (list == null) {
            T("Testing… (about 20 seconds)", size = 15.sp, color = G.TextDim)
        } else list.forEach { r ->
            if (r.provider.isNotBlank()) T(r.provider, size = 17.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().glass(corner = 14.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                r.lines.forEach { l ->
                    Row {
                        T(if (l.ok) "●" else "●", size = 12.sp, color = if (l.ok) Color(0xFF39C07A) else G.Live, modifier = Modifier.width(18.dp))
                        T(l.label, size = 12.sp, weight = FontWeight.SemiBold, modifier = Modifier.width(250.dp))
                        T(l.result, size = 12.sp, color = G.TextDim, maxLines = 3, modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            T(r.summary, size = 14.sp, weight = FontWeight.Medium, maxLines = 4)
            Spacer(Modifier.height(18.dp))
        }
    }
}
