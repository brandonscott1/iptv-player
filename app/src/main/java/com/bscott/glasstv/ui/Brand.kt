package com.bscott.glasstv.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bscott.glasstv.R
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer

/** The HALO wordmark (vector from the brand SVG), sized by height. */
@Composable
fun HaloWordmark(height: Dp = 20.dp, modifier: Modifier = Modifier, color: Color = Color.White) {
    Image(
        painter = painterResource(R.drawable.halo_wordmark),
        contentDescription = "Halo",
        contentScale = ContentScale.FillHeight,
        colorFilter = ColorFilter.tint(color),
        modifier = modifier.height(height),
    )
}

/** Start-up screen: the Halo ring drawing in around the wordmark, then fading to the app. */
@Composable
fun HaloSplash(animate: Boolean = true) {
    val appear = remember { Animatable(if (animate) 0f else 1f) }
    val turn = remember { Animatable(if (animate) -40f else 0f) }
    LaunchedEffect(Unit) {
        if (animate) {
            kotlinx.coroutines.coroutineScope {
                kotlinx.coroutines.launch { appear.animateTo(1f, tween(750, easing = FastOutSlowInEasing)) }
                kotlinx.coroutines.launch { turn.animateTo(0f, tween(1_400, easing = FastOutSlowInEasing)) }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(G.Bg), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.size(250.dp).graphicsLayer {
                val a = appear.value
                alpha = a
                scaleX = 0.86f + 0.14f * a; scaleY = scaleX
                rotationZ = turn.value
            }
        ) {
            val r = size.minDimension / 2 - 14.dp.toPx()
            drawCircle(brush = G.ProfileRing, radius = r, alpha = 0.16f, style = Stroke(22.dp.toPx()))
            drawCircle(brush = G.ProfileRing, radius = r, alpha = 0.95f, style = Stroke(3.dp.toPx()))
        }
        HaloWordmark(
            height = 40.dp,
            modifier = Modifier.graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 10.dp.toPx() },
        )
    }
}
