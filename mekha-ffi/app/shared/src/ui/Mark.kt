package com.mekha.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.random.Random

/** The cloud mark from design/claude-design/Mekha/assets/Logos/mekha-mark.svg (48×48 viewBox). */
@Composable
fun MekhaMark(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val k = size.minDimension / 48f
        fun at(x: Float, y: Float) = Offset(x * k, y * k)
        drawCircle(color, 11f * k, at(25f, 22f))
        drawCircle(color, 7.5f * k, at(14f, 28f))
        drawCircle(color, 6.5f * k, at(35.5f, 29f))
        drawRoundRect(color, at(6.5f, 28f), Size(35.5f * k, 12f * k), CornerRadius(6f * k))
        // The two stripes are cut out of the cloud, not drawn on it.
        drawRect(Color.Black, at(0f, 28.5f), Size(48f * k, 2.5f * k), blendMode = BlendMode.Clear)
        drawRect(Color.Black, at(0f, 34f), Size(48f * k, 2.5f * k), blendMode = BlendMode.Clear)
        drawCircle(color, 2.2f * k, at(40f, 10f))
    }
}

/** The faint star field of the PIN and payment-success screens. Same stars on every frame. */
@Composable
fun Stars(color: Color, modifier: Modifier = Modifier, count: Int = 140) {
    val stars = remember { Random(5).let { r -> List(count) { Triple(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 1.4f) } } }
    BoxWithConstraints(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            stars.forEach { (x, y, radius) -> drawCircle(color.copy(alpha = 0.35f + radius / 4f), radius, Offset(x * size.width, y * size.height)) }
        }
    }
}
