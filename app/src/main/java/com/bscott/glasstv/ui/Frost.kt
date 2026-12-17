package com.bscott.glasstv.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Real frosted glass without per-frame cost: the backdrop artwork is blurred
 * once (small, on a background thread) and each glass panel draws its own
 * slice of that blurred image behind its tint. Used only over still artwork,
 * never over live video.
 */
class FrostState {
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    var size by mutableStateOf(IntSize.Zero)
}

val LocalFrost = staticCompositionLocalOf<FrostState?> { null }

private const val FROST_W = 320
private const val FROST_H = 180

@Composable
fun FrostedBackdrop(url: String?, scrims: List<Brush> = emptyList(), content: @Composable BoxScope.() -> Unit) {
    val frost = remember { FrostState() }
    val context = LocalContext.current
    val density = LocalDensity.current
    LaunchedEffect(url) {
        frost.bitmap = null
        if (url.isNullOrBlank()) return@LaunchedEffect
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(FROST_W, FROST_H)
            .scale(Scale.FILL)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return@LaunchedEffect
        val bmp = runCatching { result.drawable.toBitmap() }.getOrNull() ?: return@LaunchedEffect
        frost.bitmap = withContext(Dispatchers.Default) {
            runCatching {
                val blurred = Blur.vivid(Blur.cropAndBlur(bmp, FROST_W, FROST_H, radius = 7)).asImageBitmap()
                // Panels must frost what is actually behind them, scrims included.
                CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(blurred), Size(FROST_W.toFloat(), FROST_H.toFloat())) {
                    scrims.forEach { drawRect(it) }
                }
                blurred
            }.getOrNull()
        }
    }
    CompositionLocalProvider(LocalFrost provides frost) {
        Box(Modifier.fillMaxSize().onSizeChanged { frost.size = it }) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            scrims.forEach { Box(Modifier.fillMaxSize().background(it)) }
            content()
        }
    }
}

/** Draws this element's slice of the blurred backdrop (no-op where there is none). */
fun Modifier.frost(): Modifier = composed {
    val frost = LocalFrost.current ?: return@composed Modifier
    var pos by remember { mutableStateOf(Offset.Zero) }
    Modifier
        .onGloballyPositioned { pos = it.positionInRoot() }
        .drawBehind {
            val bmp = frost.bitmap ?: return@drawBehind
            val s = frost.size
            if (s.width == 0 || s.height == 0) return@drawBehind
            drawImage(
                image = bmp,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bmp.width, bmp.height),
                dstOffset = IntOffset(-pos.x.roundToInt(), -pos.y.roundToInt()),
                dstSize = s,
                filterQuality = FilterQuality.Low,
            )
        }
}

object Blur {
    /** Liquid-glass vibrancy: a bit more saturation and a touch of light in the blurred backdrop. */
    fun vivid(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cm = android.graphics.ColorMatrix().apply { setSaturation(1.45f) }
        val lift = android.graphics.ColorMatrix(floatArrayOf(
            1.06f, 0f, 0f, 0f, 8f,
            0f, 1.06f, 0f, 0f, 8f,
            0f, 0f, 1.06f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f,
        ))
        cm.postConcat(lift)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(cm) }
        android.graphics.Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /** Centre-crops to w:h (same as ContentScale.Crop), scales to w×h and box-blurs 3× (≈ gaussian). */
    fun cropAndBlur(src: Bitmap, w: Int, h: Int, radius: Int): Bitmap {
        val targetRatio = w.toFloat() / h
        val srcRatio = src.width.toFloat() / src.height
        val (cw, ch) = if (srcRatio > targetRatio) {
            (src.height * targetRatio).toInt() to src.height
        } else {
            src.width to (src.width / targetRatio).toInt()
        }
        val cropped = Bitmap.createBitmap(src, (src.width - cw) / 2, (src.height - ch) / 2, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
        val scaled = Bitmap.createScaledBitmap(cropped, w, h, true)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) {
            boxHorizontal(px, w, h, radius)
            boxVertical(px, w, h, radius)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun boxHorizontal(p: IntArray, w: Int, h: Int, r: Int) {
        val out = IntArray(w)
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val c = p[row + i.coerceIn(0, w - 1)]
                sa += c ushr 24; sr += (c shr 16) and 0xff; sg += (c shr 8) and 0xff; sb += c and 0xff
            }
            for (x in 0 until w) {
                out[x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = p[row + (x + r + 1).coerceAtMost(w - 1)]
                val rem = p[row + (x - r).coerceAtLeast(0)]
                sa += (add ushr 24) - (rem ushr 24)
                sr += ((add shr 16) and 0xff) - ((rem shr 16) and 0xff)
                sg += ((add shr 8) and 0xff) - ((rem shr 8) and 0xff)
                sb += (add and 0xff) - (rem and 0xff)
            }
            System.arraycopy(out, 0, p, row, w)
        }
    }

    private fun boxVertical(p: IntArray, w: Int, h: Int, r: Int) {
        val out = IntArray(h)
        val div = 2 * r + 1
        for (x in 0 until w) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val c = p[i.coerceIn(0, h - 1) * w + x]
                sa += c ushr 24; sr += (c shr 16) and 0xff; sg += (c shr 8) and 0xff; sb += c and 0xff
            }
            for (y in 0 until h) {
                out[y] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = p[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val rem = p[(y - r).coerceAtLeast(0) * w + x]
                sa += (add ushr 24) - (rem ushr 24)
                sr += ((add shr 16) and 0xff) - ((rem shr 16) and 0xff)
                sg += ((add shr 8) and 0xff) - ((rem shr 8) and 0xff)
                sb += (add and 0xff) - (rem and 0xff)
            }
            for (y in 0 until h) p[y * w + x] = out[y]
        }
    }
}
