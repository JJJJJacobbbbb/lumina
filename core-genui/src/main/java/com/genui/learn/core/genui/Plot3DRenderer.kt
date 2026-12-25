package com.genui.learn.core.genui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.genui.learn.core.design.LocalDrawerGestureLock
import com.genui.learn.core.design.LuminaPalette
import com.genui.learn.core.design.MathRichText
import com.genui.learn.core.design.drawMathCanvasText
import kotlin.math.*

private data class Vec3(val x: Float, val y: Float, val z: Float)

private data class ProjectedPoint(
    val x: Float,
    val y: Float,
    val depth: Float, // Larger = farther from camera
)

private sealed interface Primitive3D {
    val depth: Float

    data class Segment(
        val p1: ProjectedPoint,
        val p2: ProjectedPoint,
        val color: Color,
        val strokeWidth: Float,
        override val depth: Float,
        val arrowHead: Boolean = false,
    ) : Primitive3D

    data class Dot(
        val p: ProjectedPoint,
        val color: Color,
        val radius: Float,
        override val depth: Float,
    ) : Primitive3D
}

@Composable
internal fun RenderPlot3DNode(
    node: GenUiNode,
    spec: GenUiSpec,
    scopeKey: String,
    env: Map<String, ExprValue>,
    stateStore: GenUiStateStore,
    palette: LuminaPalette,
) {
    val drawerLock = LocalDrawerGestureLock.current
    val defaultYaw = node.yaw?.toFloat() ?: 38f
    val defaultPitch = (node.pitch?.toFloat() ?: 24f).coerceIn(-90f, 90f)
    val defaultZoom = (node.zoom?.toFloat() ?: 1.0f).coerceIn(0.45f, 3.0f)

    var localYaw by remember(scopeKey, node) { mutableFloatStateOf(defaultYaw) }
    var localPitch by remember(scopeKey, node) { mutableFloatStateOf(defaultPitch) }
    var localZoom by remember(scopeKey, node) { mutableFloatStateOf(defaultZoom) }

    val activeYaw = node.bindYaw?.let { env[it]?.asDouble()?.toFloat() } ?: localYaw
    val activePitch = (node.bindPitch?.let { env[it]?.asDouble()?.toFloat() } ?: localPitch).coerceIn(-90f, 90f)
    val activeZoom = (node.bindZoom?.let { env[it]?.asDouble()?.toFloat() } ?: localZoom).coerceIn(0.45f, 3.0f)

    val currentYaw by rememberUpdatedState(activeYaw)
    val currentPitch by rememberUpdatedState(activePitch)
    val currentZoom by rememberUpdatedState(activeZoom)

    fun updateCamera(newYaw: Float, newPitch: Float, newZoom: Float) {
        val wrappedYaw = ((newYaw % 360f) + 360f) % 360f
        val clampedPitch = newPitch.coerceIn(-90f, 90f)
        val clampedZoom = newZoom.coerceIn(0.45f, 3.0f)

        val yawKey = node.bindYaw
        if (yawKey != null && yawKey in spec.state) {
            val def = spec.state[yawKey]
            val minY = def?.min?.toFloat()
            val maxY = def?.max?.toFloat()
            val v = if (minY != null && maxY != null) {
                if (minY < 0f && wrappedYaw > maxY) (wrappedYaw - 360f).coerceIn(minY, maxY)
                else wrappedYaw.coerceIn(minY, maxY)
            } else wrappedYaw
            stateStore.update(scopeKey, spec, yawKey, ExprValue.Num(v.toDouble()))
        } else {
            localYaw = wrappedYaw
        }

        val pitchKey = node.bindPitch
        if (pitchKey != null && pitchKey in spec.state) {
            val def = spec.state[pitchKey]
            val minP = def?.min?.toFloat() ?: -90f
            val maxP = def?.max?.toFloat() ?: 90f
            stateStore.update(scopeKey, spec, pitchKey, ExprValue.Num(clampedPitch.coerceIn(minP, maxP).toDouble()))
        } else {
            localPitch = clampedPitch
        }

        val zoomKey = node.bindZoom
        if (zoomKey != null && zoomKey in spec.state) {
            val def = spec.state[zoomKey]
            val minZ = def?.min?.toFloat() ?: 0.45f
            val maxZ = def?.max?.toFloat() ?: 3.0f
            stateStore.update(scopeKey, spec, zoomKey, ExprValue.Num(clampedZoom.coerceIn(minZ, maxZ).toDouble()))
        } else {
            localZoom = clampedZoom
        }
    }

    val evaluatedSeries = remember(node.series3d, env) {
        node.series3d.map { s ->
            val xs = evalArray(s.x, env)
            val ys = evalArray(s.y, env)
            val zs = evalArray(s.z, env)
            val n = minOf(xs.size, ys.size, zs.size)
            Triple(s, n, Triple(xs, ys, zs))
        }
    }

    val showGrid = remember(node.grid, node.showGrid, env) {
        evalOptionalBoolean(node.grid ?: node.showGrid, env, default = true)
    }
    val upAxis = node.upAxis?.lowercase() ?: "z"

    val heightDp = (node.height ?: 260).coerceIn(180, 420).dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!node.title.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MathRichText(
                    text = interpolateRaw(node.title, env),
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "重置视角",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = palette.textMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { updateCamera(defaultYaw, defaultPitch, defaultZoom) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        val labeledSeries = node.series3d.mapIndexedNotNull { idx, s ->
            s.label?.takeIf { it.isNotBlank() }?.let { Triple(idx, it, s.color) }
        }
        if (labeledSeries.isNotEmpty()) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                labeledSeries.take(5).forEach { (idx, label, colorSpec) ->
                    val c = resolvePlot3DColor(colorSpec, idx, palette)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(c),
                        )
                        MathRichText(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                            color = palette.textSecondary,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp)
                .clip(RoundedCornerShape(12.dp))
                .pointerInput(scopeKey, node.bindYaw, node.bindPitch, node.bindZoom) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var locked = false
                        var yieldedToScroll = false
                        var accX = 0f
                        var accY = 0f
                        var prevPinchDist = 0f
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (pressed.size >= 2) {
                                    yieldedToScroll = false
                                    if (!locked) {
                                        locked = true
                                        drawerLock?.acquire()
                                    }
                                    val p0 = pressed[0].position
                                    val p1 = pressed[1].position
                                    val dist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                    if (prevPinchDist > 10f && dist > 10f) {
                                        val factor = (dist / prevPinchDist).coerceIn(0.85f, 1.18f)
                                        updateCamera(currentYaw, currentPitch, currentZoom * factor)
                                    }
                                    prevPinchDist = dist
                                    pressed.forEach { if (it.positionChanged()) it.consume() }
                                } else {
                                    prevPinchDist = 0f
                                    if (yieldedToScroll) continue
                                    val c = pressed[0]
                                    if (c.isConsumed) {
                                        yieldedToScroll = true
                                        continue
                                    }
                                    val delta = c.position - c.previousPosition
                                    if (!locked) {
                                        accX += delta.x
                                        accY += delta.y
                                        val dist = hypot(accX.toDouble(), accY.toDouble()).toFloat()
                                        if (dist < touchSlop * 0.7f) continue
                                        // Fast pure-vertical flick yields to parent LazyColumn scrolling
                                        if (abs(delta.y) > 26f && abs(accX) < 8f && abs(accY) > abs(accX) * 3f) {
                                            yieldedToScroll = true
                                            continue
                                        }
                                        locked = true
                                        drawerLock?.acquire()
                                        updateCamera(
                                            newYaw = currentYaw + accX * 0.42f,
                                            newPitch = currentPitch + accY * 0.36f,
                                            newZoom = currentZoom,
                                        )
                                        c.consume()
                                    } else if (delta.x != 0f || delta.y != 0f) {
                                        updateCamera(
                                            newYaw = currentYaw + delta.x * 0.42f,
                                            newPitch = currentPitch + delta.y * 0.36f,
                                            newZoom = currentZoom,
                                        )
                                        c.consume()
                                    }
                                }
                            }
                        } finally {
                            if (locked) {
                                drawerLock?.release()
                            }
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 4f || h <= 4f) return@Canvas

                // 1. Compute bounds across all 3D series
                var xMin = Double.POSITIVE_INFINITY
                var xMax = Double.NEGATIVE_INFINITY
                var yMin = Double.POSITIVE_INFINITY
                var yMax = Double.NEGATIVE_INFINITY
                var zMin = Double.POSITIVE_INFINITY
                var zMax = Double.NEGATIVE_INFINITY

                for ((_, n, coords) in evaluatedSeries) {
                    val (xs, ys, zs) = coords
                    for (i in 0 until n) {
                        val vx = xs[i]; val vy = ys[i]; val vz = zs[i]
                        if (vx.isFinite() && vy.isFinite() && vz.isFinite()) {
                            if (vx < xMin) xMin = vx; if (vx > xMax) xMax = vx
                            if (vy < yMin) yMin = vy; if (vy > yMax) yMax = vy
                            if (vz < zMin) zMin = vz; if (vz > zMax) zMax = vz
                        }
                    }
                }

                if (!xMin.isFinite()) { xMin = -1.0; xMax = 1.0 }
                if (!yMin.isFinite()) { yMin = -1.0; yMax = 1.0 }
                if (!zMin.isFinite()) { zMin = -1.0; zMax = 1.0 }

                val effXMin = node.xAxis?.min ?: xMin
                val effXMax = node.xAxis?.max ?: xMax
                val effYMin = node.yAxis?.min ?: yMin
                val effYMax = node.yAxis?.max ?: yMax
                val effZMin = node.zAxis?.min ?: zMin
                val effZMax = node.zAxis?.max ?: zMax

                val rawXSpan = (effXMax - effXMin).takeIf { it > 1e-6 } ?: 2.0
                val rawYSpan = (effYMax - effYMin).takeIf { it > 1e-6 } ?: 2.0
                val rawZSpan = (effZMax - effZMin).takeIf { it > 1e-6 } ?: 2.0
                var xSpan = rawXSpan
                var ySpan = rawYSpan
                var zSpan = rawZSpan

                // Preserve isotropic scaling across all auto-bounded axes whenever the two largest spans
                // are within a geometric ratio (<= 12x), regardless of upAxis or how small the third span
                // becomes (so varying saddle curvature k smoothly flattens all the way from k=2 down to k=0
                // without any jump at k=0.2).
                val sortedSpans = listOf(rawXSpan, rawYSpan, rawZSpan).sorted()
                val midSpan = sortedSpans[1]
                val maxSpan = sortedSpans[2]
                if (midSpan > 1e-6 && maxSpan / midSpan <= 12.0) {
                    if (node.xAxis?.min == null && node.xAxis?.max == null) xSpan = maxSpan
                    if (node.yAxis?.min == null && node.yAxis?.max == null) ySpan = maxSpan
                    if (node.zAxis?.min == null && node.zAxis?.max == null) zSpan = maxSpan
                }

                val xMid = (effXMin + effXMax) * 0.5
                val yMid = (effYMin + effYMax) * 0.5
                val zMid = (effZMin + effZMax) * 0.5

                fun normPoint(wx: Double, wy: Double, wz: Double): Vec3 {
                    val nx = (((wx - xMid) / (xSpan * 0.5)) * 0.92).toFloat()
                    val ny = (((wy - yMid) / (ySpan * 0.5)) * 0.92).toFloat()
                    val nz = (((wz - zMid) / (zSpan * 0.5)) * 0.92).toFloat()
                    return Vec3(nx, ny, nz)
                }

                // 2. Orthographic projection (preserves exact parallel projections like helix -> sine wave)
                val yawRad = Math.toRadians(activeYaw.toDouble()).toFloat()
                val pitchRad = Math.toRadians(activePitch.toDouble()).toFloat()
                val cosY = cos(yawRad); val sinY = sin(yawRad)
                val cosP = cos(pitchRad); val sinP = sin(pitchRad)
                val baseScale = min(w, h) * 0.34f * activeZoom
                val cx = w * 0.5f
                val cy = h * 0.52f

                fun project(v: Vec3): ProjectedPoint {
                    // Convert world coordinates to camera-ready (rx right, ry up, rz depth)
                    val wx: Float
                    val wy: Float
                    val wz: Float
                    if (upAxis == "y") {
                        wx = v.x; wy = v.y; wz = v.z
                    } else {
                        // Z-up: map x -> right, y -> depth, z -> up
                        wx = v.x; wy = v.z; wz = v.y
                    }
                    // Yaw around vertical (wy) axis
                    val x1 = wx * cosY - wz * sinY
                    val z1 = wx * sinY + wz * cosY
                    // Pitch around horizontal (x1) axis
                    val y2 = wy * cosP - z1 * sinP
                    val z2 = wy * sinP + z1 * cosP

                    return ProjectedPoint(
                        x = cx + x1 * baseScale,
                        y = cy - y2 * baseScale,
                        depth = z2,
                    )
                }

                // 3. Floor reference grid
                if (showGrid) {
                    val gridColor = palette.hairline.copy(alpha = if (palette.isDark) 0.42f else 0.55f)
                    val steps = 6
                    for (i in 0..steps) {
                        val t = -1f + 2f * (i.toFloat() / steps)
                        val (a1, a2, b1, b2) = if (upAxis == "y") {
                            listOf(Vec3(t, -1f, -1f), Vec3(t, -1f, 1f), Vec3(-1f, -1f, t), Vec3(1f, -1f, t))
                        } else {
                            listOf(Vec3(t, -1f, -1f), Vec3(t, 1f, -1f), Vec3(-1f, t, -1f), Vec3(1f, t, -1f))
                        }
                        val pa1 = project(a1); val pa2 = project(a2)
                        val pb1 = project(b1); val pb2 = project(b2)
                        drawLine(gridColor, Offset(pa1.x, pa1.y), Offset(pa2.x, pa2.y), strokeWidth = 1f)
                        drawLine(gridColor, Offset(pb1.x, pb1.y), Offset(pb2.x, pb2.y), strokeWidth = 1f)
                    }
                }

                // 4. Coordinate axes
                val axisColor = palette.textMuted.copy(alpha = if (palette.isDark) 0.55f else 0.65f)
                val origin = project(Vec3(0f, 0f, 0f))
                val xEnd = project(Vec3(1.18f, 0f, 0f))
                val yEnd = project(Vec3(0f, 1.18f, 0f))
                val zEnd = project(Vec3(0f, 0f, 1.18f))

                val xNeg = project(Vec3(-1.05f, 0f, 0f))
                val yNeg = project(Vec3(0f, -1.05f, 0f))
                val zNeg = project(Vec3(0f, 0f, -1.05f))

                drawLine(axisColor.copy(alpha = axisColor.alpha * 0.5f), Offset(xNeg.x, xNeg.y), Offset(origin.x, origin.y), strokeWidth = 1.2f)
                drawLine(axisColor.copy(alpha = axisColor.alpha * 0.5f), Offset(yNeg.x, yNeg.y), Offset(origin.x, origin.y), strokeWidth = 1.2f)
                drawLine(axisColor.copy(alpha = axisColor.alpha * 0.5f), Offset(zNeg.x, zNeg.y), Offset(origin.x, origin.y), strokeWidth = 1.2f)

                drawLine(axisColor, Offset(origin.x, origin.y), Offset(xEnd.x, xEnd.y), strokeWidth = 1.6f, cap = StrokeCap.Round)
                drawLine(axisColor, Offset(origin.x, origin.y), Offset(yEnd.x, yEnd.y), strokeWidth = 1.6f, cap = StrokeCap.Round)
                drawLine(axisColor, Offset(origin.x, origin.y), Offset(zEnd.x, zEnd.y), strokeWidth = 1.6f, cap = StrokeCap.Round)

                val axisPaint = Paint().apply {
                    isAntiAlias = true
                    color = palette.textMuted.toArgb()
                    textSize = 11.sp.toPx()
                    textAlign = Paint.Align.CENTER
                }
                val xLab = node.xAxis?.label?.takeIf { it.isNotBlank() } ?: "x"
                val yLab = node.yAxis?.label?.takeIf { it.isNotBlank() } ?: "y"
                val zLab = node.zAxis?.label?.takeIf { it.isNotBlank() } ?: "z"
                fun drawAxisLabel(lbl: String, tip: ProjectedPoint) {
                    val dx = tip.x - origin.x
                    val dy = tip.y - origin.y
                    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
                    val off = 12f * density
                    drawMathCanvasText(
                        drawContext.canvas.nativeCanvas,
                        lbl,
                        tip.x + (dx / len) * off,
                        tip.y + (dy / len) * off + 3.5f * density,
                        axisPaint,
                    )
                }
                drawAxisLabel(xLab, xEnd)
                drawAxisLabel(yLab, yEnd)
                drawAxisLabel(zLab, zEnd)

                // 5. Collect depth-sorted 3D primitives
                val primitives = ArrayList<Primitive3D>(256)
                evaluatedSeries.forEachIndexed { sIdx, (sDef, n, coords) ->
                    if (n == 0) return@forEachIndexed
                    val (xs, ys, zs) = coords
                    val baseColor = resolvePlot3DColor(sDef.color, sIdx, palette)
                    val strokeW = (sDef.strokeWidth ?: 2.4f).coerceIn(1f, 6f) * density

                    when (sDef.kind.lowercase()) {
                        "scatter", "points" -> {
                            for (i in 0 until n) {
                                if (!xs[i].isFinite() || !ys[i].isFinite() || !zs[i].isFinite()) continue
                                val p = project(normPoint(xs[i], ys[i], zs[i]))
                                val r = (3.6f * density).coerceIn(2.5f, 8f)
                                primitives += Primitive3D.Dot(p, baseColor, r, p.depth)
                            }
                        }
                        "vector", "vectors", "arrow" -> {
                            for (i in 0 until n) {
                                if (!xs[i].isFinite() || !ys[i].isFinite() || !zs[i].isFinite()) continue
                                val tip = project(normPoint(xs[i], ys[i], zs[i]))
                                primitives += Primitive3D.Segment(
                                    p1 = origin,
                                    p2 = tip,
                                    color = baseColor,
                                    strokeWidth = strokeW,
                                    depth = (origin.depth + tip.depth) * 0.5f,
                                    arrowHead = true,
                                )
                            }
                        }
                        "surface", "mesh", "wireframe" -> {
                            val cols = (sDef.cols ?: sqrt(n.toDouble()).toInt()).coerceAtLeast(2)
                            val rows = (sDef.rows ?: (n / cols)).coerceAtLeast(2)
                            val gridPts = Array(rows) { r ->
                                Array(cols) { c ->
                                    val idx = r * cols + c
                                    if (idx < n && xs[idx].isFinite() && ys[idx].isFinite() && zs[idx].isFinite()) {
                                        project(normPoint(xs[idx], ys[idx], zs[idx]))
                                    } else null
                                }
                            }
                            val meshW = (strokeW * 0.62f).coerceAtLeast(1.1f)
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    val p = gridPts[r][c] ?: continue
                                    if (c + 1 < cols) {
                                        gridPts[r][c + 1]?.let { pRight ->
                                            primitives += Primitive3D.Segment(
                                                p1 = p,
                                                p2 = pRight,
                                                color = baseColor,
                                                strokeWidth = meshW,
                                                depth = (p.depth + pRight.depth) * 0.5f,
                                            )
                                        }
                                    }
                                    if (r + 1 < rows) {
                                        gridPts[r + 1][c]?.let { pDown ->
                                            primitives += Primitive3D.Segment(
                                                p1 = p,
                                                p2 = pDown,
                                                color = baseColor,
                                                strokeWidth = meshW,
                                                depth = (p.depth + pDown.depth) * 0.5f,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            // Default: smooth 3D curve (polyline)
                            var prev: ProjectedPoint? = null
                            for (i in 0 until n) {
                                if (!xs[i].isFinite() || !ys[i].isFinite() || !zs[i].isFinite()) {
                                    prev = null
                                    continue
                                }
                                val curr = project(normPoint(xs[i], ys[i], zs[i]))
                                prev?.let { p0 ->
                                    primitives += Primitive3D.Segment(
                                        p1 = p0,
                                        p2 = curr,
                                        color = baseColor,
                                        strokeWidth = strokeW,
                                        depth = (p0.depth + curr.depth) * 0.5f,
                                    )
                                }
                                prev = curr
                            }
                        }
                    }
                }

                // Painter's algorithm: draw farthest (largest depth) first
                primitives.sortByDescending { it.depth }
                for (prim in primitives) {
                    // Depth-based alpha cue: closer = crisp (1.0), farther = softly attenuated (0.36)
                    val depthFactor = ((1.5f - prim.depth) / 3.0f).coerceIn(0f, 1f)
                    val alpha = 0.36f + 0.64f * depthFactor
                    when (prim) {
                        is Primitive3D.Segment -> {
                            val c = prim.color.copy(alpha = alpha)
                            drawLine(
                                color = c,
                                start = Offset(prim.p1.x, prim.p1.y),
                                end = Offset(prim.p2.x, prim.p2.y),
                                strokeWidth = prim.strokeWidth * (0.82f + 0.28f * depthFactor),
                                cap = StrokeCap.Round,
                            )
                            if (prim.arrowHead) {
                                val dx = prim.p2.x - prim.p1.x
                                val dy = prim.p2.y - prim.p1.y
                                val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                if (len > 6f) {
                                    val ux = dx / len; val uy = dy / len
                                    val headLen = (9f * density).coerceAtMost(len * 0.35f)
                                    val angle = 0.48f
                                    val ca = cos(angle); val sa = sin(angle)
                                    val lx = prim.p2.x - headLen * (ux * ca - uy * sa)
                                    val ly = prim.p2.y - headLen * (uy * ca + ux * sa)
                                    val rx = prim.p2.x - headLen * (ux * ca + uy * sa)
                                    val ry = prim.p2.y - headLen * (uy * ca - ux * sa)
                                    drawLine(c, Offset(prim.p2.x, prim.p2.y), Offset(lx, ly), strokeWidth = prim.strokeWidth, cap = StrokeCap.Round)
                                    drawLine(c, Offset(prim.p2.x, prim.p2.y), Offset(rx, ry), strokeWidth = prim.strokeWidth, cap = StrokeCap.Round)
                                }
                            }
                        }
                        is Primitive3D.Dot -> {
                            drawCircle(
                                color = prim.color.copy(alpha = alpha),
                                radius = prim.radius,
                                center = Offset(prim.p.x, prim.p.y),
                            )
                        }
                    }
                }
            }

            // Floating reset button when title is absent and camera was adjusted
            if (node.title.isNullOrBlank() && (abs(activeYaw - defaultYaw) > 1f || abs(activePitch - defaultPitch) > 1f || abs(activeZoom - defaultZoom) > 0.05f)) {
                Text(
                    text = "重置视角",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = palette.textMuted,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.surfaceSubtle.copy(alpha = 0.85f))
                        .clickable { updateCamera(defaultYaw, defaultPitch, defaultZoom) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            // Compact orthographic view presets at bottom-left
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val presets = listOf(
                    Triple("正", 0f, 0f),
                    Triple("侧", 90f, 0f),
                    Triple("顶", 0f, 90f),
                )
                presets.forEach { (label, ty, tp) ->
                    val normYaw = ((activeYaw % 360f) + 360f) % 360f
                    val yawDiff = min(abs(normYaw - ty), 360f - abs(normYaw - ty))
                    val isSelected = yawDiff < 2.5f && abs(activePitch - tp) < 2.5f
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) palette.textPrimary else palette.textMuted.copy(alpha = 0.82f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isSelected) palette.surfaceSubtle.copy(alpha = 0.92f)
                                else palette.surfaceSubtle.copy(alpha = 0.55f),
                            )
                            .clickable { updateCamera(ty, tp, currentZoom) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            // Subtle interactive cue at bottom-right
            Text(
                text = "拖动旋转 · 双指缩放",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = palette.textMuted.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun resolvePlot3DColor(colorSpec: String?, index: Int, palette: LuminaPalette): Color = when (colorSpec?.lowercase()) {
    "primary", "accent", "blue" -> if (palette.isDark) Color(0xFF5B9CF6) else Color(0xFF2563EB)
    "warning", "amber", "orange" -> if (palette.isDark) Color(0xFFE88D4F) else Color(0xFFD97706)
    "positive", "green" -> if (palette.isDark) Color(0xFF5EC485) else Color(0xFF16A34A)
    "danger", "red" -> if (palette.isDark) Color(0xFFE57373) else Color(0xFFDC2626)
    "violet", "purple" -> if (palette.isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    "ink", "mono", "white" -> palette.textPrimary
    else -> {
        if (colorSpec != null && colorSpec.startsWith("#") && (colorSpec.length == 7 || colorSpec.length == 9)) {
            try {
                Color(android.graphics.Color.parseColor(colorSpec))
            } catch (_: Exception) {
                if (index == 0) palette.textPrimary else palette.chartSeries[index % palette.chartSeries.size]
            }
        } else {
            if (index == 0) palette.textPrimary else palette.chartSeries[index % palette.chartSeries.size]
        }
    }
}
