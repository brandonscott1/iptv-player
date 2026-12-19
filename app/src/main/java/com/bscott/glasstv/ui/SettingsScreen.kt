package com.bscott.glasstv.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.bscott.glasstv.data.Updater
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bscott.glasstv.BuildConfig
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.DiskCache
import com.bscott.glasstv.data.ProviderConfig
import com.bscott.glasstv.data.ProviderType
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- text entry

/** Remote-friendly text entry: a dialog with the system keyboard and Save / Cancel. */
@Composable
fun TextInputDialog(
    label: String,
    initial: String,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Uri,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val fr = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        requestFocusSafely(fr)
        keyboard?.show()
    }
    Dialog(onDismissRequest = onCancel) {
        CompositionLocalProvider(LocalFrost provides null) {
        Column(
            Modifier.width(560.dp).glass(corner = 18.dp, tint = Color(0xFF121722)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            T(label, size = 16.sp, weight = FontWeight.SemiBold)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = TextStyle(color = G.Text, fontSize = 16.sp, fontFamily = Inter),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboardType, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                // Fire TV keyboards send Next / Go / Search instead of Done: accept them all.
                keyboardActions = KeyboardActions(
                    onDone = { onDone(text.trim()) },
                    onNext = { onDone(text.trim()) },
                    onGo = { onDone(text.trim()) },
                    onSearch = { onDone(text.trim()) },
                    onSend = { onDone(text.trim()) },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = G.Accent, unfocusedBorderColor = G.Edge,
                    focusedTextColor = G.Text, unfocusedTextColor = G.Text, cursorColor = G.Accent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Save", null, { onDone(text.trim()) })
                ActionButton("Cancel", null, onCancel)
            }
        }
        }
    }
}

// ---------------------------------------------------------------- settings

@Composable
fun SettingsScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val providers by repo.store.providers.collectAsState()
    val cat by repo.catalogue.collectAsState()
    val ctx = LocalContext.current
    val updateScope = rememberCoroutineScope()
    var release by remember { mutableStateOf<Updater.Release?>(null) }
    var updateText by remember { mutableStateOf("Checking for updates…") }
    var updateBusy by remember { mutableStateOf(false) }
    var updateCheck by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(updateCheck) {
        if (updateCheck > 0) updateText = "Checking for updates…"
        updateText = try {
            val r = Updater.latest()
            release = r
            if (r.build > Updater.currentBuild) "Build ${r.build} is available – select to install"
            else "Up to date · Halo ${Updater.currentVersion}"
        } catch (e: Exception) {
            "Couldn't check: ${e.message ?: "no connection"}"
        }
    }
    fun runUpdate() {
        if (updateBusy) return
        val r = release
        // Nothing newer (or the check failed): check again.
        if (r == null || r.build <= Updater.currentBuild) { updateCheck++; return }
        if (!Updater.canInstall(ctx)) {
            updateText = "Allow Halo to install apps on the next screen, then select this again"
            Updater.openInstallPermission(ctx)
            return
        }
        updateBusy = true
        updateScope.launch {
            try {
                var last = -1
                val apk = Updater.download(ctx, r) { p ->
                    val pct = (p * 100).toInt()
                    if (pct != last) { last = pct; updateText = "Downloading build ${r.build}… $pct%" }
                }
                updateText = "Installing… choose Update on the next screen"
                Updater.install(ctx, apk)
            } catch (e: Exception) {
                updateText = "Update failed: ${e.message}"
            } finally {
                updateBusy = false
            }
        }
    }
    var tmdbEditing by remember { mutableStateOf(false) }
    var wyzieEditing by remember { mutableStateOf(false) }
    var tmdbStatus by remember { mutableStateOf("Checking…") }
    var tmdbCheck by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(tmdbCheck) {
        tmdbStatus = when {
            repo.tmdbKey().isBlank() -> "Not set up"
            else -> repo.verifyTmdb()?.let { "Problem: $it" }
                ?: if (repo.store.tmdbKey.isNotBlank()) "Connected (key entered on this TV)" else "Connected (key built into the app)"
        }
    }
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var isNew by remember { mutableStateOf(false) }

    val draft = editing
    if (draft != null) {
        ProviderEditor(
            initial = draft,
            isNew = isNew,
            index = providers.indexOfFirst { it.id == draft.id },
            count = providers.size,
            onClose = { editing = null },
            onSaved = { saved ->
                val list = providers.toMutableList()
                val i = list.indexOfFirst { it.id == saved.id }
                if (i >= 0) list[i] = saved else list.add(saved)
                repo.store.saveProviders(list)
                repo.refresh(force = true)
                editing = null
                if (!nav.canGoBack) {
                    nav.stack.clear()
                    entryRoutes(repo.store).forEach { nav.go(it) }
                }
            },
            onDelete = {
                repo.store.saveProviders(providers.filterNot { it.id == draft.id })
                repo.refresh(force = true)
                editing = null
            },
            onMove = { delta ->
                val list = providers.toMutableList()
                val i = list.indexOfFirst { it.id == draft.id }
                val j = i + delta
                if (i >= 0 && j in list.indices) {
                    val tmp = list[i]; list[i] = list[j]; list[j] = tmp
                    repo.store.saveProviders(list)
                    repo.refresh()
                }
            },
        )
        return
    }

    val firstFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(firstFr) }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Settings", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Clock()
        }
        Spacer(Modifier.height(6.dp))
        T(
            if (providers.isEmpty()) "Add your IPTV provider to get started. Add a second one and channels found on both will fail over automatically."
            else "Providers are tried in this order. If a channel fails on one, the same channel plays from the next.",
            size = 13.sp, color = G.TextDim, maxLines = 2,
        )
        Spacer(Modifier.height(16.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            providers.forEachIndexed { i, p ->
                FocusCard(
                    onClick = { isNew = false; editing = p },
                    focusRequester = if (i == 0) firstFr else null,
                    focusedScale = 1.03f,
                    modifier = Modifier.fillMaxWidth().height(if (cat.accounts[p.id] != null) 66.dp else 54.dp),
                ) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(G.Chip), contentAlignment = Alignment.Center) {
                            CompositionLocalProvider(LocalOnLight provides false) {
                                T("${i + 1}", size = 12.sp, weight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            T(p.name, size = 14.sp, weight = FontWeight.SemiBold)
                            T(
                                (if (p.type == ProviderType.XTREAM) "Xtream Codes · " else "M3U playlist · ") + DiskCache.redact(p.url),
                                size = 11.sp, color = G.TextDim,
                            )
                            cat.accounts[p.id]?.let { a ->
                                val parts = listOfNotNull(
                                    a.status,
                                    if (a.activeConnections != null && a.maxConnections != null) "${a.activeConnections}/${a.maxConnections} connections in use" else null,
                                    a.expires?.let { "expires " + java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.UK).format(java.util.Date(it)) },
                                    a.formats.takeIf { it.isNotEmpty() }?.let { "formats: " + it.joinToString(", ") },
                                )
                                T(parts.joinToString("  ·  "), size = 11.sp, color = if (!a.active || a.full) Color(0xFFFFB4A8) else G.TextDim)
                            }
                        }
                        T(if (i == 0) "Primary" else "Backup ${i}", size = 11.sp, color = G.TextFaint)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ActionButton(
                "Add provider", Icons.Filled.Add,
                {
                    isNew = true
                    editing = ProviderConfig(id = repo.newProviderId(), name = "Provider ${providers.size + 1}", type = ProviderType.XTREAM, url = "")
                },
                if (providers.isEmpty()) firstFr else null,
            )
            if (providers.isNotEmpty()) ActionButton("Reload", Icons.Filled.Refresh, { repo.refresh(force = true) })
            ActionButton("Profiles", null, { nav.go(Route.Profiles) })
            if (providers.isNotEmpty()) ActionButton("Languages", null, { nav.go(Route.Languages) })
            if (providers.isNotEmpty()) ActionButton("Hidden items", null, { nav.go(Route.Hidden) })
        }

        Spacer(Modifier.height(16.dp))
        FieldRow("TMDB artwork", tmdbStatus) { tmdbEditing = true }
        Spacer(Modifier.height(8.dp))
        FieldRow("Online subtitles", when {
            repo.store.wyzieKey.isNotBlank() -> "Wyzie Subs key entered on this TV"
            com.bscott.glasstv.BuildConfig.WYZIE_KEY.isNotBlank() -> "Wyzie Subs key built into the app"
            else -> "Not set up · add a Wyzie Subs key"
        }) { wyzieEditing = true }
        Spacer(Modifier.height(8.dp))
        val tmdbRows by repo.tmdbRows.collectAsState()
        val rowsBusy by repo.tmdbRowsBusy.collectAsState()
        FieldRow(
            "TMDB rows",
            when {
                rowsBusy -> "Updating…"
                tmdbRows.updatedAt == 0L -> if (repo.tmdbKey().isBlank()) "Needs the TMDB key" else "Not loaded yet · select to refresh"
                else -> "${tmdbRows.films.size} film rows · ${tmdbRows.series.size} series rows · updated ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(tmdbRows.updatedAt))} · select to refresh"
            },
            "Refresh",
        ) { repo.refreshTmdbRows(force = true) }
        Spacer(Modifier.height(8.dp))
        FieldRow("App update", updateText, if ((release?.build ?: 0) > Updater.currentBuild) "Install" else "Check") { runUpdate() }
        if (providers.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FieldRow("Stream test", "Check why channels or films won't play", "Open") { nav.go(Route.StreamTest) }
            FieldRow("Diagnostics", "Device, providers and recent problems", "Open") { nav.go(Route.Diagnostics) }
            var bg by remember { mutableStateOf(repo.store.backgroundChecks) }
            FieldRow(
                "Background TMDB checks",
                if (bg) "On · looks up every title on TMDB for genres, collections and the kids profile (restart Halo to apply)"
                else "Off · kids profile uses children's categories; collections as last saved",
                "Switch",
            ) { bg = !bg; repo.store.backgroundChecks = bg }
        }

        // Playback (this profile): autoplay and the remembered languages.
        Spacer(Modifier.height(8.dp))
        var autoplay by remember { mutableStateOf(repo.store.autoplayNext) }
        FieldRow("Autoplay next episode", if (autoplay) "On · counts down at the credits" else "Off", "Switch") {
            autoplay = !autoplay; repo.store.autoplayNext = autoplay
        }
        Spacer(Modifier.height(8.dp))
        var fpsMatch by remember { mutableStateOf(repo.store.matchFrameRate) }
        FieldRow(
            "Match frame rate",
            if (fpsMatch) "On · the TV switches to each film's frame rate for smoother motion (blanks for a moment at the start)"
            else "Off · the TV stays at its usual refresh rate",
            "Switch",
        ) { fpsMatch = !fpsMatch; repo.store.matchFrameRate = fpsMatch }
        Spacer(Modifier.height(8.dp))
        var langsTick by remember { mutableIntStateOf(0) }
        val audio = remember(langsTick) { java.util.Locale(repo.store.preferredAudio).displayLanguage.ifBlank { repo.store.preferredAudio } }
        val subs = remember(langsTick) { repo.store.preferredSubtitles?.let { java.util.Locale(it).displayLanguage } ?: "Off" }
        FieldRow("Audio & subtitles", "$audio audio · subtitles $subs · select to reset", "Reset") {
            repo.store.preferredAudio = "en"; repo.store.preferredSubtitles = null; langsTick++
        }

        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().glass(corner = 14.dp).padding(14.dp)) {
            T("Status", size = 13.sp, weight = FontWeight.SemiBold)
            T(
                when {
                    cat.loading || cat.epgLoading -> cat.status
                    providers.isEmpty() -> "No providers yet"
                    else -> "${cat.channels.size} channels · ${cat.movies.size} films · ${cat.series.size} series · guide for ${cat.epg.size} channels"
                },
                size = 12.sp, color = G.TextDim,
            )
            val failover = cat.channels.count { it.sources.size > 1 }
            if (providers.size > 1) T("$failover channels have a backup source", size = 12.sp, color = G.TextDim)
            cat.errors.forEach { T(it, size = 11.sp, color = Color(0xFFFFB4A8), maxLines = 2) }
            Spacer(Modifier.height(6.dp))
            T("Halo ${BuildConfig.VERSION_NAME}", size = 11.sp, color = G.TextFaint)
            T("Film and series artwork and details from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB. Channel logos: the tv-logos project (github.com/tv-logo/tv-logos); logos are their owners' trademarks.", size = 10.sp, color = G.TextFaint, maxLines = 2)
        }
    }

    if (wyzieEditing) {
        TextInputDialog(
            label = "Wyzie Subs API key (leave empty to use the built-in one)",
            initial = repo.store.wyzieKey,
            keyboardType = KeyboardType.Text,
            onDone = { repo.store.wyzieKey = it; wyzieEditing = false },
            onCancel = { wyzieEditing = false },
        )
    }

    if (tmdbEditing) {
        TextInputDialog(
            label = "TMDB key or read access token (leave empty to use the built-in key)",
            initial = repo.store.tmdbKey,
            keyboardType = KeyboardType.Text,
            onDone = {
                repo.store.tmdbKey = it
                tmdbEditing = false
                tmdbCheck++
                repo.resetTmdb()
            },
            onCancel = { tmdbEditing = false },
        )
    }
}

@Composable
private fun ProviderEditor(
    initial: ProviderConfig,
    isNew: Boolean,
    index: Int,
    count: Int,
    onClose: () -> Unit,
    onSaved: (ProviderConfig) -> Unit,
    onDelete: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val repo = GlassApp.repo
    val scope = rememberCoroutineScope()
    var p by remember { mutableStateOf(initial) }
    var field by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    BackHandler { onClose() }

    val firstFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(firstFr) }

    fun testAndSave() {
        val err = when {
            p.url.isBlank() -> if (p.type == ProviderType.XTREAM) "Enter the server URL" else "Enter the playlist URL"
            p.type == ProviderType.XTREAM && (p.username.isBlank() || p.password.isBlank()) -> "Enter the username and password"
            else -> null
        }
        if (err != null) { message = err; return }
        testing = true
        message = "Checking ${p.name}…"
        scope.launch {
            val result = repo.testProvider(p)
            testing = false
            if (result == null) onSaved(p) else message = "Couldn't connect: $result"
        }
    }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV).verticalScroll(rememberScrollState())) {
        T(if (isNew) "Add provider" else "Edit ${initial.name}", size = 26.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            T("Type", size = 13.sp, color = G.TextDim, modifier = Modifier.width(120.dp))
            ChoiceChip("Xtream Codes", p.type == ProviderType.XTREAM, firstFr) { p = p.copy(type = ProviderType.XTREAM) }
            ChoiceChip("M3U playlist", p.type == ProviderType.M3U) { p = p.copy(type = ProviderType.M3U) }
        }
        Spacer(Modifier.height(10.dp))

        val xtream = p.type == ProviderType.XTREAM
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldRow("Name", p.name) { field = "name" }
            FieldRow(if (xtream) "Server URL" else "Playlist URL", p.url.ifBlank { if (xtream) "http://host:port" else "http://…/playlist.m3u" }) { field = "url" }
            if (xtream) {
                FieldRow("Username", p.username) { field = "username" }
                FieldRow("Password", if (p.password.isEmpty()) "" else "•".repeat(p.password.length.coerceAtMost(12))) { field = "password" }
            }
            FieldRow("EPG URL (optional)", p.epgUrl.ifBlank { if (xtream) "Uses the provider's own guide" else "Uses url-tvg from the playlist" }) { field = "epg" }
            FieldRow("User-Agent (optional)", p.userAgent.ifBlank { "Default" }) { field = "ua" }
            if (xtream) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("Live format", size = 13.sp, color = G.TextDim, modifier = Modifier.width(120.dp))
                    ChoiceChip("MPEG-TS", p.liveFormat != "m3u8") { p = p.copy(liveFormat = "ts") }
                    ChoiceChip("HLS (m3u8)", p.liveFormat == "m3u8") { p = p.copy(liveFormat = "m3u8") }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        message?.let { T(it, size = 13.sp, color = if (it.startsWith("Couldn't") || it.startsWith("Enter")) Color(0xFFFFB4A8) else G.TextDim, maxLines = 2) }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(if (testing) "Checking…" else "Test & save", null, { if (!testing) testAndSave() })
            if (!isNew) ActionButton("Save without test", null, { onSaved(p) })
            if (!isNew && index > 0) ActionButton("Move up", null, { onMove(-1) })
            if (!isNew && index in 0 until count - 1) ActionButton("Move down", null, { onMove(+1) })
            if (!isNew) ActionButton(if (confirmDelete) "Press again to remove" else "Remove", null, {
                if (confirmDelete) onDelete() else confirmDelete = true
            })
            ActionButton("Cancel", null, onClose)
        }
    }

    when (field) {
        "name" -> TextInputDialog("Provider name", p.name, keyboardType = KeyboardType.Text, onDone = { p = p.copy(name = it.ifBlank { p.name }); field = null }, onCancel = { field = null })
        "url" -> TextInputDialog(if (xtreamOf(p)) "Server URL (e.g. http://line.example.com:8080)" else "Playlist URL", p.url, onDone = { p = p.copy(url = it); field = null }, onCancel = { field = null })
        "username" -> TextInputDialog("Username", p.username, keyboardType = KeyboardType.Text, onDone = { p = p.copy(username = it); field = null }, onCancel = { field = null })
        "password" -> TextInputDialog("Password", p.password, secret = true, onDone = { p = p.copy(password = it); field = null }, onCancel = { field = null })
        "epg" -> TextInputDialog("XMLTV guide URL", p.epgUrl, onDone = { p = p.copy(epgUrl = it); field = null }, onCancel = { field = null })
        "ua" -> TextInputDialog("User-Agent", p.userAgent, keyboardType = KeyboardType.Text, onDone = { p = p.copy(userAgent = it); field = null }, onCancel = { field = null })
    }
}

private fun xtreamOf(p: ProviderConfig) = p.type == ProviderType.XTREAM

@Composable
private fun FieldRow(label: String, value: String, action: String = "Edit", onClick: () -> Unit) {
    FocusCard(onClick = onClick, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().height(42.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            T(label, size = 13.sp, color = G.TextDim, modifier = Modifier.width(170.dp))
            T(value, size = 14.sp, modifier = Modifier.weight(1f))
            T(action, size = 11.sp, color = G.TextFaint)
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, focusRequester: FocusRequester? = null, onClick: () -> Unit) {
    FocusCard(onClick = onClick, focusRequester = focusRequester, corner = 16.dp, focusedScale = 1.06f, modifier = Modifier.height(32.dp)) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(G.Accent))
                Spacer(Modifier.width(7.dp))
            }
            T(label, size = 13.sp)
        }
    }
}
