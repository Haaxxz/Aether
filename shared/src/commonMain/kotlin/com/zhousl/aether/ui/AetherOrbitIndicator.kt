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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
 * glowing core, each on its own orbital plane, with the whole system
 * slowly tumbling through all three axes (precession around X, Y and
 * Z at different rates) — a living cursor that sits at the bottom of
 * the current last line while the model works. Deliberately not the
 * generic three bouncing dots, and not a flat single-ellipse spin.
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
                    phase = (phase + elapsed / motion.periodMillis) % 20f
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
        val radiusY = size.height * 0.38f
        val baseAngle = phase * 2f * PI.toFloat()
        val brightness = motion.brightness

        // Multi-axis tumble: the whole orbital system precesses around
        // Y, X and Z at different rates (ratios chosen so all angles
        // complete whole turns when phase wraps at 20), so the planes
        // keep presenting new faces instead of spinning flat.
        val precessY = baseAngle * 0.35f
        val precessX = baseAngle * 0.20f
        val precessZ = baseAngle * 0.15f
        val cosY = cos(precessY); val sinY = sin(precessY)
        val cosX = cos(precessX); val sinX = sin(precessX)
        val cosZ = cos(precessZ); val sinZ = sin(precessZ)

        // Each ember orbits in its own plane (basis vectors u/v in 3D),
        // at its own rate — ember 2 counter-orbits. Rates complete
        // whole turns over the 20-turn phase wrap.
        // Plane tilts: 25deg about X, 65deg about X, 65deg about Y.
        val tiltA = 0.4363f; val tiltB = 1.1345f
        val planes = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, cos(tiltA), sin(tiltA)),
            floatArrayOf(1f, 0f, 0f, 0f, cos(tiltB), sin(tiltB)),
            floatArrayOf(cos(tiltB), 0f, -sin(tiltB), 0f, 1f, 0f),
        )
        val rates = floatArrayOf(1f, -0.85f, 1.15f)
        val offsets = floatArrayOf(0f, 2.0944f, 4.1888f)

        // Project a point on ember [index]'s orbit at angle [theta]
        // through the tumble rotations. Returns screen offset plus
        // depth (z toward viewer, -1..1) for size/alpha/ordering.
        fun project(index: Int, theta: Float): Triple<Float, Float, Float> {
            val plane = planes[index]
            val c = cos(theta); val sn = sin(theta)
            var x = c * plane[0] + sn * plane[3]
            var y = c * plane[1] + sn * plane[4]
            var z = c * plane[2] + sn * plane[5]
            // Rotate about Y, then X, then Z.
            var t = x * cosY + z * sinY; z = -x * sinY + z * cosY; x = t
            t = y * cosX - z * sinX; z = y * sinX + z * cosX; y = t
            t = x * cosZ - y * sinZ; y = x * sinZ + y * cosZ; x = t
            return Triple(center.x + x * radiusX, center.y + y * radiusY, z)
        }

        fun ringPath(index: Int, fromTheta: Float, sweepTheta: Float): Path {
            val path = Path()
            val steps = 40
            for (step in 0..steps) {
                val (px, py, _) = project(index, fromTheta + sweepTheta * step / steps)
                if (step == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            return path
        }

        // Faint ring for each orbital plane, so the three planes read
        // as a small gyroscope around the core.
        repeat(3) { index ->
            drawPath(
                path = ringPath(index, 0f, 2f * PI.toFloat()),
                color = ringColor.copy(alpha = motion.ringAlpha * 0.75f),
                style = Stroke(width = 1f),
            )
        }

        // Waiting: two brighter arcs counter-rotate on the first ring
        // against the embers, signalling "waiting on something
        // external".
        if (motion.counterArcs && !reduceMotion) {
            repeat(2) { arcIndex ->
                drawPath(
                    path = ringPath(
                        0,
                        -baseAngle + arcIndex * PI.toFloat(),
                        1.2217f, // 70 degrees
                    ),
                    color = ringColor.copy(alpha = motion.ringAlpha + 0.18f),
                    style = Stroke(width = 1.4f),
                )
            }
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

        // Three embers on their own planes. Depth drives size and
        // alpha so each swells toward the viewer and dims behind the
        // core; far embers draw first.
        val embers = (0..2).map { index ->
            val theta = baseAngle * rates[index] + offsets[index]
            project(index, theta)
        }.sortedBy { it.third }
        for ((px, py, depth) in embers) {
            val facing = depth * 0.5f + 0.5f
            val particleRadius = size.height * (0.065f + 0.055f * facing)
            val particleAlpha = (0.32f + 0.68f * facing) * brightness
            val position = Offset(px, py)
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
