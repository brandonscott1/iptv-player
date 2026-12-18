package com.bscott.glasstv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Tab(val label: String, val route: Route) {
    Home("Home", Route.Home),
    Live("Live TV", Route.Live(null, showList = true)),
    Guide("Guide", Route.Guide),
    Films("Films", Route.Films),
    Series("Series", Route.SeriesList),
    Search("Search", Route.Search),
}

/**
 * tvOS-style top navigation: a frosted pill of tabs centred at the top,
 * profile and settings on the right. Focused tab = white pill, current tab = soft pill.
 */
@Composable
fun TabBar(current: Tab?, nav: Navigator, modifier: Modifier = Modifier, focusRequester: FocusRequester? = null) {
    // Kids profiles never see the grown-up navigation (Settings, Search, the full library).
    if (com.bscott.glasstv.GlassApp.repo.store.active.collectAsState().value.kids) return
    Box(modifier.fillMaxWidth().height(40.dp)) {
        HaloWordmark(height = 18.dp, modifier = Modifier.align(Alignment.CenterStart), color = Color(0xF2FFFFFF))
        Row(
            Modifier.align(Alignment.Center).glass(corner = 20.dp, tint = Color(0x40121826)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Tab.entries.forEach { t ->
                FocusCard(
                    onClick = { if (t != current) nav.tab(t.route) },
                    focusRequester = if (t == current) focusRequester else null,
                    corner = 17.dp,
                    focusedScale = 1.04f,
                    tint = if (t == current) Color(0x33FFFFFF) else Color.Transparent,
                    modifier = Modifier.height(34.dp),
                ) {
                    Box(Modifier.fillMaxHeight().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        T(t.label, size = 13.sp, weight = if (t == current) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            ProfileSwitcher { nav.go(Route.Profiles) }
            Spacer(Modifier.width(8.dp))
            FocusCard(onClick = { nav.go(Route.Settings) }, corner = 16.dp, tint = Color(0x26FFFFFF), modifier = Modifier.size(32.dp)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = tvTint(), modifier = Modifier.size(17.dp))
                }
            }
            Clock(Modifier.padding(start = 14.dp))
        }
    }
}
