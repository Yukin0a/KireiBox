package com.kireibox.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate

/** Opaque seamless paper backdrop, with broad light falloff instead of a visible spotlight. */
@Composable
internal fun ShelfStudioBackdrop(dark: Boolean, accent: Color) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(
            if (dark) listOf(Color(0xFF3A3F49), Color(0xFF2C3038), Color(0xFF22252B))
            else listOf(Color(0xFFEDF1F3), Color(0xFFE6ECEE), Color(0xFFE0E7EA)),
        ))
        drawRect(Brush.radialGradient(
            listOf(accent.copy(alpha = if (dark) .09f else .07f), Color.Transparent),
            center = Offset(size.width * .9f, size.height * .5f),
            radius = size.maxDimension * .55f,
        ))
        // Sunlight through a three-pane window, slanted across the wall and fading downwards.
        // Each pane is stacked a few times, slightly larger each time, for soft edges without blur.
        val w = size.width
        val h = size.height
        val sun = if (dark) Color(0xFFCADBFF) else Color(0xFFFFFAEC)
        val base = if (dark) .022f else .16f
        rotate(-16f, Offset(w * .3f, 0f)) {
            for (i in 0 until 3) {
                val x0 = w * (-.06f + i * .2f)
                val pw = w * .165f
                for (k in 0 until 6) {
                    val g = k * w * .012f
                    drawRect(
                        Brush.verticalGradient(0f to sun.copy(alpha = base), 1f to Color.Transparent, startY = -h * .12f, endY = h * .62f),
                        Offset(x0 - g, -h * .12f - g),
                        Size(pw + 2 * g, h * .74f + 2 * g),
                    )
                }
            }
        }
    }
}
