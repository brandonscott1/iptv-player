package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.Languages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class LangStat(val code: String, val channels: Int, val films: Int, val series: Int) {
    val total get() = channels + films + series
}

/** Counts what each language contributes, across Live TV, Films and Series. */
private fun languageStats(c: Catalogue): List<LangStat> {
    val memo = HashMap<String?, String>()
    fun lang(cat: String?) = memo.getOrPut(cat) { Languages.detect(cat) }
    val ch = HashMap<String, Int>(); val fi = HashMap<String, Int>(); val se = HashMap<String, Int>()
    c.channels.forEach { val l = lang(it.group); ch[l] = (ch[l] ?: 0) + 1 }
    c.movies.forEach { val l = lang(it.category); fi[l] = (fi[l] ?: 0) + 1 }
    c.series.forEach { val l = lang(it.category); se[l] = (se[l] ?: 0) + 1 }
    return (ch.keys + fi.keys + se.keys).distinct()
        .map { LangStat(it, ch[it] ?: 0, fi[it] ?: 0, se[it] ?: 0) }
        .sortedWith(compareBy<LangStat>({ it.code == Languages.NONE }, { -it.total }))
}

private fun fmt(n: Int) = "%,d".format(n)

/** Settings → Languages: show or hide whole languages for this profile. */
@Composable
fun LanguagesScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val store = repo.store
    val cat by repo.catalogue.collectAsState()
    val hidden by store.hidden.collectAsState()
    val active by store.active.collectAsState()
    val stats by produceState<List<LangStat>?>(null, cat.channels, cat.movies, cat.series) {
        value = withContext(Dispatchers.Default) { languageStats(cat) }
    }
    val firstFr = remember { FocusRequester() }
    LaunchedEffect(stats != null) { withFrameNanos { }; requestFocusSafely(firstFr) }

    Column(Modifier.fillMaxSize().background(G.BgBrush).padding(horizontal = G.SafeH).padding(top = G.SafeV, bottom = G.SafeV - 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Languages", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Clock()
        }
        T(
            "For ${active.name} only. Hidden languages disappear from Live TV, Films, Series, Search and the Guide – including categories your provider adds later.",
            size = 13.sp, color = G.TextDim, maxLines = 2,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(
                "English only", Icons.Outlined.Language,
                onClick = {
                    val all = stats.orEmpty().map { it.code }.toSet()
                    store.setHiddenLanguages(all - Languages.ENGLISH - Languages.NONE)
                },
                focusRequester = firstFr,
            )
            PillButton("Show all languages", Icons.Outlined.Visibility, { store.setHiddenLanguages(emptySet()) })
        }
        Spacer(Modifier.height(12.dp))
        val list = stats
        if (list == null) {
            T("Looking through ${fmt(cat.channels.size + cat.movies.size + cat.series.size)} items…", size = 14.sp, color = G.TextDim)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(list, key = { it.code }) { st ->
                    val isHidden = st.code in hidden.langs
                    FocusCard(
                        onClick = { store.setHiddenLanguages(if (isHidden) hidden.langs - st.code else hidden.langs + st.code) },
                        focusedScale = 1.02f, corner = 12.dp,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                T(Languages.label(st.code), size = 14.sp, weight = FontWeight.SemiBold, color = if (isHidden) G.TextFaint else G.Text)
                                T(
                                    listOfNotNull(
                                        st.channels.takeIf { it > 0 }?.let { "${fmt(it)} channels" },
                                        st.films.takeIf { it > 0 }?.let { "${fmt(it)} films" },
                                        st.series.takeIf { it > 0 }?.let { "${fmt(it)} series" },
                                    ).joinToString("  ·  "),
                                    size = 11.sp, color = G.TextFaint,
                                )
                            }
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (isHidden) G.Live else Color(0xFF39C07A)))
                            Spacer(Modifier.width(8.dp))
                            T(if (isHidden) "Hidden" else "Shown", size = 12.sp, weight = FontWeight.SemiBold, color = G.TextDim, modifier = Modifier.width(54.dp))
                            Icon(if (isHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null, tint = tvTint(), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
