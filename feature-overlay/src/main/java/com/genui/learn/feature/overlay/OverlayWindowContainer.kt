package com.genui.learn.feature.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Native FrameLayout host for floating overlay panels.
 *
 * Real-time live-card resize architecture (ZERO preview box, ZERO edge jitter, ZERO fly-in):
 * 1. On drag start (beginResize):
 *    - OverlayStageView paints a 1-frame pixel-exact Bitmap snapshot of the panel.
 *    - Behind that cover, panelContainer expands to MATCH_PARENT x MATCH_PARENT at (0, 0)
 *      with PRIVATE_FLAG_NO_MOVE_ANIMATION, and the child ComposeView is placed at the exact
 *      same screen pixel via (leftMargin, topMargin, width, height).
 *    - Once rendered, the 1-frame cover clears.
 * 2. During ACTION_MOVE:
 *    - ZERO WindowManager.updateViewLayout() calls!
 *    - The ACTUAL panel ComposeView resizes live at 120fps via FrameLayout margins/size,
 *      mathematically pinning top+right edges (LEFT/BOTTOM_LEFT) or top+left edges (RIGHT/BOTTOM_RIGHT).
 * 3. On ACTION_UP (finishResize):
 *    - OverlayStageView paints a 1-frame pixel-exact snapshot at the final rect.
 *    - Behind that cover, panelContainer shrinks back to exact (finalX, finalY, finalW, finalH)
 *      with PRIVATE_FLAG_NO_MOVE_ANIMATION and child resets to MATCH_PARENT.
 *    - Once settled, the cover clears — zero jump, zero fly-in animation!
 */
@SuppressLint("RtlHardcoded")
internal class OverlayWindowContainer(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val minWidthPx: Int,
    private val maxWidthPx: Int,
    private val minHeightPx: Int,
    private val maxHeightPx: Int,
    var resizable: Boolean = true,
    private val getStageOrigin: () -> Pair<Int, Int> = { 0 to 0 },
    private val getUsableStageHeight: () -> Int = { context.resources.displayMetrics.heightPixels },
    private val onSizeChanged: (x: Int, y: Int, w: Int, h: Int) -> Unit = { _, _, _, _ -> },
    private val onResizingChanged: (Boolean) -> Unit = {},
    private val onShowSnapshotCover: (bitmap: Bitmap?, left: Float, top: Float, width: Float, height: Float) -> Unit = { _, _, _, _, _ -> },
    private val onClearSnapshotCover: () -> Unit = {},
    private val onOutsideTouch: () -> Unit = {},
) : FrameLayout(context) {

    private enum class ResizeMode { NONE, BOTTOM_LEFT, BOTTOM_RIGHT, BOTTOM, LEFT, RIGHT }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val cornerHitPx = (24f * density).roundToInt()
    private val edgeHitPx = (12f * density).roundToInt()
    private val headerGuardPx = (46f * density).roundToInt()

    private var candidateMode = ResizeMode.NONE
    private var activeMode = ResizeMode.NONE
    private var expandedForResize = false
    private var isCommittingFinish = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var startScreenX = 0
    private var startScreenY = 0
    private var startLeftInStage = 0
    private var startTopInStage = 0
    private var wmOffsetX = 0
    private var wmOffsetY = 0
    private var startW = 0
    private var startH = 0
    private var anchorRightInStage = 0

    private var liveLeftInStage = 0
    private var liveW = 0
    private var liveH = 0

    private var pendingExpandRunnable: Runnable? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch()
            return false
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!resizable || isCommittingFinish) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                candidateMode = detectResizeMode(ev.x, ev.y)
                activeMode = ResizeMode.NONE
                if (candidateMode != ResizeMode.NONE) {
                    val screenW = resources.displayMetrics.widthPixels
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startW = if (width > 0) width else layoutParams.width
                    startH = if (height > 0) height else layoutParams.height
                    val loc = IntArray(2)
                    getLocationOnScreen(loc)
                    startScreenX = loc[0].coerceIn(0, (screenW - startW).coerceAtLeast(0))
                    startScreenY = loc[1]
                    startX = layoutParams.x.coerceIn(0, (screenW - startW).coerceAtLeast(0))
                    startY = layoutParams.y
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (candidateMode != ResizeMode.NONE) {
                    val dx = abs(ev.rawX - downRawX)
                    val dy = abs(ev.rawY - downRawY)
                    if (dx > touchSlop * 0.6f || dy > touchSlop * 0.6f) {
                        beginResize(candidateMode)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                candidateMode = ResizeMode.NONE
                if (activeMode != ResizeMode.NONE) {
                    finishResize()
                }
            }
        }
        return false
    }

    internal fun captureChildSnapshot(expectedW: Int = 0, expectedH: Int = 0): Bitmap? {
        val child = getChildAt(0) ?: return null
        val targetW = if (expectedW > 0) expectedW else child.width
        val targetH = if (expectedH > 0) expectedH else child.height
        if (targetW <= 0 || targetH <= 0) return null
        return runCatching {
            if (child.width != targetW || child.height != targetH) {
                child.measure(
                    MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
                )
                child.layout(0, 0, targetW, targetH)
            }
            val prevAlpha = child.alpha
            if (prevAlpha != 1f) child.alpha = 1f
            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            child.draw(canvas)
            if (prevAlpha != 1f) child.alpha = prevAlpha
            bmp
        }.getOrNull()
    }

    private fun applyChildBounds(left: Int, top: Int, w: Int, h: Int) {
        val child = getChildAt(0) ?: return
        val lp = (child.layoutParams as? LayoutParams) ?: LayoutParams(w, h)
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.width = w
        lp.height = h
        lp.leftMargin = left
        lp.topMargin = top
        child.layoutParams = lp
    }

    private fun resetChildToMatchParent() {
        val child = getChildAt(0) ?: return
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = 0
            topMargin = 0
        }
        child.layoutParams = lp
    }

    private fun beginResize(mode: ResizeMode) {
        activeMode = mode
        expandedForResize = false
        val (sx, sy) = getStageOrigin()
        startLeftInStage = (startScreenX - sx).coerceAtLeast(0)
        startTopInStage = (startScreenY - sy).coerceAtLeast(0)
        wmOffsetX = startLeftInStage - startX
        wmOffsetY = startTopInStage - startY
        anchorRightInStage = startLeftInStage + startW

        liveLeftInStage = startLeftInStage
        liveW = startW
        liveH = startH

        onResizingChanged(true)

        // Step 1: Cover the exact panel rect with a 1-frame pixel-identical snapshot on OverlayStageView
        val snap = captureChildSnapshot()
        onShowSnapshotCover(
            snap,
            startLeftInStage.toFloat(),
            startTopInStage.toFloat(),
            startW.toFloat(),
            startH.toFloat(),
        )

        // Step 2: On next vsync (snapshot is now on screen), expand container to MATCH_PARENT
        // behind the cover so all subsequent ACTION_MOVE resizes happen at 120fps with ZERO WMS IPC.
        pendingExpandRunnable?.let { removeCallbacks(it) }
        val runnable = Runnable {
            pendingExpandRunnable = null
            if (activeMode == ResizeMode.NONE) {
                onClearSnapshotCover()
                return@Runnable
            }
            applyChildBounds(liveLeftInStage, startTopInStage, liveW, liveH)
            layoutParams.gravity = Gravity.TOP or Gravity.LEFT
            layoutParams.x = 0
            layoutParams.y = 0
            layoutParams.width = WindowManager.LayoutParams.MATCH_PARENT
            layoutParams.height = WindowManager.LayoutParams.MATCH_PARENT
            layoutParams.disableMoveAnimation()
            runCatching { windowManager.updateViewLayout(this, layoutParams) }
            expandedForResize = true

            // Step 3: Wait 1 frame for ComposeView to draw at exact margins, then clear cover
            postOnAnimation {
                if (activeMode != ResizeMode.NONE) {
                    onClearSnapshotCover()
                }
            }
        }
        pendingExpandRunnable = runnable
        postOnAnimation(runnable)
    }

    private fun finishResize() {
        pendingExpandRunnable?.let { removeCallbacks(it) }
        pendingExpandRunnable = null

        val screenW = resources.displayMetrics.widthPixels
        val finalX = (liveLeftInStage - wmOffsetX).coerceIn(0, (screenW - liveW).coerceAtLeast(0))
        val finalY = startY
        val finalW = liveW
        val finalH = liveH

        val wasExpanded = expandedForResize
        expandedForResize = false
        activeMode = ResizeMode.NONE
        candidateMode = ResizeMode.NONE

        onResizingChanged(false)
        onSizeChanged(finalX, finalY, finalW, finalH)

        if (wasExpanded) {
            isCommittingFinish = true
            // Step 1: Cover the exact final panel rect with a pixel-identical snapshot
            val snap = captureChildSnapshot()
            onShowSnapshotCover(
                snap,
                liveLeftInStage.toFloat(),
                startTopInStage.toFloat(),
                finalW.toFloat(),
                finalH.toFloat(),
            )

            // Step 2: Behind the opaque snapshot cover, shrink panelContainer back to compact bounds
            // with PRIVATE_FLAG_NO_MOVE_ANIMATION so Android WMS plays ZERO fly-in animation.
            postOnAnimation {
                resetChildToMatchParent()
                layoutParams.gravity = Gravity.TOP or Gravity.LEFT
                layoutParams.x = finalX
                layoutParams.y = finalY
                layoutParams.width = finalW
                layoutParams.height = finalH
                layoutParams.disableMoveAnimation()
                runCatching { windowManager.updateViewLayout(this, layoutParams) }

                // Step 3: Wait 2 frames for compact window to settle at exact pixels, then clear cover
                postOnAnimation {
                    postOnAnimation {
                        isCommittingFinish = false
                        onClearSnapshotCover()
                    }
                }
            }
        } else {
            // Drag ended before expand even ran — just clear snapshot and commit if changed
            val changed = finalX != layoutParams.x ||
                finalY != layoutParams.y ||
                finalW != layoutParams.width ||
                finalH != layoutParams.height
            if (changed) {
                layoutParams.gravity = Gravity.TOP or Gravity.LEFT
                layoutParams.x = finalX
                layoutParams.y = finalY
                layoutParams.width = finalW
                layoutParams.height = finalH
                layoutParams.disableMoveAnimation()
                runCatching { windowManager.updateViewLayout(this, layoutParams) }
            }
            postOnAnimation {
                onClearSnapshotCover()
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (activeMode == ResizeMode.NONE) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).roundToInt()
                val dy = (event.rawY - downRawY).roundToInt()
                val screenW = resources.displayMetrics.widthPixels
                val usableStageH = getUsableStageHeight()
                val effectiveMaxH = minOf(maxHeightPx, (usableStageH - startTopInStage).coerceAtLeast(minHeightPx))

                var newW = startW
                var newH = startH
                var newLeftInStage = startLeftInStage

                when (activeMode) {
                    ResizeMode.BOTTOM_RIGHT -> {
                        val effectiveMaxW = minOf(maxWidthPx, (screenW - startScreenX).coerceAtLeast(minWidthPx))
                        newW = (startW + dx).coerceIn(minWidthPx, effectiveMaxW)
                        newH = (startH + dy).coerceIn(minHeightPx, effectiveMaxH)
                        newLeftInStage = startLeftInStage
                    }
                    ResizeMode.BOTTOM_LEFT -> {
                        val effectiveMaxW = minOf(maxWidthPx, anchorRightInStage.coerceAtLeast(minWidthPx))
                        newW = (startW - dx).coerceIn(minWidthPx, effectiveMaxW)
                        newH = (startH + dy).coerceIn(minHeightPx, effectiveMaxH)
                        newLeftInStage = (anchorRightInStage - newW).coerceAtLeast(0)
                    }
                    ResizeMode.BOTTOM -> {
                        newH = (startH + dy).coerceIn(minHeightPx, effectiveMaxH)
                    }
                    ResizeMode.RIGHT -> {
                        val effectiveMaxW = minOf(maxWidthPx, (screenW - startScreenX).coerceAtLeast(minWidthPx))
                        newW = (startW + dx).coerceIn(minWidthPx, effectiveMaxW)
                        newLeftInStage = startLeftInStage
                    }
                    ResizeMode.LEFT -> {
                        val effectiveMaxW = minOf(maxWidthPx, anchorRightInStage.coerceAtLeast(minWidthPx))
                        newW = (startW - dx).coerceIn(minWidthPx, effectiveMaxW)
                        newLeftInStage = (anchorRightInStage - newW).coerceAtLeast(0)
                    }
                    ResizeMode.NONE -> Unit
                }

                if (newW != liveW || newH != liveH || newLeftInStage != liveLeftInStage) {
                    liveW = newW
                    liveH = newH
                    liveLeftInStage = newLeftInStage
                    if (expandedForResize) {
                        applyChildBounds(liveLeftInStage, startTopInStage, liveW, liveH)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                finishResize()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectResizeMode(x: Float, y: Float): ResizeMode {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return ResizeMode.NONE
        val nearBottom = y >= h - cornerHitPx
        val nearLeftCorner = x <= cornerHitPx
        val nearRightCorner = x >= w - cornerHitPx

        if (nearBottom && nearLeftCorner) return ResizeMode.BOTTOM_LEFT
        if (nearBottom && nearRightCorner) return ResizeMode.BOTTOM_RIGHT
        if (y >= h - edgeHitPx) return ResizeMode.BOTTOM
        if (y > headerGuardPx && x <= edgeHitPx) return ResizeMode.LEFT
        if (y > headerGuardPx && x >= w - edgeHitPx) return ResizeMode.RIGHT
        return ResizeMode.NONE
    }
}

/**
 * Disables both enter/exit animations and Android WMS move/resize animations
 * (PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040) so window layout updates never fly in or slide.
 */
internal fun WindowManager.LayoutParams.disableMoveAnimation() {
    windowAnimations = 0
    runCatching {
        val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
        field.setInt(this, field.getInt(this) or 0x00000040)
    }
}
