package com.genui.learn.feature.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.PathInterpolator

/**
 * Full-screen non-touchable native Canvas stage (MATCH_PARENT x MATCH_PARENT).
 *
 * True single-segment shared-element morph (v1.6.1):
 * - Uses linear time [rawProgress] (0..1) for smooth continuous crossfades & final-frame handoff
 *   (t >= 0.96f), and balanced ease-out [PathInterpolator(0.25f, 0.80f, 0.25f, 1.0f)] ONLY for
 *   geometry — eliminating early pop-in behind the moving card and eliminating two-segment feel.
 * - Scales the real panel snapshot uniformly with [currentRect] inside a rounded clip so the
 *   entire card + content expands/collapses as ONE cohesive physical object.
 */
internal class OverlayStageView(
    context: Context,
    private val onStageActiveChanged: (Boolean) -> Unit = {},
) : View(context) {

    private val density = resources.displayMetrics.density
    private val geomInterpolator = PathInterpolator(0.25f, 0.80f, 0.25f, 1.0f)
    private val argbEvaluator = ArgbEvaluator()

    private var morphAnimator: ValueAnimator? = null
    private var pendingSurfaceRunnable: Runnable? = null
    private var pendingPreStageRunnable: Runnable? = null
    private var pendingSettleRunnable: Runnable? = null
    private var pendingStartRunnable: Runnable? = null
    private var pendingFinishRunnable: Runnable? = null

    private var mode = StageMode.IDLE
    private var isDark = false
    private var isExpanding = true

    private var ballSurfaceColor = Color.WHITE
    private var panelCanvasColor = Color.parseColor("#FFFAF8F3")

    // Morph state (all RectF / Path pre-allocated for zero per-frame GC)
    private val startRect = RectF()
    private val endRect = RectF()
    private val currentRect = RectF()
    private val insetRect = RectF()
    private val clipPath = Path()
    private var startRadius = 0f
    private var endRadius = 0f
    private var currentRadius = 0f
    private var startStarCx = 0f
    private var startStarCy = 0f
    private var endStarCx = 0f
    private var endStarCy = 0f
    private var startCircleR = 0f
    private var endCircleR = 0f
    private var startStarHalf = 0f
    private var endStarHalf = 0f
    private var startStarRot = 0f
    private var endStarRot = 0f
    private var rawProgress = 0f
    private var geomProgress = 0f

    // Captured panel snapshot for single-segment shared-element morph
    private var morphPanelBitmap: Bitmap? = null

    // 1-frame snapshot cover state for seamless live-resize window transitions
    private var snapshotBitmap: Bitmap? = null
    private val snapshotRect = RectF()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val starCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val starGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val starPath = Path()

    private enum class StageMode { IDLE, MORPH, SNAPSHOT }

    init {
        setWillNotDraw(false)
        applyPalette(dark = false)
    }

    fun applyPalette(dark: Boolean) {
        isDark = dark
        if (dark) {
            ballSurfaceColor = Color.parseColor("#FF28272C")
            panelCanvasColor = Color.parseColor("#FF17161A")
            cardFillPaint.color = panelCanvasColor
            cardFillPaint.setShadowLayer(12f * density, 0f, 4f * density, Color.argb(92, 0, 0, 0))
            cardBorderPaint.color = Color.parseColor("#38F3EFE7")
            starCirclePaint.color = Color.parseColor("#F3EFE7")
            starGlyphPaint.color = Color.parseColor("#17161A")
        } else {
            ballSurfaceColor = Color.parseColor("#FFFFFFFF")
            panelCanvasColor = Color.parseColor("#FFFAF8F3")
            cardFillPaint.color = panelCanvasColor
            cardFillPaint.setShadowLayer(12f * density, 0f, 4f * density, Color.argb(30, 58, 66, 80))
            cardBorderPaint.color = Color.parseColor("#261F1E1B")
            starCirclePaint.color = Color.parseColor("#1F1E1B")
            starGlyphPaint.color = Color.WHITE
        }
    }

    /**
     * Erases the baked-in top-right toggle star from the captured panel bitmap using [panelCanvasColor]
     * so only the single full-size gliding star is visible during expand/collapse (no tiny duplicate star).
     */
    private fun eraseBakedStar(bitmap: Bitmap?): Bitmap? {
        if (bitmap == null || bitmap.isRecycled || !bitmap.isMutable) return bitmap
        val pad = 3f * density
        val cx = bitmap.width - pad - 8f * density - 15f * density
        val cy = pad + 12f * density + 15f * density
        val eraseR = 16.5f * density
        val c = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = panelCanvasColor
        }
        c.drawCircle(cx, cy, eraseR, p)
        return bitmap
    }

    fun setMorphPanelBitmap(bitmap: Bitmap?) {
        recycleMorphBitmap()
        morphPanelBitmap = eraseBakedStar(bitmap)
    }

    /**
     * Syncs the morph destination rect to the live post-WMS-layout on-screen coordinates of the
     * target window (measured in onMorphBegin after WindowManager clamping), guaranteeing 0px
     * position jump even when the panel or ball is flush with the screen edges/navigation bar.
     */
    fun updateMorphEndRect(newToRect: RectF) {
        if (mode != StageMode.MORPH) return
        endRect.set(newToRect)
        val pad = 3f * density
        if (isExpanding) {
            endStarCx = endRect.right - pad - 8f * density - 15f * density
            endStarCy = endRect.top + pad + 12f * density + 15f * density
        } else {
            endStarCx = endRect.centerX()
            endStarCy = endRect.centerY()
        }
    }

    fun cancelAll() {
        pendingSurfaceRunnable?.let { removeCallbacks(it) }
        pendingSurfaceRunnable = null
        pendingPreStageRunnable?.let { removeCallbacks(it) }
        pendingPreStageRunnable = null
        pendingSettleRunnable?.let { removeCallbacks(it) }
        pendingSettleRunnable = null
        pendingStartRunnable?.let { removeCallbacks(it) }
        pendingStartRunnable = null
        pendingFinishRunnable?.let { removeCallbacks(it) }
        pendingFinishRunnable = null
        morphAnimator?.cancel()
        morphAnimator = null
        recycleMorphBitmap()
        recycleSnapshot()
        mode = StageMode.IDLE
        onStageActiveChanged(false)
        invalidate()
    }

    /**
     * Single-segment continuous shared-element morph:
     * - [onUpdate] receives LINEAR time fraction (0.0 -> 1.0) so callers only reveal the live
     *   destination window on the final frame (rawT >= 0.96f), preventing early pop-in behind
     *   the moving card.
     * - Geometry uses [geomInterpolator] across the entire 0.0 -> 1.0 duration with zero split.
     */
    fun startMorph(
        fromRect: RectF,
        toRect: RectF,
        expanding: Boolean,
        durationMs: Long,
        initialPanelBitmap: Bitmap? = null,
        onPreStage: () -> Unit = {},
        onMorphBegin: () -> Unit = {},
        onUpdate: (rawT: Float) -> Unit = {},
        onEnd: () -> Unit = {},
    ) {
        val wasInactive = mode == StageMode.IDLE || width == 0 || height == 0
        cancelAll()
        onStageActiveChanged(true)
        mode = StageMode.MORPH
        isExpanding = expanding
        morphPanelBitmap = eraseBakedStar(initialPanelBitmap)
        startRect.set(fromRect)
        endRect.set(toRect)
        currentRect.set(fromRect)

        val ballOuterRadius = 21f * density
        val panelOuterRadius = 18f * density
        startRadius = if (expanding) ballOuterRadius else panelOuterRadius
        endRadius = if (expanding) panelOuterRadius else ballOuterRadius
        currentRadius = startRadius

        val pad = 3f * density
        if (expanding) {
            startStarCx = fromRect.centerX()
            startStarCy = fromRect.centerY()
            endStarCx = toRect.right - pad - 8f * density - 15f * density
            endStarCy = toRect.top + pad + 12f * density + 15f * density
            startCircleR = 17f * density
            endCircleR = 15f * density
            startStarHalf = 9f * density
            endStarHalf = 7.5f * density
            startStarRot = 0f
            endStarRot = 45f
        } else {
            startStarCx = fromRect.right - pad - 8f * density - 15f * density
            startStarCy = fromRect.top + pad + 12f * density + 15f * density
            endStarCx = toRect.centerX()
            endStarCy = toRect.centerY()
            startCircleR = 15f * density
            endCircleR = 17f * density
            startStarHalf = 7.5f * density
            endStarHalf = 9f * density
            startStarRot = 45f
            endStarRot = 0f
        }

        rawProgress = 0f
        geomProgress = 0f
        invalidate()

        val preStageRunnable = Runnable {
            pendingPreStageRunnable = null
            if (mode != StageMode.MORPH) return@Runnable
            onPreStage()

            val settleRunnable = Runnable {
                pendingSettleRunnable = null
                if (mode != StageMode.MORPH) return@Runnable

                val startRunnable = Runnable {
                    pendingStartRunnable = null
                    if (mode != StageMode.MORPH) return@Runnable
                    onMorphBegin()

                    val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = durationMs
                        interpolator = null // linear clock; geomInterpolator applied to geometry only
                        addUpdateListener { va ->
                            val rawT = va.animatedValue as Float
                            val g = geomInterpolator.getInterpolation(rawT)
                            rawProgress = rawT
                            geomProgress = g
                            currentRect.set(
                                lerp(startRect.left, endRect.left, g),
                                lerp(startRect.top, endRect.top, g),
                                lerp(startRect.right, endRect.right, g),
                                lerp(startRect.bottom, endRect.bottom, g),
                            )
                            currentRadius = lerp(startRadius, endRadius, g)
                            onUpdate(rawT)
                            invalidate()
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            private var cancelled = false
                            override fun onAnimationCancel(animation: Animator) {
                                cancelled = true
                            }
                            override fun onAnimationEnd(animation: Animator) {
                                if (morphAnimator === animation) morphAnimator = null
                                if (!cancelled) {
                                    val finishRunnable = Runnable {
                                        pendingFinishRunnable = null
                                        if (mode != StageMode.MORPH) return@Runnable
                                        recycleMorphBitmap()
                                        mode = StageMode.IDLE
                                        onStageActiveChanged(false)
                                        invalidate()
                                        onEnd()
                                    }
                                    pendingFinishRunnable = finishRunnable
                                    postOnAnimation(finishRunnable)
                                }
                            }
                        })
                    }
                    morphAnimator = anim
                    anim.start()
                }
                pendingStartRunnable = startRunnable
                postOnAnimation(startRunnable)
            }
            pendingSettleRunnable = settleRunnable
            postOnAnimation(settleRunnable)
        }
        pendingPreStageRunnable = preStageRunnable
        if (wasInactive) {
            val surfaceRunnable = Runnable {
                pendingSurfaceRunnable = null
                if (mode != StageMode.MORPH) return@Runnable
                postOnAnimation(preStageRunnable)
            }
            pendingSurfaceRunnable = surfaceRunnable
            postOnAnimation(surfaceRunnable)
        } else {
            postOnAnimation(preStageRunnable)
        }
    }

    fun showSnapshotCover(bitmap: Bitmap?, left: Float, top: Float, width: Float, height: Float) {
        pendingSurfaceRunnable?.let { removeCallbacks(it) }
        pendingSurfaceRunnable = null
        pendingPreStageRunnable?.let { removeCallbacks(it) }
        pendingPreStageRunnable = null
        pendingSettleRunnable?.let { removeCallbacks(it) }
        pendingSettleRunnable = null
        pendingStartRunnable?.let { removeCallbacks(it) }
        pendingStartRunnable = null
        pendingFinishRunnable?.let { removeCallbacks(it) }
        pendingFinishRunnable = null
        morphAnimator?.cancel()
        morphAnimator = null
        recycleMorphBitmap()
        recycleSnapshot()
        snapshotBitmap = bitmap
        snapshotRect.set(left, top, left + width, top + height)
        mode = StageMode.SNAPSHOT
        onStageActiveChanged(true)
        invalidate()
    }

    fun clearSnapshotCover() {
        if (mode != StageMode.SNAPSHOT) return
        recycleSnapshot()
        mode = StageMode.IDLE
        onStageActiveChanged(false)
        invalidate()
    }

    private fun recycleMorphBitmap() {
        morphPanelBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        morphPanelBitmap = null
    }

    private fun recycleSnapshot() {
        snapshotBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        snapshotBitmap = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        when (mode) {
            StageMode.IDLE -> return
            StageMode.SNAPSHOT -> {
                val bmp = snapshotBitmap
                if (bmp != null && !bmp.isRecycled) {
                    bitmapPaint.alpha = 255
                    canvas.drawBitmap(bmp, null, snapshotRect, bitmapPaint)
                } else {
                    val pad = 3f * density
                    val r = 18f * density
                    insetRect.set(
                        snapshotRect.left + pad,
                        snapshotRect.top + pad,
                        snapshotRect.right - pad,
                        snapshotRect.bottom - pad,
                    )
                    cardFillPaint.color = panelCanvasColor
                    cardFillPaint.alpha = 255
                    cardBorderPaint.alpha = if (isDark) 60 else 40
                    canvas.drawRoundRect(insetRect, r, r, cardFillPaint)
                    canvas.drawRoundRect(insetRect, r, r, cardBorderPaint)
                }
            }
            StageMode.MORPH -> {
                val rawT = rawProgress.coerceIn(0f, 1f)
                val g = geomProgress.coerceIn(0f, 1f)
                val pad = 3f * density
                insetRect.set(
                    currentRect.left + pad,
                    currentRect.top + pad,
                    currentRect.right - pad,
                    currentRect.bottom - pad,
                )

                // 1. Base rounded card surface (lerps smoothly between ball white & panel ivory)
                val fromColor = if (isExpanding) ballSurfaceColor else panelCanvasColor
                val toColor = if (isExpanding) panelCanvasColor else ballSurfaceColor
                cardFillPaint.color = argbEvaluator.evaluate(rawT, fromColor, toColor) as Int
                cardFillPaint.alpha = 255
                canvas.drawRoundRect(insetRect, currentRadius, currentRadius, cardFillPaint)

                // 2. Real panel bitmap drawn 100% SOLID OPAQUE (alpha = 255) clipped cleanly to currentRect
                val bmp = morphPanelBitmap
                if (bmp != null && !bmp.isRecycled) {
                    clipPath.reset()
                    clipPath.addRoundRect(insetRect, currentRadius, currentRadius, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(clipPath)
                    bitmapPaint.alpha = 255
                    canvas.drawBitmap(bmp, null, currentRect, bitmapPaint)
                    canvas.restore()
                }

                // 3. Crisp hairline border on top
                cardBorderPaint.alpha = if (isDark) 60 else 40
                canvas.drawRoundRect(insetRect, currentRadius, currentRadius, cardBorderPaint)

                // 4. Morphing Lumina star drawn 100% SOLID OPAQUE (alpha = 255) across the entire morph
                val cx = lerp(startStarCx, endStarCx, g)
                val cy = lerp(startStarCy, endStarCy, g)
                val cr = lerp(startCircleR, endCircleR, g)
                val half = lerp(startStarHalf, endStarHalf, g)
                val rot = lerp(startStarRot, endStarRot, g)

                starCirclePaint.alpha = 255
                starGlyphPaint.alpha = 255
                canvas.drawCircle(cx, cy, cr, starCirclePaint)

                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(rot)
                val inner = half * 0.25f
                starPath.reset()
                starPath.moveTo(0f, -half)
                starPath.lineTo(inner, -inner)
                starPath.lineTo(half, 0f)
                starPath.lineTo(inner, inner)
                starPath.lineTo(0f, half)
                starPath.lineTo(-inner, inner)
                starPath.lineTo(-half, 0f)
                starPath.lineTo(-inner, -inner)
                starPath.close()
                canvas.drawPath(starPath, starGlyphPaint)
                canvas.restore()
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
