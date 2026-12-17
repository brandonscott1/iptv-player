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
