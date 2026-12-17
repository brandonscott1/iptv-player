package com.bscott.glasstv.ui

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.launch
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import com.bscott.glasstv.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Design tokens from the v3 mockups. Fire TV renders 1920×1080 at 2x density,
 * so mockup pixels ÷ 2 = dp (e.g. 96px overscan = 48dp, 22px text = 11sp).
 */
object G {
    /** Deep version of the profile screen's daylight blue (solid fallback; screens paint [BgBrush]). */
    val Bg = Color(0xFF15295A)
    /** App background: the profile picker's gradient, deepened so white text stays easy to read. */
    val BgBrush: Brush = Brush.linearGradient(
        listOf(Color(0xFF55597E), Color(0xFF2E4B83), Color(0xFF1E3B70), Color(0xFF15295A)),
        start = Offset(0f, 0f), end = Offset(1900f, 1100f),
    )
    /** Liquid glass: mostly clear (the blurred artwork does the work), just enough shade for text. */
    val Glass = Color(0x4D0E1E44)          // ~30% navy tint
    val GlassStrong = Color(0xD90C1017)    // panels over live video
    val GlassFocused = Color(0xCC1F2633)
    val Chip = Color(0xFF233A66)
    /** Resting fill for focusable text cells: barely-there frosted white. */
    val Cell = Color(0x17FFFFFF)
    val Edge = Color(0x24FFFFFF)
    /** Liquid-glass rim: brighter on the top edge, fading towards the bottom. */
    val Rim = Brush.verticalGradient(listOf(Color(0x59FFFFFF), Color(0x14FFFFFF), Color(0x0AFFFFFF)))
    val Text = Color(0xFFF5F7FA)
    val TextDim = Color(0xB8E6EAF0)
    val TextFaint = Color(0x80E6EAF0)
    val Accent = Color(0xFF4C8DFF)
    val Live = Color(0xFFFF4B4B)
    val Track = Color(0x33FFFFFF)
    /** The rainbow rim from the Halo logo: violet → blue → cyan → green → yellow → pink. */
    val SpectrumColors = listOf(
        Color(0xFF8B5CF6), Color(0xFF3B82F6), Color(0xFF22D3EE), Color(0xFF34D399), Color(0xFFFACC15), Color(0xFFFB7185),
    )
    val Spectrum: Brush = Brush.horizontalGradient(SpectrumColors)
    /** The same hues washed towards white: an iridescent sheen rather than a rainbow. */
    val Pearl = SpectrumColors.map { androidx.compose.ui.graphics.lerp(it, Color.White, 0.6f) }
    val Sheen: Brush = Brush.horizontalGradient(Pearl.map { it.copy(alpha = 0.55f) })
    /** Focus ring: white glass with a soft iridescent shimmer as it goes round. */
    val SpectrumRing: Brush = Brush.sweepGradient((Pearl + Pearl.first()).map { androidx.compose.ui.graphics.lerp(it, Color.White, 0.35f) })

    val SafeH = 56.dp
    val SafeV = 48.dp
}

fun Modifier.glass(corner: Dp = 14.dp, tint: Color = G.Glass): Modifier {
    val shape = RoundedCornerShape(corner)
    return this
        .clip(shape)
        .frost()
        .background(tint)
        .glassEdges(corner)
}

/**
 * The look of thick glass, drawn once per layout (no per-frame cost): a soft sheen on the
 * upper half, a faint inner glow along the edges (light bending through the glass), and a
 * thin rim that catches the light at the top-left and bottom-right like Apple's Liquid Glass.
 */
fun Modifier.glassEdges(corner: Dp, strength: Float = 1f): Modifier = this.drawWithCache {
    val r = corner.toPx()
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.16f * strength),
        0.5f to Color.White.copy(alpha = 0.03f * strength),
        1f to Color.Transparent,
    )
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.70f * strength),
        0.28f to Color.White.copy(alpha = 0.14f * strength),
        0.72f to Color.White.copy(alpha = 0.06f * strength),
        1f to Color.White.copy(alpha = 0.38f * strength),
        start = Offset.Zero, end = Offset(size.width * 0.55f + size.height, size.height),
    )
    val inner = (0 until 4).map { i -> (1.5f + i * 2f).dp.toPx() to Color.White.copy(alpha = (0.07f - i * 0.016f) * strength) }
    val hair = 1.dp.toPx()
    onDrawBehind {
        drawRect(sheen)
        for ((inset, c) in inner) {
            drawRoundRect(
                color = c, topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset),
                cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)), style = Stroke(width = 2.dp.toPx()),
            )
        }
        drawRoundRect(
            brush = rim, topLeft = Offset(hair / 2, hair / 2), size = Size(size.width - hair, size.height - hair),
            cornerRadius = CornerRadius((r - hair / 2).coerceAtLeast(0f)), style = Stroke(width = hair),
        )
    }
}

/** D-pad select → click (fires on key-up, only if key-down happened here), long-press, and Menu key. */
fun Modifier.tvKeys(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
    state: KeyState,
): Modifier = this.onKeyEvent { e ->
    val select = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
    when {
        select && e.type == KeyEventType.KeyDown -> {
            if (e.nativeKeyEvent.repeatCount == 0) {
                state.pressed = true
                state.longFired = false
            } else if (onLongClick != null && state.pressed && !state.longFired && e.nativeKeyEvent.isLongPress) {
                state.longFired = true
                onLongClick()
            }
            true
        }
        select && e.type == KeyEventType.KeyUp -> {
            if (state.pressed && !state.longFired) onClick()
            state.pressed = false
            true
        }
        e.key == Key.Menu && onMenu != null -> {
            if (e.type == KeyEventType.KeyUp) onMenu()
            true
        }
        else -> false
    }
}

class KeyState {
    var pressed = false
    var longFired = false
}

enum class FocusStyle {
    /** Text/controls: turns into a solid white pill with dark text (tvOS buttons, menus). */
    Pill,
    /** Artwork: lifts towards you with a soft shadow (no sheen, so scrolling rows stays calm). */
    Lift,
}

/** True inside a focused white pill, so text and icons flip to dark. */
val LocalOnLight = compositionLocalOf { false }

private val Ink = Color(0xFF0B0D12)

/** Maps light colours to dark ones when drawn on a white focused pill. */
fun onLight(c: Color): Color =
    if (c.red > 0.7f && c.green > 0.7f && c.blue > 0.7f) Ink.copy(alpha = c.alpha.coerceAtLeast(0.55f)) else c

@Composable
fun tvTint(): Color = if (LocalOnLight.current) Ink else Color.White

/**
 * The focus treatment used everywhere, modelled on tvOS: no outlines or glows.
 * Pill: the element becomes solid white with dark content. Lift: artwork scales
 * up with a soft shadow, and a light sheen passes over it.
 */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    style: FocusStyle = FocusStyle.Pill,
    focusedScale: Float = if (style == FocusStyle.Lift) 1.1f else 1.05f,
    tint: Color = G.Cell,
    focusedTint: Color? = null,
    onFocus: () -> Unit = {},
    onFocusChange: ((Boolean) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val keyState = remember { KeyState() }
    val scale by animateFloatAsState(
        if (focused) focusedScale else 1f,
        spring(dampingRatio = 1f, stiffness = 520f), // no overshoot: a bounce on every move makes rows look shaky
        label = "focusScale",
    )
    val shine = remember { Animatable(-1f) }
    LaunchedEffect(focused) {
        if (focused && style != FocusStyle.Lift) {
            // A light sweep across the glass/artwork as it takes focus (once, not looping).
            shine.snapTo(-0.7f)
            shine.animateTo(1.7f, tween(700))
        }
    }
    val shape = RoundedCornerShape(corner)
    val bg = if (focused) focusedTint ?: (if (style == FocusStyle.Pill) Color.White else tint) else tint
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                cameraDistance = 16f * density
            }
            .drawBehind {
                if (focused) {
                    // Soft, diffuse shadow (tvOS style): centred under the element with only a slight
                    // downward offset, fading smoothly. Many faint layers instead of a few strong ones,
                    // so there are no visible rings and it never looks heavy, even on light backgrounds.
                    val r = corner.toPx()
                    val small = style == FocusStyle.Pill || size.height < 60.dp.toPx()
                    val blur = (if (small) 6.dp else 14.dp).toPx()
                    val dy = (if (small) 1.dp else 3.dp).toPx()
                    val total = if (small) 0.12f else 0.20f
                    val steps = 12
                    val color = Color.Black.copy(alpha = total / steps)
                    for (i in 1..steps) {
                        val g = blur * i / steps
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(-g, -g + dy),
                            size = Size(size.width + 2 * g, size.height + 2 * g),
                            cornerRadius = CornerRadius(r + g),
                        )
                    }
                }
            }
            .clip(shape)
            .then(if (tint.alpha > 0f && tint.alpha < 0.99f) Modifier.frost() else Modifier) // opaque cards hide it anyway
            .background(bg)
            .then(if (tint.alpha > 0f && tint.alpha < 0.99f && !(focused && style == FocusStyle.Pill)) Modifier.glassEdges(corner, if (focused) 1.3f else 0.8f) else Modifier)
            .drawWithContent {
                drawContent()
                if (focused && shine.value < 1.6f && style != FocusStyle.Lift && bg.luminance() < 0.8f) {
                    val w = size.width
                    val x = shine.value * w
                    drawRect(
                        Brush.linearGradient(
                            0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.20f), 1f to Color.Transparent,
                            start = Offset(x - w * 0.35f, 0f), end = Offset(x + w * 0.05f, size.height),
                        )
                    )
                }
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                if (focused != it.isFocused) onFocusChange?.invoke(it.isFocused)
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .tvKeys(onClick, onLongClick, onMenu, keyState)
            .focusable(),
    ) {
        val light = focused && bg.luminance() > 0.6f
        CompositionLocalProvider(LocalOnLight provides light) { content(focused) }
    }
}

/** tvOS-style button: translucent pill, solid white with dark label when focused. */
@Composable
fun PillButton(
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    height: Dp = 40.dp,
) {
    FocusCard(
        onClick = onClick,
        focusRequester = focusRequester,
        corner = height / 2,
        tint = Color(0x2EFFFFFF),
        modifier = modifier.height(height),
    ) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tvTint(), modifier = Modifier.size(height * 0.45f))
                Spacer(Modifier.width(7.dp))
            }
            T(label, size = 14.sp, weight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun T(
    text: String,
    size: TextUnit = 13.sp,
    modifier: Modifier = Modifier,
    color: Color = G.Text,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    shadow: Shadow? = null,
) {
    Text(
        style = if (shadow != null) TextStyle(shadow = shadow) else LocalTextStyle.current,
        text = text,
        modifier = modifier,
        color = if (LocalOnLight.current) onLight(color) else color,
        fontSize = size,
        fontWeight = weight,
        fontFamily = Inter,
        letterSpacing = if (size.value >= 22f) (-0.02).em else 0.em,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        lineHeight = size * 1.25f,
    )
}

/** Channel logos always sit in the same neutral dark chip, never floating. */
@Composable
fun LogoChip(url: String?, name: String, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val painter = rememberAsyncImagePainter(url)
    val loaded = painter.state is AsyncImagePainter.State.Success
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.22f))
            .background(G.Chip)
            .border(1.dp, G.Edge, RoundedCornerShape(size * 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalOnLight provides false) {
        if (!loaded) {
            T(initials(name), size = (size.value * 0.34f).sp, color = G.TextDim, weight = FontWeight.SemiBold)
        }
        if (url != null) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.padding(size * 0.14f).fillMaxWidth().fillMaxHeight(),
            )
        }
        }
    }
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** Soft shadow that keeps light text readable over bright artwork. */
val ArtShadow = Shadow(Color(0xB3000000), Offset(0f, 2f), blurRadius = 14f)

fun initials(name: String): String =
    name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "TV" }

/** Progress in the Halo spectrum (the logo's rainbow rim); [color] is kept for call sites but unused. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp, color: Color = G.Accent) {
    val track = if (LocalOnLight.current) Color(0x26000000) else G.Track
    Box(modifier.height(height).clip(RoundedCornerShape(height)).background(track)) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(height))
                .iridescent()
        )
    }
}

@Composable
fun Pill(text: String, dot: Color? = null, modifier: Modifier = Modifier, size: TextUnit = 10.sp) {
    val light = LocalOnLight.current
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (light) Color(0x14000000) else Color(0x66000000))
            .border(1.dp, if (light) Color(0x33000000) else Color(0x40FFFFFF), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(4.dp))
        }
        T(text, size = size, weight = FontWeight.Medium)
    }
}

/** Current time that ticks on the minute. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val t = System.currentTimeMillis()
            delay(60_000 - t % 60_000 + 50)
            now = System.currentTimeMillis()
        }
    }
    return now
}

private val hm = SimpleDateFormat("HH:mm", Locale.UK)
fun hhmm(ms: Long): String = synchronized(hm) { hm.format(Date(ms)) }

@Composable
fun Clock(modifier: Modifier = Modifier) {
    T(hhmm(rememberNow()), size = 15.sp, modifier = modifier, weight = FontWeight.Medium)
}

fun formatDuration(secs: Int?): String? {
    if (secs == null || secs <= 0) return null
    val m = secs / 60
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}min"
}

fun formatMsLeft(positionMs: Long, durationMs: Long): String {
    val left = ((durationMs - positionMs) / 60_000).coerceAtLeast(1)
    return "$left min left"
}

fun requestFocusSafely(fr: FocusRequester) {
    runCatching { fr.requestFocus() }
}

/**
 * Iridescent glass fill (progress, selection dots): frosted white, a faint pearl sheen across
 * it and a fine spectrum line along the bottom edge, like the rim on the Halo logo.
 */
fun Modifier.iridescent(): Modifier = this.drawBehind {
    drawRect(Color.White.copy(alpha = 0.86f))
    drawRect(G.Sheen)
    val rim = (size.height * 0.28f).coerceIn(0.75f, 1.5.dp.toPx())
    drawRect(G.Spectrum, topLeft = Offset(0f, size.height - rim), size = Size(size.width, rim), alpha = 0.85f)
}
