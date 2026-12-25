package com.genui.learn.feature.overlay

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaTheme
import com.genui.learn.core.design.ThemeMode
import com.genui.learn.core.design.luminaSoftShadow
import kotlin.math.roundToInt

/**
 * Zero-glitch dual-window floating assistant (v1.5.2):
 * - Panel stays pre-composed while hidden (zero cold-composition stutter on expand).
 * - Always expands from the ball's LIVE (savedBallX, savedBallY) and LIVE edge side.
 * - Seamless ball-underneath reveal during collapse handoff + smooth edge snap if dragged away.
 * - Live Compose-level resize inside a single-commit WindowManager canvas locks top & right edges pixel-perfectly.
 */
@SuppressLint("RtlHardcoded")
class FloatingChatService : Service() {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val snapInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private var ballView: ComposeView? = null
    private var ballLifecycle: OverlayLifecycleOwner? = null
    private var ballParams: WindowManager.LayoutParams? = null

    private var panelContainer: OverlayWindowContainer? = null
    private var panelComposeView: ComposeView? = null
    private var panelLifecycle: OverlayLifecycleOwner? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var snapAnimator: ValueAnimator? = null
    private var stageView: OverlayStageView? = null
    private var stageParams: WindowManager.LayoutParams? = null
    private var stageActive: Boolean = false
    private var cachedStageOriginX: Int = 0
    private var cachedStageOriginY: Int = 0

    private val modeState = mutableStateOf(OverlayMode.BALL)
    private val anchorRightState = mutableStateOf(true)
    private val isResizingState = mutableStateOf(false)
    private val panelInputActiveState = mutableStateOf(false)
    private val ballContentAlphaState = mutableFloatStateOf(1f)
    private var isClosing = false

    private var savedBallX: Int? = null
    private var savedBallY: Int? = null
    private var savedPanelX: Int? = null
    private var savedPanelY: Int? = null
    private var savedPanelWidth: Int? = null
    private var savedPanelHeight: Int? = null
    private var preImePanelY: Int? = null
    private var preImePanelHeight: Int? = null
    private var lastImeBottomPx: Int = 0
    private var pendingImeCheck: Runnable? = null

    private var captureView: ComposeView? = null
    private var captureLifecycle: OverlayLifecycleOwner? = null
    private var activeCaptureFrame: Bitmap? = null
    private var panelGlobalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var guideView: ComposeView? = null
    private var guideLifecycle: OverlayLifecycleOwner? = null
    private var ballMenuView: ComposeView? = null
    private var ballMenuLifecycle: OverlayLifecycleOwner? = null

    private var lastA11yCaptureMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CAPTURE_REGION -> {
                startOverlayForeground()
                if (Settings.canDrawOverlays(this)) ensureOverlaysCreated()
                requestRegionCapture()
            }
            else -> {
                startOverlayForeground()
                if (Settings.canDrawOverlays(this)) {
                    ensureOverlaysCreated()
                }
            }
        }
        return START_STICKY
    }

    private fun startOverlayForeground() {
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Lumina 悬浮助手运行中")
            .setContentText("单击展开，双击截屏，长按可退出悬浮助手")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun ballSizePx(): Int = (48 * resources.displayMetrics.density).roundToInt()
    private fun edgeMarginPx(): Int = (8 * resources.displayMetrics.density).roundToInt()

    private fun ensureOverlaysCreated() {
        if (ballView == null) createBallWindow()
        if (panelContainer == null) createPanelWindow()
        if (stageView == null) createStageWindow()
    }

    private fun setStageWindowActive(active: Boolean) {
        if (stageActive == active) return
        val sv = stageView ?: return
        val sp = stageParams ?: return
        stageActive = active
        sp.width = WindowManager.LayoutParams.MATCH_PARENT
        sp.height = WindowManager.LayoutParams.MATCH_PARENT
        sp.alpha = if (active) 1.0f else 0.0f
        sp.flags = if (active) {
            // Match panelContainer's exact touchable window flags during the 240ms morph so OEM
            // compositors never apply non-touchable overlay dimming/blending!
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        sp.disableMoveAnimation()
        runCatching { windowManager.updateViewLayout(sv, sp) }
    }

    private fun createStageWindow() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = 0
            y = 0
            alpha = 0.0f
            disableMoveAnimation()
        }
        stageParams = params
        stageActive = false
        cachedStageOriginX = 0
        cachedStageOriginY = defaultStageOriginY()
        val view = OverlayStageView(
            context = this,
            onStageActiveChanged = { active -> setStageWindowActive(active) },
        ).apply {
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.visibility == View.VISIBLE && v.width > 0 && v.height > 0) {
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    cachedStageOriginX = loc[0]
                    cachedStageOriginY = loc[1]
                }
            }
            setOnApplyWindowInsetsListener { _, insets ->
                val imeBottom = extractImeBottomPx(insets)
                if (imeBottom != lastImeBottomPx) {
                    lastImeBottomPx = imeBottom
                    adjustPanelForIme(imeBottom)
                }
                insets
            }
        }
        stageView = view
        windowManager.addView(view, params)
    }

    private fun defaultStageOriginY(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
            ).top
        } else {
            val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun resolveIsDark(): Boolean {
        val mode = OverlayBridge.coordinator?.settings?.value?.themeMode
        return when (mode) {
            "DARK" -> true
            "LIGHT" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
    }

    private fun stageOrigin(): Pair<Int, Int> {
        val sv = stageView ?: return cachedStageOriginX to cachedStageOriginY
        if (sv.visibility == View.VISIBLE && sv.width > 0 && sv.height > 0) {
            val loc = IntArray(2)
            sv.getLocationOnScreen(loc)
            cachedStageOriginX = loc[0]
            cachedStageOriginY = loc[1]
            return loc[0] to loc[1]
        }
        return cachedStageOriginX to cachedStageOriginY
    }

    /**
     * Exact usable height of the WMS overlay coordinate space (matching MATCH_PARENT stageView),
     * excluding status bar and navigation/gesture bar so params.y never overshoots WMS bottom clamping.
     */
    private fun usableStageHeightPx(): Int {
        val sv = stageView
        if (sv != null && sv.height > 0) return sv.height
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(1)
        } else {
            resources.displayMetrics.heightPixels
        }
    }

    private fun createBallWindow() {
        val dm = resources.displayMetrics
        val ballSize = ballSizePx()
        val initX = savedBallX ?: (dm.widthPixels - ballSize - edgeMarginPx())
        val initY = savedBallY ?: (dm.heightPixels * 0.28f).roundToInt()
        savedBallX = initX
        savedBallY = initY
        anchorRightState.value = initX + ballSize / 2 >= dm.widthPixels / 2

        val params = WindowManager.LayoutParams(
            ballSize,
            ballSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = initX
            y = initY
            alpha = 1.0f
            disableMoveAnimation()
        }

        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val view = ComposeView(this).apply {
            attachLifecycle(owner)
            setContent {
                val coordinator = OverlayBridge.coordinator
                val themeMode = resolveThemeMode(coordinator)
                val fontScale = resolveFontScale(coordinator)
                val ballAlpha by ballContentAlphaState
                var dragStartX by remember { mutableIntStateOf(0) }
                var dragStartY by remember { mutableIntStateOf(0) }

                LuminaTheme(themeMode, compact = true, fontScale = fontScale) {
                    FloatingBallView(
                        contentAlpha = ballAlpha,
                        onDragStart = {
                            cancelAnimators()
                            dragStartX = params.x
                            dragStartY = params.y
                        },
                        onDragBy = { dx, dy ->
                            val maxX = (dm.widthPixels - ballSize).coerceAtLeast(0)
                            val maxY = (usableStageHeightPx() - ballSize).coerceAtLeast(56)
                            params.x = (dragStartX + dx.roundToInt()).coerceIn(0, maxX)
                            params.y = (dragStartY + dy.roundToInt()).coerceIn(56, maxY)
                            savedBallX = params.x
                            savedBallY = params.y
                            runCatching { windowManager.updateViewLayout(this@apply, params) }
                        },
                        onDragEnd = {
                            val margin = edgeMarginPx()
                            val dockLeft = params.x + ballSize / 2 < dm.widthPixels / 2
                            anchorRightState.value = !dockLeft
                            val targetX = if (dockLeft) {
                                margin
                            } else {
                                (dm.widthPixels - ballSize - margin).coerceAtLeast(margin)
                            }
                            savedBallX = targetX
                            savedBallY = params.y
                            animateBallSnapX(targetX)
                        },
                        onTap = { onBallTapped() },
                        onDoubleTap = { requestRegionCapture() },
                        onLongPress = { showBallLongPressMenu() },
                    )
                }
            }
        }

        ballParams = params
        ballLifecycle = owner
        ballView = view
        windowManager.addView(view, params)
    }

    private fun createPanelWindow() {
        val dm = resources.displayMetrics
        val minW = (250 * dm.density).roundToInt()
        val maxW = (dm.widthPixels * 0.96f).roundToInt()
        val minH = (220 * dm.density).roundToInt()
        val maxH = (dm.heightPixels * 0.84f).roundToInt()

        val defaultW = (dm.widthPixels * 0.88f).roundToInt().coerceIn(minW, (400 * dm.density).roundToInt())
        val defaultH = (dm.heightPixels * 0.46f).roundToInt().coerceIn(minH, maxH)
        val params = WindowManager.LayoutParams(
            defaultW,
            defaultH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = (dm.widthPixels - defaultW - edgeMarginPx()).coerceAtLeast(0)
            y = savedBallY ?: (dm.heightPixels * 0.20f).roundToInt()
            alpha = 0.0f
            disableMoveAnimation()
        }

        val container = OverlayWindowContainer(
            context = this,
            windowManager = windowManager,
            layoutParams = params,
            minWidthPx = minW,
            maxWidthPx = maxW,
            minHeightPx = minH,
            maxHeightPx = maxH,
            resizable = false,
            getStageOrigin = { stageOrigin() },
            getUsableStageHeight = { usableStageHeightPx() },
            onSizeChanged = { x, y, w, h ->
                if (modeState.value == OverlayMode.PANEL) {
                    preImePanelY = null
                    preImePanelHeight = null
                    savedPanelX = x
                    savedPanelY = y
                    savedPanelWidth = w
                    savedPanelHeight = h
                }
            },
            onResizingChanged = { active ->
                isResizingState.value = active
                if (active) stageView?.applyPalette(resolveIsDark())
            },
            onShowSnapshotCover = { bitmap, left, top, width, height ->
                cachedStageOriginY = defaultStageOriginY()
        stageView?.applyPalette(resolveIsDark())
                stageView?.showSnapshotCover(bitmap, left, top, width, height)
            },
            onClearSnapshotCover = {
                stageView?.clearSnapshotCover()
            },
            onOutsideTouch = {
                if (panelInputActiveState.value) {
                    panelInputActiveState.value = false
                    setPanelFocusable(false)
                }
            },
        ).apply {
            visibility = View.VISIBLE
            setOnApplyWindowInsetsListener { _, insets ->
                val imeBottom = extractImeBottomPx(insets)
                if (imeBottom != lastImeBottomPx) {
                    lastImeBottomPx = imeBottom
                    adjustPanelForIme(imeBottom)
                }
                insets
            }
            val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
                if (modeState.value == OverlayMode.PANEL && !isClosing && !isResizingState.value) {
                    val detected = detectImeBottomPx()
                    if (detected != lastImeBottomPx) {
                        lastImeBottomPx = detected
                        adjustPanelForIme(detected)
                    }
                }
            }
            panelGlobalLayoutListener = layoutListener
            viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        }

        val owner = OverlayLifecycleOwner().apply { onCreate() }
        container.attachLifecycle(owner)

        val composeView = ComposeView(this).apply {
            alpha = 0f
            attachLifecycle(owner)
            setContent {
                val coordinator = OverlayBridge.coordinator
                val themeMode = resolveThemeMode(coordinator)
                val fontScale = resolveFontScale(coordinator)
                val isResizing by isResizingState
                val isInputActive by panelInputActiveState

                var dragStartX by remember { mutableIntStateOf(0) }
                var dragStartY by remember { mutableIntStateOf(0) }

                LuminaTheme(themeMode, compact = true, fontScale = fontScale) {
                    UnifiedPanelOverlay(
                        coordinator = coordinator,
                        isResizing = isResizing,
                        isInputActive = isInputActive,
                        onInputActiveChange = { active ->
                            panelInputActiveState.value = active
                            setPanelFocusable(active)
                        },
                        onHeaderDragStart = {
                            dragStartX = params.x
                            dragStartY = params.y
                        },
                        onHeaderDragBy = { dx, dy ->
                            val curW = if (container.width > 0) container.width else params.width
                            val curH = if (container.height > 0) container.height else params.height
                            val dragMaxX = (dm.widthPixels - curW).coerceAtLeast(0)
                            val dragMaxY = (usableStageHeightPx() - curH).coerceAtLeast(32)
                            params.x = (dragStartX + dx.roundToInt()).coerceIn(0, dragMaxX)
                            params.y = (dragStartY + dy.roundToInt()).coerceIn(32, dragMaxY)
                            preImePanelY = null
                            preImePanelHeight = null
                            savedPanelX = params.x
                            savedPanelY = params.y
                            runCatching { windowManager.updateViewLayout(container, params) }
                        },
                        onRequestRegionCapture = { requestRegionCapture() },
                        onCollapseToBall = { collapseToBallAnimated() },
                    )
                }
            }
        }

        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        panelParams = params
        panelLifecycle = owner
        panelComposeView = composeView
        panelContainer = container
        windowManager.addView(container, params)
    }

    @Suppress("DEPRECATION")
    private fun setPanelFocusable(focusable: Boolean) {
        val container = panelContainer ?: return
        val params = panelParams ?: return
        if (modeState.value != OverlayMode.PANEL || isClosing) return
        val newFlags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (params.flags != newFlags) {
            params.flags = newFlags
            params.softInputMode = if (focusable) {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
            }
            runCatching { windowManager.updateViewLayout(container, params) }
        }
        pendingImeCheck?.let { mainHandler.removeCallbacks(it) }
        pendingImeCheck = null
        if (!focusable) {
            hideIme(container)
            restorePanelAfterIme()
        } else {
            // Immediate check + delayed checks for OEMs where IME insets may arrive late
            // or be withheld from TYPE_APPLICATION_OVERLAY services.
            val check = object : Runnable {
                private var attempt = 0
                override fun run() {
                    if (!panelInputActiveState.value || modeState.value != OverlayMode.PANEL || isClosing) return
                    val detected = detectImeBottomPx()
                    if (detected > 0) {
                        lastImeBottomPx = detected
                        adjustPanelForIme(detected)
                    } else if (attempt >= 1) {
                        // Safety fallback when OEM withholds IME height from overlay windows:
                        // assume ~44% screen height keyboard so tall panels never hide the composer.
                        val fallbackIme = (fullScreenHeightPx() * 0.44f).roundToInt()
                        adjustPanelForIme(fallbackIme)
                    }
                    attempt++
                    if (attempt < 3) {
                        mainHandler.postDelayed(this, 160L)
                    }
                }
            }
            pendingImeCheck = check
            mainHandler.postDelayed(check, 90L)
        }
    }

    private fun fullScreenHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            resources.displayMetrics.heightPixels
        }
    }

    @Suppress("DEPRECATION")
    private fun extractImeBottomPx(insets: WindowInsets): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            insets.systemWindowInsetBottom
        }
    }

    private fun detectImeBottomPx(): Int {
        val dm = resources.displayMetrics
        val minKeyboardPx = (120 * dm.density).roundToInt()
        val fullH = fullScreenHeightPx()
        var best = 0

        // 1. Root WindowInsets on panelContainer & stageView (API 30+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            panelContainer?.rootWindowInsets?.let {
                best = maxOf(best, it.getInsets(WindowInsets.Type.ime()).bottom)
            }
            stageView?.rootWindowInsets?.let {
                best = maxOf(best, it.getInsets(WindowInsets.Type.ime()).bottom)
            }
            best = maxOf(best, windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom)
        }

        // 2. getWindowVisibleDisplayFrame on stageView & panelContainer (most reliable across Android OEMs)
        val rect = Rect()
        stageView?.let { sv ->
            sv.getWindowVisibleDisplayFrame(rect)
            if (rect.bottom in 1 until fullH) {
                val diff = fullH - rect.bottom
                if (diff >= minKeyboardPx) best = maxOf(best, diff)
            }
        }
        panelContainer?.let { pc ->
            pc.getWindowVisibleDisplayFrame(rect)
            if (rect.bottom in 1 until fullH) {
                val diff = fullH - rect.bottom
                if (diff >= minKeyboardPx) best = maxOf(best, diff)
            }
        }
        return if (best >= minKeyboardPx) best else 0
    }

    private fun adjustPanelForIme(imeBottomPx: Int) {
        val container = panelContainer ?: return
        val params = panelParams ?: return
        if (modeState.value != OverlayMode.PANEL || isClosing || isResizingState.value) return

        if (imeBottomPx <= 0 || !panelInputActiveState.value) {
            restorePanelAfterIme()
            return
        }

        val dm = resources.displayMetrics
        val minH = (180 * dm.density).roundToInt()
        val topMargin = (8 * dm.density).roundToInt()
        val bottomGap = (12 * dm.density).roundToInt()
        val fullH = fullScreenHeightPx()

        val topBar = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
            ).top
        } else {
            val (_, sy) = stageOrigin()
            sy
        }

        val availableHeight = (fullH - topBar - imeBottomPx - bottomGap).coerceAtLeast(minH)

        if (preImePanelY == null) {
            preImePanelY = params.y
            preImePanelHeight = params.height
        }
        val origY = preImePanelY ?: params.y
        val origH = preImePanelHeight ?: params.height

        if (origY + origH > availableHeight) {
            val liftedY = (availableHeight - origH).coerceAtLeast(topMargin)
            val fittedH = origH.coerceAtMost((availableHeight - liftedY).coerceAtLeast(minH))
            if (params.y != liftedY || params.height != fittedH) {
                params.y = liftedY
                params.height = fittedH
                params.disableMoveAnimation()
                runCatching { windowManager.updateViewLayout(container, params) }
            }
        }
    }

    private fun restorePanelAfterIme() {
        val origY = preImePanelY ?: return
        val origH = preImePanelHeight ?: return
        preImePanelY = null
        preImePanelHeight = null
        val container = panelContainer ?: return
        val params = panelParams ?: return
        if (modeState.value != OverlayMode.PANEL || isClosing || isResizingState.value) return
        if (params.y != origY || params.height != origH) {
            params.y = origY
            params.height = origH
            params.disableMoveAnimation()
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    private fun onBallTapped() {
        dismissBallLongPressMenu()
        requireCoordinatorOrOpenApp() ?: return
        openPanel(autoFocusInput = false)
    }

    private fun openPanel(autoFocusInput: Boolean) {
        requireCoordinatorOrOpenApp() ?: return
        ensureOverlaysCreated()
        cancelAnimators()
        isClosing = false
        val container = panelContainer ?: return
        val composeView = panelComposeView ?: return
        val params = panelParams ?: return
        val bView = ballView
        val bParams = ballParams
        val sv = stageView

        val dm = resources.displayMetrics
        val ballSize = ballSizePx()
        val minW = (250 * dm.density).roundToInt()
        val maxW = (dm.widthPixels * 0.96f).roundToInt()
        val minH = (220 * dm.density).roundToInt()
        val maxH = (dm.heightPixels * 0.84f).roundToInt()

        val defaultW = (dm.widthPixels * 0.88f).roundToInt().coerceIn(minW, (400 * dm.density).roundToInt())
        val defaultH = (dm.heightPixels * 0.46f).roundToInt().coerceIn(minH, maxH)

        val targetW = (savedPanelWidth ?: defaultW).coerceIn(minW, maxW)
        val targetH = (savedPanelHeight ?: defaultH).coerceIn(minH, maxH)
        val maxX = (dm.widthPixels - targetW).coerceAtLeast(0)
        val maxY = (usableStageHeightPx() - targetH).coerceAtLeast(32)
        val margin = edgeMarginPx()

        val liveBallX = bParams?.x ?: savedBallX ?: (dm.widthPixels - ballSize - margin)
        val liveBallY = bParams?.y ?: savedBallY ?: (dm.heightPixels * 0.20f).roundToInt()
        // Remember exact ball origin so collapse always returns to where the panel was opened from
        savedBallX = liveBallX
        savedBallY = liveBallY
        anchorRightState.value = (liveBallX + ballSize / 2) >= (dm.widthPixels / 2)

        val defaultTargetX = if (anchorRightState.value) {
            (dm.widthPixels - margin - targetW).coerceIn(0, maxX)
        } else {
            margin.coerceIn(0, maxX)
        }
        val targetX = (savedPanelX ?: defaultTargetX).coerceIn(0, maxX)
        val targetY = (savedPanelY ?: liveBallY).coerceIn(32, maxY)

        container.resizable = false
        isResizingState.value = false
        panelInputActiveState.value = false
        preImePanelY = null
        preImePanelHeight = null

        val (sx, sy) = stageOrigin()
        val bLoc = IntArray(2)
        if (bView != null && bView.isAttachedToWindow && bView.visibility == View.VISIBLE) {
            bView.getLocationOnScreen(bLoc)
        } else {
            bLoc[0] = liveBallX + sx
            bLoc[1] = liveBallY + sy
        }
        val wmOffsetX = (bLoc[0] - sx) - liveBallX
        val wmOffsetY = (bLoc[1] - sy) - liveBallY

        val fromRect = RectF(
            (bLoc[0] - sx).toFloat(),
            (bLoc[1] - sy).toFloat(),
            (bLoc[0] - sx + ballSize).toFloat(),
            (bLoc[1] - sy + ballSize).toFloat(),
        )
        val toRect = RectF(
            (targetX + wmOffsetX).toFloat(),
            (targetY + wmOffsetY).toFloat(),
            (targetX + wmOffsetX + targetW).toFloat(),
            (targetY + wmOffsetY + targetH).toFloat(),
        )

        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = targetX
        params.y = targetY
        params.width = targetW
        params.height = targetH
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        params.disableMoveAnimation()

        if (sv == null) {
            modeState.value = OverlayMode.PANEL
            bView?.visibility = View.GONE
            params.alpha = 1.0f
            composeView.alpha = 1f
            container.visibility = View.VISIBLE
            runCatching { windowManager.updateViewLayout(container, params) }
            container.resizable = true
            return
        }

        var panelRevealed = false
        sv.applyPalette(resolveIsDark())
        sv.startMorph(
            fromRect = fromRect,
            toRect = toRect,
            expanding = true,
            durationMs = 240L,
            onPreStage = {
                modeState.value = OverlayMode.PANEL
                composeView.alpha = 0f
                params.alpha = 1.0f
                params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                params.disableMoveAnimation()
                container.visibility = View.VISIBLE
                runCatching { windowManager.updateViewLayout(container, params) }
            },
            onMorphBegin = {
                val (liveSx, liveSy) = stageOrigin()
                val pLoc = IntArray(2)
                container.getLocationOnScreen(pLoc)
                val liveW = if (container.width > 0) container.width else targetW
                val liveH = if (container.height > 0) container.height else targetH
                sv.updateMorphEndRect(
                    RectF(
                        (pLoc[0] - liveSx).toFloat(),
                        (pLoc[1] - liveSy).toFloat(),
                        (pLoc[0] - liveSx + liveW).toFloat(),
                        (pLoc[1] - liveSy + liveH).toFloat(),
                    ),
                )
                sv.setMorphPanelBitmap(container.captureChildSnapshot(liveW, liveH))
                ballContentAlphaState.floatValue = 0f
                if (bView != null && bParams != null) {
                    bParams.alpha = 0.0f
                    bParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    bParams.disableMoveAnimation()
                    runCatching { windowManager.updateViewLayout(bView, bParams) }
                }
            },
            onUpdate = { rawT ->
                if (!panelRevealed && rawT >= 0.96f) {
                    panelRevealed = true
                    composeView.alpha = 1f
                    params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    params.disableMoveAnimation()
                    runCatching { windowManager.updateViewLayout(container, params) }
                }
            },
            onEnd = {
                composeView.alpha = 1f
                if (!panelRevealed) {
                    params.alpha = 1.0f
                    params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    params.disableMoveAnimation()
                    runCatching { windowManager.updateViewLayout(container, params) }
                }
                ballContentAlphaState.floatValue = 0f
                if (modeState.value == OverlayMode.PANEL && !isClosing) {
                    container.resizable = true
                    if (autoFocusInput) {
                        panelInputActiveState.value = true
                        setPanelFocusable(true)
                    }
                }
            },
        )
    }

    private fun collapseToBallAnimated() {
        val container = panelContainer ?: return
        val composeView = panelComposeView ?: return
        val params = panelParams ?: return
        val bView = ballView ?: return
        val bParams = ballParams ?: return
        val sv = stageView
        if (modeState.value == OverlayMode.BALL || isClosing) return
        cancelAnimators()
        isClosing = true

        panelInputActiveState.value = false
        isResizingState.value = false
        hideIme(container)
        container.resizable = false

        val dm = resources.displayMetrics
        val ballSize = ballSizePx()
        val margin = edgeMarginPx()
        val curW = if (container.width > 0) container.width else params.width.coerceAtLeast(ballSize)
        val curH = if (container.height > 0) container.height else params.height.coerceAtLeast(ballSize)
        val hadPreImeY = preImePanelY
        val persistH = preImePanelHeight ?: curH
        preImePanelY = null
        preImePanelHeight = null
        val usableH = usableStageHeightPx()
        val (sx, sy) = stageOrigin()
        val pLoc = IntArray(2)
        container.getLocationOnScreen(pLoc)
        val panelLeftInStage = (pLoc[0] - sx).coerceIn(0, (dm.widthPixels - curW).coerceAtLeast(0))
        val panelTopInStage = (pLoc[1] - sy).coerceAtLeast(0)
        savedPanelX = panelLeftInStage.coerceIn(0, (dm.widthPixels - curW).coerceAtLeast(0))
        savedPanelY = (hadPreImeY ?: panelTopInStage).coerceIn(32, (usableH - persistH).coerceAtLeast(32))
        savedPanelWidth = curW
        savedPanelHeight = persistH

        // Always return the ball to the exact original position where the panel was expanded from
        val originBallX = (savedBallX ?: bParams.x).coerceIn(0, (dm.widthPixels - ballSize).coerceAtLeast(0))
        val originBallY = (savedBallY ?: bParams.y).coerceIn(56, (usableH - ballSize).coerceAtLeast(56))
        anchorRightState.value = (originBallX + ballSize / 2) >= (dm.widthPixels / 2)

        bParams.gravity = Gravity.TOP or Gravity.LEFT
        bParams.x = originBallX
        bParams.y = originBallY
        bParams.width = ballSize
        bParams.height = ballSize
        bParams.alpha = 1.0f
        bParams.disableMoveAnimation()

        if (sv == null) {
            ballContentAlphaState.floatValue = 1f
            container.visibility = View.INVISIBLE
            bView.visibility = View.VISIBLE
            runCatching { windowManager.updateViewLayout(bView, bParams) }
            isClosing = false
            modeState.value = OverlayMode.BALL
            return
        }

        val fromRect = RectF(
            panelLeftInStage.toFloat(),
            panelTopInStage.toFloat(),
            (panelLeftInStage + curW).toFloat(),
            (panelTopInStage + curH).toFloat(),
        )
        // Initial estimate; synced to exact live bView.getLocationOnScreen() in onMorphBegin after WMS layout
        val toRect = RectF(
            originBallX.toFloat(),
            originBallY.toFloat(),
            (originBallX + ballSize).toFloat(),
            (originBallY + ballSize).toFloat(),
        )

        var ballShown = false
        val panelSnap = container.captureChildSnapshot()
        sv.applyPalette(resolveIsDark())
        sv.startMorph(
            fromRect = fromRect,
            toRect = toRect,
            expanding = false,
            durationMs = 220L,
            initialPanelBitmap = panelSnap,
            onPreStage = {
                composeView.alpha = 0f
                params.alpha = 0.0f
                params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                params.disableMoveAnimation()
                runCatching { windowManager.updateViewLayout(container, params) }

                ballContentAlphaState.floatValue = 0f
                bParams.width = ballSize
                bParams.height = ballSize
                bParams.alpha = 1.0f
                bParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                bParams.disableMoveAnimation()
                bView.visibility = View.VISIBLE
                runCatching { windowManager.updateViewLayout(bView, bParams) }
            },
            onMorphBegin = {
                val (liveSx, liveSy) = stageOrigin()
                val bLoc = IntArray(2)
                bView.getLocationOnScreen(bLoc)
                sv.updateMorphEndRect(
                    RectF(
                        (bLoc[0] - liveSx).toFloat(),
                        (bLoc[1] - liveSy).toFloat(),
                        (bLoc[0] - liveSx + ballSize).toFloat(),
                        (bLoc[1] - liveSy + ballSize).toFloat(),
                    ),
                )
            },
            onUpdate = { rawT ->
                if (!ballShown && rawT >= 0.96f) {
                    ballShown = true
                    ballContentAlphaState.floatValue = 1f
                    bParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    bParams.disableMoveAnimation()
                    runCatching { windowManager.updateViewLayout(bView, bParams) }
                }
            },
            onEnd = {
                if (!ballShown) {
                    bParams.alpha = 1.0f
                    bParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    bParams.disableMoveAnimation()
                    runCatching { windowManager.updateViewLayout(bView, bParams) }
                }
                composeView.alpha = 0f
                params.alpha = 0.0f
                params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                params.disableMoveAnimation()
                runCatching { windowManager.updateViewLayout(container, params) }
                ballContentAlphaState.floatValue = 1f
                bView.visibility = View.VISIBLE
                isClosing = false
                modeState.value = OverlayMode.BALL
            },
        )
    }

    private fun animateBallSnapX(targetX: Int) {
        val view = ballView ?: return
        val params = ballParams ?: return
        cancelAnimators()
        val startX = params.x
        if (startX == targetX) return
        val anim = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 150L
            interpolator = snapInterpolator
            addUpdateListener { va ->
                params.x = va.animatedValue as Int
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (snapAnimator === animation) snapAnimator = null
                }
            })
        }
        snapAnimator = anim
        anim.start()
    }

    private fun cancelAnimators() {
        snapAnimator?.cancel()
        snapAnimator = null
        stageView?.cancelAll()
    }

    private fun hideIme(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun openMainApp() {
        val cls = OverlayBridge.mainActivityClass ?: return
        startActivity(Intent(this, cls).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP) })
    }

    private fun requireCoordinatorOrOpenApp(): com.genui.learn.feature.chat.ChatCoordinator? {
        val coordinator = OverlayBridge.coordinator
        if (coordinator == null) {
            OverlayBridge.mainActivityClass?.let { cls ->
                startActivity(Intent(this, cls).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
        }
        return coordinator
    }

    private fun setOverlaysHiddenForCapture(hidden: Boolean) {
        if (hidden) {
            ballView?.visibility = View.INVISIBLE
            panelContainer?.visibility = View.INVISIBLE
        } else {
            ballView?.visibility = View.VISIBLE
            panelContainer?.visibility = View.VISIBLE
            if (modeState.value == OverlayMode.BALL) {
                ballContentAlphaState.floatValue = 1f
                ballParams?.let { bp ->
                    val bSize = ballSizePx()
                    bp.width = bSize
                    bp.height = bSize
                    bp.alpha = 1.0f
                    bp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    ballView?.let { bv ->
                        runCatching { windowManager.updateViewLayout(bv, bp) }
                    }
                }
                panelComposeView?.alpha = 0f
                panelParams?.let { pp ->
                    pp.alpha = 0.0f
                    pp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    panelContainer?.let { pc -> runCatching { windowManager.updateViewLayout(pc, pp) } }
                }
            } else {
                ballContentAlphaState.floatValue = 0f
                ballParams?.let { bp ->
                    bp.alpha = 0.0f
                    bp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    ballView?.let { bv -> runCatching { windowManager.updateViewLayout(bv, bp) } }
                }
                panelComposeView?.alpha = 1f
                panelParams?.let { pp ->
                    pp.alpha = 1.0f
                    pp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    panelContainer?.let { pc ->
                        runCatching { windowManager.updateViewLayout(pc, pp) }
                    }
                }
            }
        }
    }

    private fun showBallLongPressMenu() {
        dismissBallLongPressMenu()
        val dm = resources.displayMetrics
        val ballSize = ballSizePx()
        val menuW = (140 * dm.density).roundToInt()
        val menuH = (92 * dm.density).roundToInt()
        val gap = (8 * dm.density).roundToInt()
        val bX = ballParams?.x ?: savedBallX ?: (dm.widthPixels - ballSize - edgeMarginPx())
        val bY = ballParams?.y ?: savedBallY ?: (dm.heightPixels * 0.28f).roundToInt()

        val menuX = if (anchorRightState.value) {
            (bX - menuW - gap).coerceAtLeast(edgeMarginPx())
        } else {
            (bX + ballSize + gap).coerceAtMost((dm.widthPixels - menuW - edgeMarginPx()).coerceAtLeast(0))
        }
        val menuY = (bY - (menuH - ballSize) / 2)
            .coerceIn((48 * dm.density).roundToInt(), (usableStageHeightPx() - menuH).coerceAtLeast(48))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val view = ComposeView(this).apply {
            attachLifecycle(owner)
            setContent {
                val themeMode = resolveThemeMode(OverlayBridge.coordinator)
                val fontScale = resolveFontScale(OverlayBridge.coordinator)
                LuminaTheme(themeMode, fontScale = fontScale) {
                    val palette = LocalLuminaPalette.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.14f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { dismissBallLongPressMenu() },
                            ),
                    ) {
                        val cardShape = RoundedCornerShape(16.dp)
                        Column(
                            modifier = Modifier
                                .offset { IntOffset(menuX, menuY) }
                                .width(140.dp)
                                .luminaSoftShadow(elevation = 12.dp, shape = cardShape, isDark = palette.isDark)
                                .clip(cardShape)
                                .background(palette.floatingSurface)
                                .border(0.75.dp, palette.capsuleStroke, cardShape)
                                .clickable(enabled = false) {}
                                .padding(vertical = 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        dismissBallLongPressMenu()
                                        openMainApp()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                            ) {
                                Text(
                                    text = "打开主应用",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                    color = palette.textPrimary,
                                )
                            }
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = palette.hairline,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        dismissBallLongPressMenu()
                                        stopSelf()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                            ) {
                                Text(
                                    text = "退出悬浮助手",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                    color = palette.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        ballMenuLifecycle = owner
        ballMenuView = view
        windowManager.addView(view, params)
    }

    private fun dismissBallLongPressMenu() {
        ballMenuView?.let { runCatching { windowManager.removeView(it) } }
        ballMenuLifecycle?.onDestroy()
        ballMenuView = null
        ballMenuLifecycle = null
    }

    private fun requestRegionCapture() {
        dismissBallLongPressMenu()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && LuminaScreenshotAccessibilityService.isRunning()) {
            triggerAccessibilityCapture()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            showCapturePermissionGuide()
        } else {
            Toast.makeText(
                applicationContext,
                "当前系统版本不支持无障碍快捷截屏（需 Android 11 及以上）",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun triggerAccessibilityCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        cancelAnimators()
        dismissPermissionGuide()
        setOverlaysHiddenForCapture(true)

        val elapsed = System.currentTimeMillis() - lastA11yCaptureMs
        val waitMs = maxOf(150L, 1080L - elapsed)
        mainHandler.postDelayed({
            lastA11yCaptureMs = System.currentTimeMillis()
            LuminaScreenshotAccessibilityService.captureScreen { bitmap ->
                mainHandler.post {
                    if (bitmap == null) {
                        setOverlaysHiddenForCapture(false)
                        Toast.makeText(applicationContext, "截屏未成功，请稍候重试", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    showRegionSelector(bitmap)
                }
            }
        }, waitMs)
    }

    private fun showCapturePermissionGuide() {
        dismissPermissionGuide()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val view = ComposeView(this).apply {
            attachLifecycle(owner)
            setContent {
                val themeMode = resolveThemeMode(OverlayBridge.coordinator)
                val fontScale = resolveFontScale(OverlayBridge.coordinator)
                LuminaTheme(themeMode, fontScale = fontScale) {
                    val palette = LocalLuminaPalette.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable { dismissPermissionGuide() },
                        contentAlignment = Alignment.Center,
                    ) {
                        val cardShape = RoundedCornerShape(22.dp)
                        Column(
                            modifier = Modifier
                                .padding(horizontal = 26.dp)
                                .fillMaxWidth()
                                .luminaSoftShadow(elevation = 18.dp, shape = cardShape, isDark = palette.isDark)
                                .clip(cardShape)
                                .background(palette.canvas)
                                .border(0.75.dp, palette.hairline, cardShape)
                                .clickable(enabled = false) {}
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = "开启无障碍快捷截屏",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                            )
                            Text(
                                text = "在系统「无障碍 → 已安装的服务」中开启「Lumina 截屏助手」后，双击悬浮球即可免弹窗直接框选题目。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textReply,
                            )
                            Button(
                                onClick = {
                                    dismissPermissionGuide()
                                    LuminaScreenshotAccessibilityService.openAccessibilitySettings(this@FloatingChatService)
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.textPrimary,
                                    contentColor = if (palette.isDark) Color(0xFF1F1E1B) else Color.White,
                                ),
                            ) {
                                Text("前往开启无障碍服务", style = MaterialTheme.typography.labelLarge)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { dismissPermissionGuide() }) {
                                    Text("稍后再说", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
        guideLifecycle = owner
        guideView = view
        windowManager.addView(view, params)
    }

    private fun dismissPermissionGuide() {
        guideView?.let { runCatching { windowManager.removeView(it) } }
        guideLifecycle?.onDestroy()
        guideView = null
        guideLifecycle = null
    }

    @Suppress("DEPRECATION")
    private fun showRegionSelector(frame: Bitmap) {
        dismissRegionSelector()
        activeCaptureFrame = frame
        val isBlank = isLikelyProtectedBlackFrame(frame)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val view = ComposeView(this).apply {
            attachLifecycle(owner)
            setContent {
                LuminaTheme(ThemeMode.DARK) {
                    RegionSelectionOverlay(
                        frame = frame,
                        isProtectedBlank = isBlank,
                        onConfirm = { cropped, continueNext ->
                            OverlayBridge.coordinator?.addBitmapAttachment(cropped)
                            dismissRegionSelector()
                            if (continueNext) {
                                requestRegionCapture()
                            } else if (modeState.value == OverlayMode.PANEL) {
                                setOverlaysHiddenForCapture(false)
                                panelInputActiveState.value = true
                                setPanelFocusable(true)
                            } else {
                                setOverlaysHiddenForCapture(false)
                                openPanel(autoFocusInput = true)
                            }
                        },
                        onCancel = {
                            dismissRegionSelector()
                            setOverlaysHiddenForCapture(false)
                        },
                    )
                }
            }
        }
        captureLifecycle = owner
        captureView = view
        windowManager.addView(view, params)
    }

    private fun dismissRegionSelector() {
        val oldView = captureView
        oldView?.let { runCatching { windowManager.removeView(it) } }
        captureLifecycle?.onDestroy()
        captureView = null
        captureLifecycle = null
        val oldFrame = activeCaptureFrame
        activeCaptureFrame = null
        if (oldFrame != null) {
            mainHandler.post {
                if (!oldFrame.isRecycled) oldFrame.recycle()
            }
        }
    }

    private fun isLikelyProtectedBlackFrame(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 8).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        for (x in stepX until bmp.width step stepX) {
            for (y in stepY until bmp.height step stepY) {
                val px = bmp.getPixel(x, y)
                if ((px and 0x00FFFFFF) != 0) return false
            }
        }
        return true
    }

    private fun View.attachLifecycle(owner: OverlayLifecycleOwner) {
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
    }

    @Composable
    private fun resolveThemeMode(coordinator: com.genui.learn.feature.chat.ChatCoordinator?): ThemeMode {
        val settings = coordinator?.settings?.collectAsStateWithLifecycle()?.value
        return when (settings?.themeMode) {
            "LIGHT" -> ThemeMode.LIGHT
            "DARK" -> ThemeMode.DARK
            else -> ThemeMode.SYSTEM
        }
    }

    @Composable
    private fun resolveFontScale(coordinator: com.genui.learn.feature.chat.ChatCoordinator?): Float {
        val settings = coordinator?.settings?.collectAsStateWithLifecycle()?.value
        return (settings?.fontScale ?: 1.0f).coerceIn(0.80f, 1.30f)
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "悬浮学习助手", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val dm = resources.displayMetrics
        val margin = edgeMarginPx()
        val ballSize = ballSizePx()

        stageView?.applyPalette(resolveIsDark())

        ballParams?.let { bp ->
            val targetX = if (anchorRightState.value) {
                (dm.widthPixels - ballSize - margin).coerceAtLeast(margin)
            } else {
                margin
            }
            val maxBallY = (usableStageHeightPx() - ballSize).coerceAtLeast(56)
            bp.x = targetX
            bp.y = bp.y.coerceIn(56, maxBallY)
            savedBallX = bp.x
            savedBallY = bp.y
            ballView?.let { bv ->
                if (bv.isAttachedToWindow) runCatching { windowManager.updateViewLayout(bv, bp) }
            }
        }

        panelParams?.let { pp ->
            val minW = (250 * dm.density).roundToInt()
            val maxW = (dm.widthPixels * 0.96f).roundToInt().coerceAtLeast(minW)
            val minH = (220 * dm.density).roundToInt()
            val maxH = (dm.heightPixels * 0.84f).roundToInt().coerceAtLeast(minH)
            if (pp.width > 0) pp.width = pp.width.coerceIn(minW, maxW)
            if (pp.height > 0) pp.height = pp.height.coerceIn(minH, maxH)
            val w = if (pp.width > 0) pp.width else minW
            val h = if (pp.height > 0) pp.height else minH
            pp.x = pp.x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
            pp.y = pp.y.coerceIn(32, (usableStageHeightPx() - h).coerceAtLeast(32))
            savedPanelX = pp.x
            savedPanelY = pp.y
            savedPanelWidth = w
            savedPanelHeight = h
            preImePanelY = null
            preImePanelHeight = null
            panelContainer?.let { pc ->
                if (pc.isAttachedToWindow) runCatching { windowManager.updateViewLayout(pc, pp) }
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingImeCheck = null
        cancelAnimators()
        dismissBallLongPressMenu()
        dismissRegionSelector()
        dismissPermissionGuide()
        ballView?.let { runCatching { windowManager.removeView(it) } }
        ballLifecycle?.onDestroy()
        ballView = null
        ballLifecycle = null
        ballParams = null
        stageView?.let { runCatching { windowManager.removeView(it) } }
        stageView = null
        stageParams = null
        stageActive = false
        panelContainer?.let { pc ->
            panelGlobalLayoutListener?.let { listener ->
                if (pc.viewTreeObserver.isAlive) {
                    pc.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                }
            }
            runCatching { windowManager.removeView(pc) }
        }
        panelGlobalLayoutListener = null
        panelLifecycle?.onDestroy()
        panelComposeView = null
        panelContainer = null
        panelLifecycle = null
        panelParams = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.genui.learn.overlay.START"
        const val ACTION_STOP = "com.genui.learn.overlay.STOP"
        const val ACTION_CAPTURE_REGION = "com.genui.learn.overlay.CAPTURE_REGION"
        private const val CHANNEL_ID = "lumina_overlay_channel"
        private const val NOTIF_ID = 4201
    }
}
