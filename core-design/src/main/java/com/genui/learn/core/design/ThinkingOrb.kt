package com.genui.learn.core.design

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Monochrome 3D dotted thought-orb indicators inspired by libraries.dev/orbs (thinking-orbs, MIT).
 * Rendered on a plain 2D Compose Canvas with true 3D rotation, perspective projection, z-sorting,
 * and depth-based ink shading that automatically matches Ivory Tide light/dark paper palettes.
 */
enum class OrbState(val label: String) {
    /** Particles orbiting along three tilted 3D rings — ideal for general "thinking" wait states. */
    WORKING("正在思考"),

    /** Three latitude bands that twist and click back into alignment — ideal for active reasoning. */
    SOLVING("正在推演"),

    /** Three braided strands weaving around a 3D sphere — ideal for generating rich components. */
    WEAVING("正在生成"),
}

private const val MAX_DOTS = 48
private const val TWO_PI = (2.0 * PI).toFloat()

@Composable
fun ThinkingOrb(
    state: OrbState = OrbState.WORKING,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    color: Color = LocalLuminaPalette.current.textPrimary,
    speed: Float = 1f,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    // Representative static instant when Reduce Motion is enabled; otherwise live 120Hz frame clock.
    var timeSec by remember { mutableFloatStateOf(if (reducedMotion) 1.35f else 0f) }

    LaunchedEffect(reducedMotion, speed) {
        if (reducedMotion) {
            timeSec = 1.35f
            return@LaunchedEffect
        }
        var firstNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (firstNanos == 0L) firstNanos = frameNanos
                timeSec = ((frameNanos - firstNanos) * 1e-9f) * speed
            }
        }
    }

    // Pre-allocated scratch buffers for zero-allocation 120fps rendering
    val scratch = remember { OrbScratch() }

    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = state.label },
    ) {
        val w = this.size.width
        val h = this.size.height
        val minDim = minOf(w, h)
        if (minDim <= 0f) return@Canvas

        val cx = w * 0.5f
        val cy = h * 0.5f
        val sphereRadius = minDim * 0.39f
        // Purpose-tuned dot radius: crisp & legible at 18–22dp inline scale, balanced at 48–64dp
        val isInline = minDim <= 28.dp.toPx()
        val baseDotRadius = if (isInline) minDim * 0.058f else minDim * 0.042f

        val count = when (state) {
            OrbState.WORKING -> populateWorkingOrbits(scratch, timeSec, isInline)
            OrbState.SOLVING -> populateSolvingBands(scratch, timeSec, isInline)
            OrbState.WEAVING -> populateWeavingStrands(scratch, timeSec, isInline)
        }

        // Insertion sort indices by z ascending (back-to-front painter's order)
        for (i in 0 until count) scratch.order[i] = i
        for (i in 1 until count) {
            val key = scratch.order[i]
            val keyZ = scratch.z[key]
            var j = i - 1
            while (j >= 0 && scratch.z[scratch.order[j]] > keyZ) {
                scratch.order[j + 1] = scratch.order[j]
                j--
            }
            scratch.order[j + 1] = key
        }

        val camDist = 3.6f
        for (k in 0 until count) {
            val idx = scratch.order[k]
            val px = scratch.x[idx]
            val py = scratch.y[idx]
            val pz = scratch.z[idx]
            val accent = scratch.weight[idx]

            val persp = camDist / (camDist - pz)
            val sx = cx + px * sphereRadius * persp
            val sy = cy + py * sphereRadius * persp

            // Depth normalized in [0, 1] where 1 = closest to viewer
            val depth01 = ((pz + 1.05f) / 2.1f).coerceIn(0f, 1f)
            val alpha = ((0.16f + 0.80f * depth01 * depth01) * accent).coerceIn(0.08f, 0.96f)
            val dotR = baseDotRadius * (0.68f + 0.44f * depth01) * (0.85f + 0.20f * accent)

            drawCircle(
                color = color.copy(alpha = alpha),
                radius = dotR,
                center = Offset(sx, sy),
            )
        }
    }
}

private class OrbScratch {
    val x = FloatArray(MAX_DOTS)
    val y = FloatArray(MAX_DOTS)
    val z = FloatArray(MAX_DOTS)
    val weight = FloatArray(MAX_DOTS)
    val order = IntArray(MAX_DOTS)
}

/**
 * 3 tilted orbital rings with phase-modulated particle luminance and gentle global precession.
 */
private fun populateWorkingOrbits(s: OrbScratch, t: Float, isInline: Boolean): Int {
    val dotsPerRing = if (isInline) 9 else 14
    val tilts = floatArrayOf(0.46f, -0.92f, 1.30f)
    val yaws = floatArrayOf(0.0f, 2.094f, 4.188f)
    val speeds = floatArrayOf(1.65f, -1.42f, 1.88f)
    val globalYaw = t * 0.42f
    val cosGY = cos(globalYaw)
    val sinGY = sin(globalYaw)

    var n = 0
    for (r in 0 until 3) {
        val tilt = tilts[r]
        val yaw = yaws[r]
        val cosT = cos(tilt)
        val sinT = sin(tilt)
        val cosY = cos(yaw)
        val sinY = sin(yaw)
        val phaseOffset = t * speeds[r]

        for (i in 0 until dotsPerRing) {
            val u = i.toFloat() / dotsPerRing
            val angle = u * TWO_PI + phaseOffset
            val lx = cos(angle)
            val lz = sin(angle)

            // Tilt around X
            val ty = -lz * sinT
            val tz1 = lz * cosT

            // Rotate ring azimuth around Y
            val rx = lx * cosY + tz1 * sinY
            val rz = -lx * sinY + tz1 * cosY

            // Global slow precession around Y
            s.x[n] = rx * cosGY + rz * sinGY
            s.y[n] = ty
            s.z[n] = -rx * sinGY + rz * cosGY
            // Subtle traveling highlight wave along each orbit
            s.weight[n] = 0.72f + 0.32f * (0.5f + 0.5f * sin(angle - phaseOffset * 1.4f))
            n++
        }
    }
    return n
}

/**
 * 3 latitude bands that twist in opposing directions and click back into meridian alignment.
 */
private fun populateSolvingBands(s: OrbScratch, t: Float, isInline: Boolean): Int {
    val dotsPerBand = if (isInline) 9 else 12
    val bandYs = floatArrayOf(-0.54f, 0f, 0.54f)
    val bandDirs = floatArrayOf(1f, -1.25f, 0.85f)

    // 3.2-second solve cycle: smooth scramble -> brief hold -> crisp click-back solved -> brief calm
    val cycle = (t / 3.2f) % 1f
    val twistAmount = when {
        cycle < 0.38f -> easeInOutCubic(cycle / 0.38f)
        cycle < 0.50f -> 1f
        cycle < 0.82f -> 1f - easeInOutCubic((cycle - 0.50f) / 0.32f)
        else -> 0f
    }

    val globalYaw = t * 0.58f
    val viewTiltX = 0.38f
    val cosTX = cos(viewTiltX)
    val sinTX = sin(viewTiltX)

    var n = 0
    for (b in 0 until 3) {
        val by = bandYs[b]
        val br = sqrt((1f - by * by).coerceAtLeast(0.05f))
        val bandTwist = twistAmount * bandDirs[b] * 1.45f

        for (i in 0 until dotsPerBand) {
            val angle = (i.toFloat() / dotsPerBand) * TWO_PI + globalYaw + bandTwist
            val px = br * cos(angle)
            val pz = br * sin(angle)

            // Tilt sphere toward viewer around X
            val ry = by * cosTX - pz * sinTX
            val rz = by * sinTX + pz * cosTX

            s.x[n] = px
            s.y[n] = ry
            s.z[n] = rz
            // Slight brightness pulse right as bands lock back into alignment
            val alignedBoost = if (cycle >= 0.80f) 1.06f else 0.96f
            s.weight[n] = alignedBoost
            n++
        }
    }
    return n
}

/**
 * 3 braided sinusoidal strands weaving smoothly around a 3D sphere.
 */
private fun populateWeavingStrands(s: OrbScratch, t: Float, isInline: Boolean): Int {
    val dotsPerStrand = if (isInline) 10 else 14
    val globalYaw = t * 0.72f
    val cosGY = cos(globalYaw)
    val sinGY = sin(globalYaw)
    val viewTiltX = 0.32f
    val cosTX = cos(viewTiltX)
    val sinTX = sin(viewTiltX)

    var n = 0
    for (strand in 0 until 3) {
        val strandPhase = strand * (TWO_PI / 3f)
        for (i in 0 until dotsPerStrand) {
            val u = i.toFloat() / dotsPerStrand
            val lon = u * TWO_PI + t * 0.45f
            val lat = 0.56f * sin(2f * lon + strandPhase - t * 1.5f)
            val cosLat = cos(lat)

            val x0 = cosLat * cos(lon)
            val y0 = sin(lat)
            val z0 = cosLat * sin(lon)

            // Global Y rotation
            val x1 = x0 * cosGY + z0 * sinGY
            val z1 = -x0 * sinGY + z0 * cosGY

            // Slight X tilt
            s.x[n] = x1
            s.y[n] = y0 * cosTX - z1 * sinTX
            s.z[n] = y0 * sinTX + z1 * cosTX
            s.weight[n] = 0.88f + 0.14f * cos(2f * lon + strandPhase)
            n++
        }
    }
    return n
}

private fun easeInOutCubic(x: Float): Float {
    val c = x.coerceIn(0f, 1f)
    return if (c < 0.5f) 4f * c * c * c else 1f - (-2f * c + 2f).let { it * it * it } / 2f
}
