package com.bscott.glasstv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bscott.glasstv.GlassApp

/** A title's age rating (UK, else US), looked up once and cached; null while unknown. */
@Composable
fun rememberAgeRating(tv: Boolean, key: String, tmdbId: Int?, name: String, year: String?): String? {
    val r by produceState(GlassApp.repo.knownAgeRating(key), key) {
        value = runCatching { GlassApp.repo.ageRating(tv, key, tmdbId, name, year) }.getOrNull()
    }
    return r
}

/** Colours by how grown-up the rating is: green U/G, yellow PG, orange 12, pink 15, red 18. */
private fun ageColours(rating: String): Pair<Color, Color> = when (rating.uppercase().trim()) {
    "U", "UC", "G", "TV-Y", "TV-G" -> Color(0xFF1FA65A) to Color.White
    "PG", "TV-Y7", "TV-Y7-FV", "TV-PG" -> Color(0xFFF5B900) to Color(0xFF1B1B1B)
    "12", "12A", "PG-13" -> Color(0xFFF07F1A) to Color.White
    "15", "TV-14" -> Color(0xFFE0457B) to Color.White
    "18", "R18", "R", "NC-17", "TV-MA" -> Color(0xFFD62839) to Color.White
    else -> Color(0x40FFFFFF) to Color.White
}

@Composable
fun AgeBadge(rating: String, height: Dp = 20.dp, modifier: Modifier = Modifier) {
    val (bg, fg) = ageColours(rating)
    Box(
        modifier.height(height).clip(RoundedCornerShape(height / 4)).background(bg).padding(horizontal = height * 0.35f),
        contentAlignment = Alignment.Center,
    ) { T(rating.uppercase(), size = (height.value * 0.58f).sp, weight = FontWeight.Bold, color = fg) }
}
