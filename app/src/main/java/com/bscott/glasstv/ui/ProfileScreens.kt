package com.bscott.glasstv.ui

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.data.Profile

private val avatarColours = listOf(
    Color(0xFF4C8DFF) to Color(0xFF2A5BD7),
    Color(0xFFF5A524) to Color(0xFFD9771A),
    Color(0xFF2BB673) to Color(0xFF15895A),
    Color(0xFFFF6B6B) to Color(0xFFD9434B),
    Color(0xFF22B8CF) to Color(0xFF15869A),
    Color(0xFF8E7CFF) to Color(0xFF5F4BD8),
)

private const val MAX_PROFILES = 6

@Composable
fun Avatar(profile: Profile, size: Dp, modifier: Modifier = Modifier, round: Boolean = false, pastel: Boolean = false) {
    val (a0, b0) = avatarColours[profile.colour.mod(avatarColours.size)]
    if (pastel) {
        // Apple-style: soft pastel circle, initial in the profile colour.
        Box(
            modifier.size(size).clip(CircleShape).background(lerp(a0, Color.White, 0.62f)),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalOnLight provides false) {
                T(profile.name.trim().take(1).uppercase().ifEmpty { "?" }, size = (size.value * 0.44f).sp, weight = FontWeight.Bold, color = b0)
            }
        }
        return
    }
    val a = a0; val b = b0
    val shape = if (round) CircleShape else RoundedCornerShape(size * 0.24f)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(a, b)))
            .border(1.dp, Color(0x40FFFFFF), shape),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalOnLight provides false) {
            T(profile.name.trim().take(1).uppercase().ifEmpty { "?" }, size = (size.value * 0.42f).sp, weight = FontWeight.Bold)
        }
    }
}

/** Small focusable avatar used in the Home header to switch profile. */
@Composable
fun ProfileSwitcher(onClick: () -> Unit) {
    val active by GlassApp.repo.store.active.collectAsState()
    FocusCard(onClick = onClick, corner = 16.dp, focusedScale = 1.06f, modifier = Modifier.height(32.dp)) {
        Row(Modifier.fillMaxHeight().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(active, 24.dp, round = true)
            Spacer(Modifier.width(8.dp))
            T(active.name, size = 12.sp, weight = FontWeight.Medium)
        }
    }
}

// ---------------------------------------------------------------- Who's watching?

@Composable
fun ProfilesScreen(nav: Navigator) {
    val repo = GlassApp.repo
    val store = repo.store
    val profiles by store.profiles.collectAsState()
    val active by store.active.collectAsState()
    val cat by repo.catalogue.collectAsState()
    var manage by rememberSaveable { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<Profile?>(null) }
    var pinForEdit by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { GlassApp.playback.stop() }

    val activeFr = remember { FocusRequester() }
    LaunchedEffect(profiles.size) { withFrameNanos { }; requestFocusSafely(activeFr) }

    fun enter(p: Profile) {
        store.selectProfile(p.id)
        nav.enterProfile(store.active.value)
    }

    fun choose(p: Profile) {
        when {
            manage && p.locked -> { pinFor = p; pinForEdit = true; pinError = null }
            manage -> nav.go(Route.ProfileEdit(p.id))
            p.kids -> enter(p) // a kids profile's PIN is for leaving it, not entering
            p.locked -> { pinFor = p; pinForEdit = false; pinError = null }
            else -> enter(p)
        }
    }

    // Soft daylight gradient like tvOS's profile picker, instead of artwork.
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(
                listOf(Color(0xFFE9C9A6), Color(0xFF9DB7D8), Color(0xFF4F7FC0), Color(0xFF2D5FA8)),
                start = androidx.compose.ui.geometry.Offset(0f, 0f),
                end = androidx.compose.ui.geometry.Offset(1900f, 1100f),
            )
        )
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = G.SafeH, vertical = G.SafeV),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                HaloWordmark(height = 24.dp)
                Spacer(Modifier.weight(1f))
                Clock()
            }
            Spacer(Modifier.weight(1f))
            if (manage) { T("Manage profiles", size = 22.sp, weight = FontWeight.SemiBold, shadow = ArtShadow); Spacer(Modifier.height(24.dp)) }
            Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                profiles.forEach { p ->
                    ProfileTile(
                        title = p.name,
                        focusRequester = if (p.id == active.id) activeFr else null,
                        onClick = { choose(p) },
                        badge = when {
                            manage -> Icons.Filled.Edit
                            p.kids -> Icons.Filled.ChildCare
                            p.locked -> Icons.Filled.Lock
                            else -> null
                        },
                    ) { Avatar(p, 104.dp, pastel = true) }
                }
                if (profiles.size < MAX_PROFILES) {
                    ProfileTile(title = "Add profile", onClick = { nav.go(Route.ProfileEdit(null)) }) {
                        Box(
                            Modifier.size(104.dp).clip(CircleShape).background(Color(0x40FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Add, contentDescription = null, tint = Color(0xFF1E3E6E), modifier = Modifier.size(44.dp)) }
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
            PillButton(if (manage) "Done" else "Manage profiles", null, { manage = !manage }, height = 34.dp)
            Spacer(Modifier.weight(1f))
        }
    }

    pinFor?.let { p ->
        PinPad(
            title = "Enter PIN for ${p.name}",
            error = pinError,
            onPin = { pin ->
                val problem = store.tryPin(p, pin)
                if (problem == null) {
                    pinFor = null
                    if (pinForEdit) nav.go(Route.ProfileEdit(p.id)) else enter(p)
                } else pinError = problem
            },
            onCancel = { pinFor = null },
        )
    }
}

@Composable
private fun ProfileTile(
    title: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    badge: ImageVector? = null,
    art: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        var focused by remember { mutableStateOf(false) }
        // The whole tile (avatar + badge) grows on focus; the badge sits outside the avatar's
        // round clip so it overlaps the edge instead of being cut off.
        val scale by androidx.compose.animation.core.animateFloatAsState(
            if (focused) 1.14f else 1f,
            androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 520f), label = "tile",
        )
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
            FocusCard(onClick = onClick, focusRequester = focusRequester, corner = 60.dp, style = FocusStyle.Lift, tint = Color.Transparent, focusedScale = 1f, onFocusChange = { focused = it }) {
                Box {
                    art()
                    if (focused) Box(Modifier.matchParentSize().border(3.dp, G.ProfileRing, CircleShape))
                }
            }
            if (badge != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp).size(28.dp)
                        .clip(CircleShape).background(Color(0xFF1B2230)).border(2.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(badge, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp)) }
            }
        }
        Spacer(Modifier.height(12.dp))
        T(title, size = 14.sp, weight = FontWeight.SemiBold, shadow = ArtShadow)
    }
}

// ---------------------------------------------------------------- PIN pad

/** On-screen 4-digit PIN pad (the Fire TV remote has no number keys). Hardware digits also work. */
@Composable
fun PinPad(title: String, error: String?, subtitle: String? = null, onPin: (String) -> Unit, onCancel: () -> Unit) {
    var digits by remember { mutableStateOf("") }
    val firstFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(firstFr) }
    LaunchedEffect(error) { if (error != null) digits = "" }

    fun press(d: String) {
        if (digits.length >= 4) return
        digits += d
        if (digits.length == 4) {
            val pin = digits
            digits = ""
            onPin(pin)
        }
    }

    Dialog(onDismissRequest = onCancel) {
        CompositionLocalProvider(LocalFrost provides null) {
            Column(
                Modifier
                    .glass(corner = 22.dp, tint = Color(0xFF121722))
                    .padding(horizontal = 28.dp, vertical = 22.dp)
                    .onKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val d = digitFor(e.key)
                        when {
                            d != null -> { press(d); true }
                            e.key == Key.Backspace || e.key == Key.Delete -> { digits = digits.dropLast(1); true }
                            else -> false
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(title, size = 18.sp, weight = FontWeight.SemiBold)
                subtitle?.let { T(it, size = 12.sp, color = G.TextDim) }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(4) { i ->
                        Box(
                            Modifier.size(14.dp).clip(CircleShape)
                                .background(if (i < digits.length) Color.White else Color(0x33FFFFFF))
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                T(error ?: " ", size = 12.sp, color = Color(0xFFFFB4A8))
                Spacer(Modifier.height(8.dp))
                val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✕")
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    keys.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { k ->
                                FocusCard(
                                    onClick = {
                                        when (k) {
                                            "⌫" -> digits = digits.dropLast(1)
                                            "✕" -> onCancel()
                                            else -> press(k)
                                        }
                                    },
                                    focusRequester = if (k == "1") firstFr else null,
                                    corner = 14.dp,
                                    modifier = Modifier.size(width = 64.dp, height = 46.dp),
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        when (k) {
                                            "⌫" -> Icon(Icons.Filled.Backspace, contentDescription = "Delete", tint = tvTint(), modifier = Modifier.size(20.dp))
                                            "✕" -> Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = tvTint(), modifier = Modifier.size(20.dp))
                                            else -> T(k, size = 20.sp, weight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun digitFor(key: Key): String? = when (key) {
    Key.Zero, Key.NumPad0 -> "0"
    Key.One, Key.NumPad1 -> "1"
    Key.Two, Key.NumPad2 -> "2"
    Key.Three, Key.NumPad3 -> "3"
    Key.Four, Key.NumPad4 -> "4"
    Key.Five, Key.NumPad5 -> "5"
    Key.Six, Key.NumPad6 -> "6"
    Key.Seven, Key.NumPad7 -> "7"
    Key.Eight, Key.NumPad8 -> "8"
    Key.Nine, Key.NumPad9 -> "9"
    else -> null
}

// ---------------------------------------------------------------- edit / add profile

@Composable
fun ProfileEditScreen(nav: Navigator, id: String?) {
    val store = GlassApp.repo.store
    val profiles by store.profiles.collectAsState()
    val existing = profiles.firstOrNull { it.id == id }
    val isNew = existing == null
    var p by remember { mutableStateOf(existing ?: store.newProfile("Profile ${profiles.size + 1}")) }
    var editingName by remember { mutableStateOf(false) }
    var pinStep by remember { androidx.compose.runtime.mutableIntStateOf(0) }       // 0 = none, 1 = choose, 2 = confirm
    var firstPin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val nameFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; requestFocusSafely(nameFr) }

    Column(Modifier.fillMaxSize().background(G.Bg).padding(horizontal = G.SafeH, vertical = G.SafeV)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(p, 56.dp)
            Spacer(Modifier.width(16.dp))
            T(if (isNew) "Add profile" else "Edit profile", size = 26.sp, weight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Clock()
        }
        Spacer(Modifier.height(20.dp))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.width(620.dp)) {
            FocusCard(onClick = { editingName = true }, focusRequester = nameFr, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().height(44.dp)) {
                Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("Name", size = 13.sp, color = G.TextDim, modifier = Modifier.width(140.dp))
                    T(p.name, size = 15.sp, modifier = Modifier.weight(1f))
                    T("Edit", size = 11.sp, color = G.TextFaint)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Colour", size = 13.sp, color = G.TextDim, modifier = Modifier.width(154.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    avatarColours.forEachIndexed { i, (a, b) ->
                        FocusCard(onClick = { p = p.copy(colour = i) }, corner = 18.dp, style = FocusStyle.Lift, focusedScale = 1.18f, tint = Color.Transparent) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(Brush.linearGradient(listOf(a, b))),
                                contentAlignment = Alignment.Center,
                            ) { if (p.colour == i) Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White)) }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Open on", size = 13.sp, color = G.TextDim, modifier = Modifier.width(154.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SelectChip("Home", p.startScreen == Profile.START_HOME) { p = p.copy(startScreen = Profile.START_HOME) }
                    SelectChip("Live TV", p.startScreen == Profile.START_LIVE) { p = p.copy(startScreen = Profile.START_LIVE) }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Kids profile", size = 13.sp, color = G.TextDim, modifier = Modifier.width(154.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SelectChip("Off", !p.kids) { p = p.copy(kids = false) }
                    SelectChip("On", p.kids) { p = p.copy(kids = true) }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                T(if (p.kids) "Exit PIN" else "PIN lock", size = 13.sp, color = G.TextDim, modifier = Modifier.width(154.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (p.locked) {
                        T("On", size = 13.sp, modifier = Modifier.padding(end = 6.dp))
                        SelectChip("Change PIN", false) { pinStep = 1; pinError = null }
                        SelectChip("Remove PIN", false) { p = store.withPin(p, null) }
                    } else {
                        T("Off", size = 13.sp, color = G.TextDim, modifier = Modifier.padding(end = 6.dp))
                        SelectChip("Set a PIN", false) { pinStep = 1; pinError = null }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        T(
            if (p.kids) "Kids profiles only show children's films, shows and channels, in a bright, simple layout with no settings. Set an exit PIN so they can't switch to other profiles. Halo stays in the kids profile after a restart."
            else "Favourites, Continue Watching and the last channel are kept separately for each profile. Providers are shared.",
            size = 12.sp, color = if (p.kids && !p.locked) G.Accent else G.TextFaint, maxLines = 3,
        )
        Spacer(Modifier.weight(1f))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Save", null, {
                store.saveProfile(p.copy(name = p.name.ifBlank { "Profile" }))
                nav.back()
            })
            if (!isNew && profiles.size > 1) {
                ActionButton(if (confirmDelete) "Press again to delete" else "Delete profile", null, {
                    if (confirmDelete) { store.deleteProfile(p.id); nav.back() } else confirmDelete = true
                })
            }
            ActionButton("Cancel", null, { nav.back() })
        }
    }

    if (editingName) {
        TextInputDialog(
            label = "Profile name",
            initial = p.name,
            keyboardType = KeyboardType.Text,
            onDone = { p = p.copy(name = it.take(20).ifBlank { p.name }); editingName = false },
            onCancel = { editingName = false },
        )
    }
    if (pinStep > 0) {
        PinPad(
            title = if (pinStep == 1) "Choose a 4-digit PIN" else "Enter the PIN again",
            subtitle = if (p.kids) "Needed to leave ${p.name}" else "Needed to open ${p.name}",
            error = pinError,
            onPin = { pin ->
                if (pinStep == 1) {
                    firstPin = pin; pinError = null; pinStep = 2
                } else if (pin == firstPin) {
                    p = store.withPin(p, pin); pinStep = 0; firstPin = ""
                } else {
                    pinError = "PINs didn't match – choose again"; pinStep = 1; firstPin = ""
                }
            },
            onCancel = { pinStep = 0; firstPin = "" },
        )
    }
}

@Composable
private fun SelectChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FocusCard(onClick = onClick, corner = 16.dp, focusedScale = 1.06f, modifier = Modifier.height(32.dp)) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(G.Accent))
                Spacer(Modifier.width(7.dp))
            }
            T(label, size = 13.sp)
        }
    }
}
