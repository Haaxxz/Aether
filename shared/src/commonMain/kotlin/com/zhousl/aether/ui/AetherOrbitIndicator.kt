package com.zhousl.aether.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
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
 * Actual work state the orbit reflects, independent of any elapsed-time
 * timer. Callers derive this from real activity signals (token arrival,
 * running tools, scan attempts, time since last activity), so the
 * animation never pretends progress that is not happening.
 */
enum class AetherWorkState {
    /** No tokens yet; model is thinking. Slow, soft orbit. */
    Thinking,

    /** Text is actively arriving. Fast, bright orbit. */
    Streaming,

    /** A tool is executing right now. Brisk orbit, brighter ring. */
    ToolExecuting,

    /** Waiting on a provider / model-scan attempt. Measured orbit with
     *  counter-rotating ring arcs. */
    Waiting,

    /** No activity for a while. Very slow and dim — visibly stalled,
     *  not fake progress. */
    Stalled,
}

private data class OrbitMotion(
    val periodMillis: Float,
    val brightness: Float,
    val ringAlpha: Float,
    val counterArcs: Boolean = false,
)

private fun orbitMotion(state: AetherWorkState): OrbitMotion = when (state) {
    AetherWorkState.Thinking -> OrbitMotion(2_400f, 0.75f, 0.22f)
    AetherWorkState.Streaming -> OrbitMotion(1_050f, 1f, 0.34f)
    AetherWorkState.ToolExecuting -> OrbitMotion(1_350f, 0.95f, 0.55f)
    AetherWorkState.Waiting -> OrbitMotion(2_000f, 0.65f, 0.30f, counterArcs = true)
    AetherWorkState.Stalled -> OrbitMotion(4_600f, 0.32f, 0.12f)
}

/**
 * Aether's signature working indicator: three embers orbiting a small
 * glowing core on a tilted ellipse — a living cursor that sits at the
 * bottom of the current last line while the model works. Deliberately
 * not the generic three bouncing dots.
 *
 * Speed and brightness follow [state], which callers derive from real
 * activity; phase is accumulated per frame so state changes ease the
 * orbit faster or slower instead of restarting it. The canvas is tiny,
 * so per-frame cost is negligible. With reduced motion the orbit
 * freezes into a static mark (brightness still reflects state).
 */
@Composable
fun AetherOrbitIndicator(
    modifier: Modifier = Modifier,
    state: AetherWorkState = AetherWorkState.Thinking,
    width: Dp = 30.dp,
    height: Dp = 20.dp,
    coreColor: Color = AetherOnSurface,
    particleColor: Color = AetherOnSurface,
    ringColor: Color = AetherOnSurfaceVariant,
) {
    val reduceMotion = LocalReduceMotion.current
    val motion = orbitMotion(state)
    var phase by remember { mutableFloatStateOf(0.18f) }
    var lastFrameMillis by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(state, reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        lastFrameMillis = -1L
        while (true) {
            withFrameMillis { frameMillis ->
                val previous = lastFrameMillis
                lastFrameMillis = frameMillis
                if (previous > 0L) {
                    val elapsed = (frameMillis - previous).coerceIn(0L, 100L)
                    phase = (phase + elapsed / motion.periodMillis) % 1f
                }
            }
        }
    }

    val description = when (state) {
        AetherWorkState.Thinking -> "Aether is thinking"
        AetherWorkState.Streaming -> "Aether is writing"
        AetherWorkState.ToolExecuting -> "Aether is running a tool"
        AetherWorkState.Waiting -> "Aether is waiting for a model"
        AetherWorkState.Stalled -> "Aether is waiting, no activity recently"
    }

    Canvas(
        modifier = modifier
            .size(width = width, height = height)
            .semantics { contentDescription = description },
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radiusX = size.width * 0.40f
        val radiusY = size.height * 0.34f
        val baseAngle = phase * 2f * PI.toFloat()
        val brightness = motion.brightness

        // Orbit ring; in Waiting state two arcs counter-rotate against
        // the embers, signalling "waiting on something external".
        if (motion.counterArcs && !reduceMotion) {
            repeat(2) { arcIndex ->
                drawArc(
                    color = ringColor.copy(alpha = motion.ringAlpha + 0.18f),
                    startAngle = -phase * 360f + arcIndex * 180f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(center.x - radiusX, center.y - radiusY),
                    size = Size(radiusX * 2f, radiusY * 2f),
                    style = Stroke(width = 1.4f),
                )
            }
        } else {
            drawOval(
                color = ringColor.copy(alpha = motion.ringAlpha),
                topLeft = Offset(center.x - radiusX, center.y - radiusY),
                size = Size(radiusX * 2f, radiusY * 2f),
                style = Stroke(width = 1f),
            )
        }

        // Breathing core: alpha swells twice per orbit, scaled by the
        // state's brightness so a stall visibly dims.
        val corePulse = (0.72f + 0.28f * (0.5f + 0.5f * sin(baseAngle * 2f))) * brightness
        val coreRadius = size.height * 0.14f * (0.9f + 0.18f * corePulse)
        drawCircle(
            color = coreColor.copy(alpha = 0.16f * corePulse),
            radius = coreRadius * 2.4f,
            center = center,
        )
        drawCircle(
            color = coreColor.copy(alpha = corePulse.coerceIn(0f, 1f)),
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
            val particleAlpha = (0.38f + 0.62f * (depth * 0.5f + 0.5f)) * brightness
            drawCircle(
                color = particleColor.copy(alpha = 0.18f * particleAlpha),
                radius = particleRadius * 2.1f,
                center = position,
            )
            drawCircle(
                color = particleColor.copy(alpha = particleAlpha.coerceIn(0f, 1f)),
                radius = particleRadius,
                center = position,
            )
        }
    }
}
