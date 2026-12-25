package com.genui.learn.feature.overlay

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class CropDragMode {
    NEW,
    MOVE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
}

@Composable
internal fun RegionSelectionOverlay(
    frame: Bitmap,
    isProtectedBlank: Boolean,
    onConfirm: (Bitmap, Boolean) -> Unit, // (cropped, continueNextShot)
    onCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val cornerHitPx = with(density) { 26.dp.toPx() }
    val edgeHitPx = with(density) { 18.dp.toPx() }
    val minBoxPx = with(density) { 36.dp.toPx() }
    val barGapPx = with(density) { 12.dp.toPx() }
    val edgeMarginPx = with(density) { 14.dp.toPx() }
    val topSafePx = WindowInsets.statusBars.getTop(density).toFloat() + with(density) { 10.dp.toPx() }
    val bottomSafePx = WindowInsets.navigationBars.getBottom(density).toFloat() + with(density) { 18.dp.toPx() }

    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    var selRect by remember { mutableStateOf<Rect?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var dragMode by remember { mutableStateOf(CropDragMode.NEW) }
    var newDragOrigin by remember { mutableStateOf(Offset.Zero) }

    val toolbarAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "capture_toolbar_alpha",
    )

    fun detectHitMode(offset: Offset, rect: Rect?): CropDragMode {
        if (rect == null) return CropDragMode.NEW
        val nearL = abs(offset.x - rect.left) <= cornerHitPx
        val nearR = abs(offset.x - rect.right) <= cornerHitPx
        val nearT = abs(offset.y - rect.top) <= cornerHitPx
        val nearB = abs(offset.y - rect.bottom) <= cornerHitPx

        if (nearL && nearT) return CropDragMode.TOP_LEFT
        if (nearR && nearT) return CropDragMode.TOP_RIGHT
        if (nearL && nearB) return CropDragMode.BOTTOM_LEFT
        if (nearR && nearB) return CropDragMode.BOTTOM_RIGHT

        val inY = offset.y in (rect.top - edgeHitPx)..(rect.bottom + edgeHitPx)
        val inX = offset.x in (rect.left - edgeHitPx)..(rect.right + edgeHitPx)
        if (abs(offset.x - rect.left) <= edgeHitPx && inY) return CropDragMode.LEFT
        if (abs(offset.x - rect.right) <= edgeHitPx && inY) return CropDragMode.RIGHT
        if (abs(offset.y - rect.top) <= edgeHitPx && inX) return CropDragMode.TOP
        if (abs(offset.y - rect.bottom) <= edgeHitPx && inX) return CropDragMode.BOTTOM

        return if (rect.contains(offset)) CropDragMode.MOVE else CropDragMode.NEW
    }

    fun cropSelected(): Bitmap? {
        val rect = selRect ?: return null
        if (viewSize.width <= 0 || viewSize.height <= 0) return null
        val sx = frame.width.toFloat() / viewSize.width.toFloat()
        val sy = frame.height.toFloat() / viewSize.height.toFloat()
        val x = (rect.left * sx).toInt().coerceIn(0, frame.width - 1)
        val y = (rect.top * sy).toInt().coerceIn(0, frame.height - 1)
        val w = (rect.width * sx).toInt().coerceIn(1, frame.width - x)
        val h = (rect.height * sy).toInt().coerceIn(1, frame.height - y)
        val cropped = Bitmap.createBitmap(frame, x, y, w, h)
        // Android returns the exact same Bitmap instance when cropping (0, 0, width, height).
        // Always copy so dismissRegionSelector() recycling `frame` never races async JPEG save.
        return if (cropped === frame) {
            cropped.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            cropped
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewSize = it },
    ) {
        Image(
            bitmap = frame.asImageBitmap(),
            contentDescription = "截屏画布",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            val mode = detectHitMode(offset, selRect)
                            dragMode = mode
                            if (mode == CropDragMode.NEW) {
                                newDragOrigin = offset
                                selRect = null
                            }
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val maxW = viewSize.width.toFloat().coerceAtLeast(1f)
                            val maxH = viewSize.height.toFloat().coerceAtLeast(1f)

                            when (dragMode) {
                                CropDragMode.NEW -> {
                                    val px = change.position.x.coerceIn(0f, maxW)
                                    val py = change.position.y.coerceIn(0f, maxH)
                                    val l = min(newDragOrigin.x, px)
                                    val t = min(newDragOrigin.y, py)
                                    val r = max(newDragOrigin.x, px)
                                    val b = max(newDragOrigin.y, py)
                                    selRect = if (r - l >= 16f && b - t >= 16f) Rect(l, t, r, b) else null
                                }
                                CropDragMode.MOVE -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val dx = dragAmount.x.coerceIn(-r.left, maxW - r.right)
                                    val dy = dragAmount.y.coerceIn(-r.top, maxH - r.bottom)
                                    selRect = r.translate(dx, dy)
                                }
                                CropDragMode.TOP_LEFT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nl = (r.left + dragAmount.x).coerceIn(0f, r.right - minBoxPx)
                                    val nt = (r.top + dragAmount.y).coerceIn(0f, r.bottom - minBoxPx)
                                    selRect = Rect(nl, nt, r.right, r.bottom)
                                }
                                CropDragMode.TOP_RIGHT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nr = (r.right + dragAmount.x).coerceIn(r.left + minBoxPx, maxW)
                                    val nt = (r.top + dragAmount.y).coerceIn(0f, r.bottom - minBoxPx)
                                    selRect = Rect(r.left, nt, nr, r.bottom)
                                }
                                CropDragMode.BOTTOM_LEFT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nl = (r.left + dragAmount.x).coerceIn(0f, r.right - minBoxPx)
                                    val nb = (r.bottom + dragAmount.y).coerceIn(r.top + minBoxPx, maxH)
                                    selRect = Rect(nl, r.top, r.right, nb)
                                }
                                CropDragMode.BOTTOM_RIGHT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nr = (r.right + dragAmount.x).coerceIn(r.left + minBoxPx, maxW)
                                    val nb = (r.bottom + dragAmount.y).coerceIn(r.top + minBoxPx, maxH)
                                    selRect = Rect(r.left, r.top, nr, nb)
                                }
                                CropDragMode.LEFT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nl = (r.left + dragAmount.x).coerceIn(0f, r.right - minBoxPx)
                                    selRect = Rect(nl, r.top, r.right, r.bottom)
                                }
                                CropDragMode.RIGHT -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nr = (r.right + dragAmount.x).coerceIn(r.left + minBoxPx, maxW)
                                    selRect = Rect(r.left, r.top, nr, r.bottom)
                                }
                                CropDragMode.TOP -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nt = (r.top + dragAmount.y).coerceIn(0f, r.bottom - minBoxPx)
                                    selRect = Rect(r.left, nt, r.right, r.bottom)
                                }
                                CropDragMode.BOTTOM -> {
                                    val r = selRect ?: return@detectDragGestures
                                    val nb = (r.bottom + dragAmount.y).coerceIn(r.top + minBoxPx, maxH)
                                    selRect = Rect(r.left, r.top, r.right, nb)
                                }
                            }
                        },
                    )
                },
        ) {
            val mask = Color.Black.copy(alpha = 0.52f)
            val rect = selRect
            if (rect == null) {
                drawRect(mask)
            } else {
                // Dim outside selection
                drawRect(mask, Offset.Zero, Size(size.width, rect.top))
                drawRect(mask, Offset(0f, rect.bottom), Size(size.width, size.height - rect.bottom))
                drawRect(mask, Offset(0f, rect.top), Size(rect.left, rect.height))
                drawRect(mask, Offset(rect.right, rect.top), Size(size.width - rect.right, rect.height))

                // Crisp selection hairline
                drawRect(
                    color = Color.White.copy(alpha = 0.90f),
                    topLeft = rect.topLeft,
                    size = rect.size,
                    style = Stroke(width = 1.5.dp.toPx()),
                )

                // L-shaped corner brackets
                val arm = min(18.dp.toPx(), min(rect.width, rect.height) * 0.35f)
                val strokeW = 3.2.dp.toPx()
                val c = Color.White
                drawLine(c, Offset(rect.left, rect.top), Offset(rect.left + arm, rect.top), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.left, rect.top), Offset(rect.left, rect.top + arm), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.right, rect.top), Offset(rect.right - arm, rect.top), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.right, rect.top), Offset(rect.right, rect.top + arm), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.left, rect.bottom), Offset(rect.left + arm, rect.bottom), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.left, rect.bottom), Offset(rect.left, rect.bottom - arm), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.right, rect.bottom), Offset(rect.right - arm, rect.bottom), strokeW, StrokeCap.Round)
                drawLine(c, Offset(rect.right, rect.bottom), Offset(rect.right, rect.bottom - arm), strokeW, StrokeCap.Round)

                // Subtle edge midpoint handles (cue that edges are draggable)
                val edgeBar = min(14.dp.toPx(), min(rect.width, rect.height) * 0.22f)
                if (edgeBar >= 6.dp.toPx()) {
                    val midX = (rect.left + rect.right) * 0.5f
                    val midY = (rect.top + rect.bottom) * 0.5f
                    val edgeW = 2.6.dp.toPx()
                    drawLine(c, Offset(midX - edgeBar * 0.5f, rect.top), Offset(midX + edgeBar * 0.5f, rect.top), edgeW, StrokeCap.Round)
                    drawLine(c, Offset(midX - edgeBar * 0.5f, rect.bottom), Offset(midX + edgeBar * 0.5f, rect.bottom), edgeW, StrokeCap.Round)
                    drawLine(c, Offset(rect.left, midY - edgeBar * 0.5f), Offset(rect.left, midY + edgeBar * 0.5f), edgeW, StrokeCap.Round)
                    drawLine(c, Offset(rect.right, midY - edgeBar * 0.5f), Offset(rect.right, midY + edgeBar * 0.5f), edgeW, StrokeCap.Round)
                }
            }
        }

        // Subtle top hint only when protected or before first drag
        if (isProtectedBlank || (selRect == null && !isDragging)) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 14.dp)
                    .clip(CircleShape)
                    .background(Color(0xD917161A))
                    .border(0.75.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (isProtectedBlank) "当前界面受系统保护，无法截取" else "拖动框选",
                    color = if (isProtectedBlank) Color(0xFFFFB4A9) else Color.White.copy(alpha = 0.84f),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        val activeRect = selRect
        if (activeRect != null && !isProtectedBlank) {
            // Smart-anchored pure-icon floating pill right next to the selection box
            val bw = if (barSize.width > 0) barSize.width.toFloat() else with(density) { 152.dp.toPx() }
            val bh = if (barSize.height > 0) barSize.height.toFloat() else with(density) { 52.dp.toPx() }
            val vw = viewSize.width.toFloat().coerceAtLeast(bw + edgeMarginPx * 2f)
            val vh = viewSize.height.toFloat().coerceAtLeast(bh + bottomSafePx + topSafePx)

            val barX = (activeRect.right - bw).coerceIn(edgeMarginPx, (vw - bw - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            val belowY = activeRect.bottom + barGapPx
            val aboveY = activeRect.top - barGapPx - bh
            val barY = when {
                belowY + bh <= vh - bottomSafePx -> belowY
                aboveY >= topSafePx -> aboveY
                else -> (vh - bottomSafePx - bh).coerceAtLeast(topSafePx)
            }

            Row(
                modifier = Modifier
                    .offset { IntOffset(barX.roundToInt(), barY.roundToInt()) }
                    .onSizeChanged { barSize = it }
                    .alpha(toolbarAlpha)
                    .clip(CircleShape)
                    .background(Color(0xEB17161A))
                    .border(0.75.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptureCircleIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "取消",
                    containerColor = Color.White.copy(alpha = 0.08f),
                    iconTint = Color.White.copy(alpha = 0.90f),
                    enabled = !isDragging,
                    onClick = onCancel,
                )
                CaptureCircleIconButton(
                    icon = Icons.Rounded.AddPhotoAlternate,
                    contentDescription = "继续截取",
                    containerColor = Color.White.copy(alpha = 0.08f),
                    iconTint = Color.White.copy(alpha = 0.92f),
                    enabled = !isDragging,
                    onClick = { cropSelected()?.let { onConfirm(it, true) } },
                )
                CaptureCircleIconButton(
                    icon = Icons.Rounded.Check,
                    contentDescription = "确认提问",
                    containerColor = Color(0xFFF3EFE7),
                    iconTint = Color(0xFF17161A),
                    enabled = !isDragging,
                    onClick = { cropSelected()?.let { onConfirm(it, false) } },
                )
            }
        } else {
            // Initial state (no selection yet): ultra-minimal 2-icon pill at bottom center (Cancel | Full Screen)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
                    .alpha(toolbarAlpha)
                    .clip(CircleShape)
                    .background(Color(0xEB17161A))
                    .border(0.75.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptureCircleIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "取消",
                    containerColor = Color.White.copy(alpha = 0.08f),
                    iconTint = Color.White.copy(alpha = 0.90f),
                    enabled = !isDragging,
                    onClick = onCancel,
                )
                if (!isProtectedBlank && viewSize.width > 0 && viewSize.height > 0) {
                    CaptureCircleIconButton(
                        icon = Icons.Rounded.CropFree,
                        contentDescription = "全屏框选",
                        containerColor = Color.White.copy(alpha = 0.08f),
                        iconTint = Color.White.copy(alpha = 0.92f),
                        enabled = !isDragging,
                        onClick = {
                            val pad = with(density) { 4.dp.toPx() }
                            selRect = Rect(
                                left = pad,
                                top = pad,
                                right = (viewSize.width - pad).coerceAtLeast(pad + minBoxPx),
                                bottom = (viewSize.height - pad).coerceAtLeast(pad + minBoxPx),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    containerColor: Color,
    iconTint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
    }
}
