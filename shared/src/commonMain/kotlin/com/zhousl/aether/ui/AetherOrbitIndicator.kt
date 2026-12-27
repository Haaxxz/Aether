package com.zhousl.aether.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zhousl.aether.platform.LocalReduceMotion
import com.zhousl.aether.ui.theme.AetherOnSurface
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Aether's signature working indicator: three embers orbiting a small
 * glowing core on a tilted ellipse — a living cursor that sits at the
 * bottom of the current last line while the model thinks, streams, or
 * executes tools. Deliberately not the generic three bouncing dots.
 *
 * One infinite transition drives everything; the canvas is tiny, so the
 * per-frame cost is negligible. With reduced motion the orbit freezes
 * into a static mark.
 */
@Composable
fun AetherOrbitIndicator(
    modifier: Modifier = Modifier,
    width: Dp = 30.dp,
    height: Dp = 20.dp,
    coreColor: Color = AetherOnSurface,
    particleColor: Color = AetherOnSurface,
    ringColor: Color = AetherOnSurfaceVariant,
) {
    val reduceMotion = LocalReduceMotion.current
    val phase = if (reduceMotion) {
        0.18f
    } else {
        val transition = rememberInfiniteTransition(label = "aether_orbit")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_700, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "aether_orbit_phase",
        )
        animated
    }

    Canvas(
        modifier = modifier
            .size(width = width, height = height)
            .semantics { contentDescription = "Aether is working" },
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radiusX = size.width * 0.40f
        val radiusY = size.height * 0.34f
        val baseAngle = phase * 2f * PI.toFloat()

        // Faint orbit ring.
        drawOval(
            color = ringColor.copy(alpha = 0.28f),
            topLeft = Offset(center.x - radiusX, center.y - radiusY),
            size = Size(radiusX * 2f, radiusY * 2f),
            style = Stroke(width = 1f),
        )

        // Breathing core: alpha swells once per orbit.
        val corePulse = 0.72f + 0.28f * (0.5f + 0.5f * sin(baseAngle * 2f))
        val coreRadius = size.height * 0.14f * (0.9f + 0.18f * corePulse)
        drawCircle(
            color = coreColor.copy(alpha = 0.16f * corePulse),
            radius = coreRadius * 2.4f,
            center = center,
        )
        drawCircle(
            color = coreColor.copy(alpha = corePulse),
            radius = coreRadius,
            center = center,
        )

        // Three embers, 120 degrees apart. Depth (sin of angle) drives
        // size and alpha so each particle swells as it swings toward
        // the viewer and dims behind the core.
        repeat(3) { index ->
            val angle = baseAngle + index * (2f * PI.toFloat() / 3f)
            val depth = sin(angle)
            val position = Offset(
                x = center.x + radiusX * cos(angle),
                y = center.y + radiusY * depth,
            )
            val particleRadius = size.height * (0.075f + 0.045f * (depth * 0.5f + 0.5f))
            val particleAlpha = 0.38f + 0.62f * (depth * 0.5f + 0.5f)
            drawCircle(
                color = particleColor.copy(alpha = 0.18f * particleAlpha),
                radius = particleRadius * 2.1f,
                center = position,
            )
            drawCircle(
                color = particleColor.copy(alpha = particleAlpha),
                radius = particleRadius,
                center = position,
            )
        }
    }
}
