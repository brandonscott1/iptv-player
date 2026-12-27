package com.bscott.glasstv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The kids player: YouTube Kids-style. Big round buttons in the middle of the bottom, a chunky
 * yellow progress bar, the rounded kids font, subtitles on/off only, and big "Up next" tiles.
 */

private val TextShadow = Shadow(Color(0x99000000), Offset(0f, 2f), 6f)
private val Sun = Color(0xFFFFD43B)

/** What a tile in "Up next" opens. */
class KidsPick(
    val key: String,
    val image: String?,
    val logo: String?,
    val title: String,
    val subtitle: String?,
    val onClick: () -> Unit,
)

@Composable
private fun KidsRoundButton(
    icon: ImageVector,
    size: Dp,
    colour: Color,
    iconTint: Color = Color.White,
    focusRequester: FocusRequester? = null,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.16f else 1f, KidsBouncy, label = "kidsBtn")
    FocusCard(
        onClick = onClick, corner = size / 2, style = FocusStyle.Lift, focusedScale = 1f, tint = Color.Transparent,
        focusRequester = focusRequester, onFocusChange = { focused = it; if (it) onFocus() },
        modifier = Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale },
    ) { f ->
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(colour).border(if (f) 6.dp else 0.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(size * 0.5f)) }
    }
}

@Composable
fun KidsPlayerControls(
    title: String,
    subtitle: String?,
    playing: Boolean,
    position: Long,
    duration: Long,
    subtitlesOn: Boolean?,
    playFocus: FocusRequester,
    onActivity: () -> Unit,
    onFocusedChange: (Boolean) -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSubtitles: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // Soft shade top and bottom so the controls read on any picture.
        Box(Modifier.fillMaxWidth().height(170.dp).background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(300.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))

        Column(Modifier.align(Alignment.TopStart).padding(start = 56.dp, top = 40.dp, end = 56.dp)) {
            KidsText(title, 30.sp, color = Color.White, shadow = TextShadow)
            if (!subtitle.isNullOrBlank()) KidsText(subtitle, 19.sp, weight = FontWeight.SemiBold, color = Color(0xE6FFFFFF), shadow = TextShadow)
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 70.dp, end = 70.dp, bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(30.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.onFocusChanged { onFocusedChange(it.hasFocus) },
            ) {
                KidsRoundButton(Icons.Filled.Replay10, 74.dp, Color(0xFFFF5F98), onFocus = onActivity) { onSeek(-10_000); onActivity() }
                KidsRoundButton(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, 108.dp, Sun, iconTint = KidsNavy,
                    focusRequester = playFocus, onFocus = onActivity,
                ) { onPlayPause(); onActivity() }
                KidsRoundButton(Icons.Filled.Forward10, 74.dp, Color(0xFF18B9A8), onFocus = onActivity) { onSeek(10_000); onActivity() }
                if (subtitlesOn != null) {
                    KidsRoundButton(
                        Icons.Filled.ClosedCaption, 74.dp, if (subtitlesOn) Color(0xFF8B78FF) else Color(0x66FFFFFF),
                        onFocus = onActivity,
                    ) { onSubtitles(); onActivity() }
                }
            }
            Spacer(Modifier.height(26.dp))
            KidsProgressBar(position, duration)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                KidsText(clock(position), 18.sp, weight = FontWeight.SemiBold, color = Color.White, shadow = TextShadow)
                Spacer(Modifier.weight(1f))
                if (duration > 0) KidsText(clock(duration), 18.sp, weight = FontWeight.SemiBold, color = Color.White, shadow = TextShadow)
            }
        }
    }
}

/** Thick rounded bar with a big white knob. */
@Composable
private fun KidsProgressBar(position: Long, duration: Long) {
    val f = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    BoxWithConstraints(Modifier.fillMaxWidth().height(30.dp)) {
        val knob = 30.dp
        Box(Modifier.align(Alignment.CenterStart).fillMaxWidth().height(14.dp).clip(CircleShape).background(Color(0x55FFFFFF))) {
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(CircleShape).background(Sun))
        }
        Box(
            Modifier.offset(x = (maxWidth - knob) * f).size(knob).clip(CircleShape).background(Color.White).border(5.dp, Sun, CircleShape)
        )
    }
}

/** "Up next": the next episode first (with its countdown), then a few kid-safe picks. */
@Composable
fun KidsUpNext(
    heading: String,
    picks: List<KidsPick>,
    countdown: Int?,
    firstFocus: FocusRequester,
    onFocusedChange: (Boolean) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0xCC000000), Color(0xEE000000))))) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 40.dp)) {
            Row(Modifier.padding(start = 64.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                KidsText(heading, 32.sp, color = Color.White, shadow = TextShadow)
                if (countdown != null) {
                    Spacer(Modifier.width(16.dp))
                    Box(Modifier.size(46.dp).clip(CircleShape).background(Sun), contentAlignment = Alignment.Center) {
                        KidsText("$countdown", 22.sp, color = KidsNavy)
                    }
                }
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                contentPadding = PaddingValues(horizontal = 64.dp, vertical = 14.dp),
                modifier = Modifier.onFocusChanged { onFocusedChange(it.hasFocus) },
            ) {
                itemsIndexed(picks.uniqueBy { it.key }, key = { _, p -> p.key }) { i, p ->
                    Box(Modifier.width(if (i == 0) 360.dp else 300.dp)) {
                        KidsTile(
                            p.image, p.logo, p.title, KidsTileColours[i % KidsTileColours.size],
                            subtitle = p.subtitle, light = true,
                            focusRequester = if (i == 0) firstFocus else null,
                            onClick = p.onClick,
                        )
                    }
                }
            }
        }
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Friendly status bubble (loading / won't play) that keeps clear of the big buttons. */
@Composable
fun KidsStatus(title: String, hint: String?, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).background(Color(0xF2FFFFFF)).padding(horizontal = 30.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KidsText(title, 26.sp)
        if (hint != null) KidsText(hint, 17.sp, weight = FontWeight.Medium, color = KidsNavy.copy(alpha = 0.7f))
    }
}
