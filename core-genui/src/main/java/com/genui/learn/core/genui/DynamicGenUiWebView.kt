package com.genui.learn.core.genui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebMessagePortCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.genui.learn.core.design.GenUiThemeCss
import com.genui.learn.core.design.LocalCompactMode
import com.genui.learn.core.design.LocalDrawerGestureLock
import com.genui.learn.core.design.LocalFontScale
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaPalette
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val SANDBOX_ORIGIN = "https://appassets.androidplatform.net"
private const val SANDBOX_RENDER_PATH = "/genui-sandbox.html"

/**
 * Interactive WebView for GenUI HTML components:
 * - Acquires the outer drawer gesture lock on ACTION_DOWN so horizontal slider/canvas drags
 *   never accidentally open the history navigation drawer.
 * - Unconditionally claims horizontal drags (even when overflow-x is hidden) while releasing
 *   clearly vertical drags back to the parent LazyColumn for smooth chat scrolling.
 */
internal class GenUiInteractiveWebView(
    context: Context,
    private val onInteractionChange: (Boolean) -> Unit,
) : WebView(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var dragAxis = 0 // 0 = undecided, 1 = horizontal, 2 = vertical
    private var interactionActive = false

    init {
        isFocusable = false
        isFocusableInTouchMode = false
    }

    override fun requestRectangleOnScreen(rectangle: android.graphics.Rect?, immediate: Boolean): Boolean {
        // Prevent Chromium layout/resize callbacks from yanking the parent LazyColumn scroll position
        return false
    }

    private fun setInteraction(active: Boolean) {
        if (interactionActive != active) {
            interactionActive = active
            onInteractionChange(active)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragAxis = 0
                setInteraction(true)
                // DrawerGestureLock already blocks ModalNavigationDrawer; keep parent vertical scroll unlocked on DOWN
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragAxis == 0) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dx > touchSlop * 0.6f || dy > touchSlop * 0.5f) {
                        if (dx > dy * 1.25f) {
                            dragAxis = 1
                            parent?.requestDisallowInterceptTouchEvent(true)
                        } else {
                            dragAxis = 2
                            parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                } else if (dragAxis == 1) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else if (dragAxis == 2) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragAxis = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                setInteraction(false)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        setInteraction(false)
        super.onDetachedFromWindow()
    }
}

/**
 * Security-hardened, offline-first WebView sandbox for ```genui-html-v1 components.
 * - Blocks ALL external network traffic (only serves local bundled assets).
 * - Disables file/content/DOM storage access.
 * - Exposes ZERO @JavascriptInterface bridges; uses WebMessagePort allowlist (resize, error).
 * - Injects app design-system CSS variables for seamless visual integration.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DynamicGenUiWebView(
    htmlBundle: String,
    title: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val compactMode = LocalCompactMode.current
    val fontScale = LocalFontScale.current
    val drawerLock = LocalDrawerGestureLock.current
    var webLockHeld by remember { mutableStateOf(false) }
    DisposableEffect(drawerLock) {
        onDispose {
            if (webLockHeld) {
                webLockHeld = false
                drawerLock?.release()
            }
        }
    }
    val fontScalePct = (fontScale * 100f).toInt()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cacheKey = remember(htmlBundle, fontScalePct) { (htmlBundle.hashCode() * 31 + 7) * 31 + fontScalePct }
    var contentHeightDp by remember(htmlBundle, fontScalePct) { mutableIntStateOf(GenUiHeightCache.get(context, cacheKey) ?: 220) }
    var runtimeError by remember(htmlBundle) { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var resetNonce by remember { mutableIntStateOf(0) }
    var isPageReady by remember(htmlBundle, resetNonce) { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }

    val fullHtml = remember(htmlBundle, palette, fontScalePct) {
        buildSandboxHtml(htmlBundle, palette, fontScale)
    }
    val htmlRef = remember { AtomicReference(fullHtml) }
    htmlRef.set(fullHtml)

    val assetLoader = remember(context) {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webViewRef?.onPause()
                Lifecycle.Event.ON_RESUME -> webViewRef?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            webViewRef?.apply {
                onPause()
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title?.takeIf { it.isNotBlank() } ?: "",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "重置",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                color = palette.textMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        runtimeError = null
                        isPageReady = false
                        resetNonce++
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (!compactMode) {
                Text(
                    text = "全屏",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    color = palette.textMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { isFullscreen = true }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        if (!isPageReady && runtimeError == null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(1.5.dp),
                color = palette.accent.copy(alpha = 0.50f),
                trackColor = palette.hairline.copy(alpha = 0.20f),
            )
        }

        if (runtimeError != null) {
            Text(
                text = "动态组件运行异常：$runtimeError",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.danger,
                modifier = Modifier.padding(14.dp),
            )
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(contentHeightDp.coerceIn(80, 2400).dp),
                factory = { ctx ->
                    GenUiInteractiveWebView(ctx) { active ->
                        if (active && !webLockHeld) {
                            webLockHeld = true
                            drawerLock?.acquire()
                        } else if (!active && webLockHeld) {
                            webLockHeld = false
                            drawerLock?.release()
                        }
                    }.apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = WebView.OVER_SCROLL_NEVER
                        settings.apply {
                            javaScriptEnabled = true
                            textZoom = 100
                            allowFileAccess = false
                            allowContentAccess = false
                            domStorageEnabled = false
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                val uri = request.url
                                // Strictly allow ONLY local bundled appassets origin
                                if (uri.host == "appassets.androidplatform.net" && uri.scheme == "https") {
                                    if (uri.path == SANDBOX_RENDER_PATH) {
                                        val bytes = htmlRef.get().toByteArray(Charsets.UTF_8)
                                        return WebResourceResponse(
                                            "text/html",
                                            "UTF-8",
                                            200,
                                            "OK",
                                            mapOf("Cache-Control" to "no-store"),
                                            ByteArrayInputStream(bytes),
                                        )
                                    }
                                    return assetLoader.shouldInterceptRequest(uri)
                                }
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    403,
                                    "Blocked by GenUI Sandbox",
                                    emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

                            override fun onPageFinished(view: WebView, url: String?) {
                                isPageReady = true
                                setupMessageChannel(view) { h, err ->
                                    if (h != null) {
                                        val nextH = (h + 8).coerceIn(80, 2400)
                                        if (abs(nextH - contentHeightDp) >= 2) {
                                            contentHeightDp = nextH
                                            GenUiHeightCache.put(context, cacheKey, nextH)
                                        }
                                    }
                                    if (err != null) runtimeError = err
                                }
                            }
                        }
                        val h = fullHtml.hashCode() * 31 + resetNonce
                        tag = h
                        loadUrl("$SANDBOX_ORIGIN$SANDBOX_RENDER_PATH?v=$h")
                        webViewRef = this
                    }
                },
                update = { view ->
                    val h = fullHtml.hashCode() * 31 + resetNonce
                    if (view.tag != h) {
                        view.tag = h
                        view.loadUrl("$SANDBOX_ORIGIN$SANDBOX_RENDER_PATH?v=$h")
                    }
                },
            )
        }
    }

    if (isFullscreen && !compactMode) {
        FullscreenGenUiDialog(
            title = title?.takeIf { it.isNotBlank() } ?: "交互图解",
            fullHtml = fullHtml,
            assetLoader = assetLoader,
            onDismiss = { isFullscreen = false },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FullscreenGenUiDialog(
    title: String,
    fullHtml: String,
    assetLoader: WebViewAssetLoader,
    onDismiss: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    var fsResetNonce by remember { mutableIntStateOf(0) }
    var fsHeightDp by remember { mutableIntStateOf(360) }
    var fsWebViewRef by remember { mutableStateOf<WebView?>(null) }
    val htmlRef = remember { AtomicReference(fullHtml) }
    htmlRef.set(fullHtml)

    DisposableEffect(Unit) {
        onDispose {
            fsWebViewRef?.apply {
                onPause()
                stopLoading()
                destroy()
            }
            fsWebViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.canvas)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "重置",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { fsResetNonce++ }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Text(
                    text = "关闭",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fsHeightDp.coerceIn(280, 3200).dp),
                    factory = { ctx ->
                        GenUiInteractiveWebView(ctx) { }.apply {
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = WebView.OVER_SCROLL_NEVER
                            settings.apply {
                                javaScriptEnabled = true
                                textZoom = 100
                                allowFileAccess = false
                                allowContentAccess = false
                                domStorageEnabled = false
                                    javaScriptCanOpenWindowsAutomatically = false
                                setSupportMultipleWindows(false)
                                cacheMode = WebSettings.LOAD_NO_CACHE
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): WebResourceResponse? {
                                    val uri = request.url
                                    if (uri.host == "appassets.androidplatform.net" && uri.scheme == "https") {
                                        if (uri.path == SANDBOX_RENDER_PATH) {
                                            return WebResourceResponse(
                                                "text/html",
                                                "UTF-8",
                                                200,
                                                "OK",
                                                mapOf("Cache-Control" to "no-store"),
                                                ByteArrayInputStream(htmlRef.get().toByteArray(Charsets.UTF_8)),
                                            )
                                        }
                                        return assetLoader.shouldInterceptRequest(uri)
                                    }
                                    return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

                                override fun onPageFinished(view: WebView, url: String?) {
                                    setupMessageChannel(view) { h, _ ->
                                        if (h != null) {
                                            val nextH = (h + 16).coerceIn(280, 3200)
                                            if (abs(nextH - fsHeightDp) >= 4) fsHeightDp = nextH
                                        }
                                    }
                                }
                            }
                            val h = fullHtml.hashCode() * 31 + fsResetNonce
                            tag = h
                            loadUrl("$SANDBOX_ORIGIN$SANDBOX_RENDER_PATH?fs=$h")
                            fsWebViewRef = this
                        }
                    },
                    update = { view ->
                        val h = fullHtml.hashCode() * 31 + fsResetNonce
                        if (view.tag != h) {
                            view.tag = h
                            view.loadUrl("$SANDBOX_ORIGIN$SANDBOX_RENDER_PATH?fs=$h")
                        }
                    },
                )
            }
        }
    }
}

private fun setupMessageChannel(
    webView: WebView,
    onMessage: (heightDp: Int?, error: String?) -> Unit,
) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.CREATE_WEB_MESSAGE_CHANNEL) ||
        !WebViewFeature.isFeatureSupported(WebViewFeature.POST_WEB_MESSAGE)
    ) return

    val channel = WebViewCompat.createWebMessageChannel(webView)
    val hostPort = channel[0]
    val pagePort = channel[1]
    hostPort.setWebMessageCallback(object : WebMessagePortCompat.WebMessageCallbackCompat() {
        override fun onMessage(port: WebMessagePortCompat, message: WebMessageCompat?) {
            val raw = message?.data ?: return
            try {
                val obj = Json.parseToJsonElement(raw).jsonObject
                when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                    "resize" -> obj["height"]?.jsonPrimitive?.intOrNull?.let { onMessage(it, null) }
                    "error" -> obj["message"]?.jsonPrimitive?.contentOrNull?.let { onMessage(null, it) }
                }
            } catch (_: Exception) {
                // Ignore malformed messages
            }
        }
    })
    WebViewCompat.postWebMessage(
        webView,
        WebMessageCompat("init", arrayOf(pagePort)),
        Uri.parse(SANDBOX_ORIGIN),
    )
}

internal fun buildSandboxHtml(userBundle: String, palette: LuminaPalette, fontScale: Float = 1.0f): String {
    val themeVars = GenUiThemeCss.toCssVariables(palette)
    val scale = fontScale.coerceIn(0.85f, 1.25f)
    val basePx = (13.5f * scale)
    val labelPx = (12.5f * scale)
    val ctrlPx = (13.5f * scale)
    val pillPx = (13f * scale)
    val kpiValPx = (17.5f * scale)
    val captionPx = (12.5f * scale)
    val chevronStroke = if (palette.isDark) "%23A6A29A" else "%23635F57"
    return """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'none';" />
<link rel="stylesheet" href="/assets/genui/libs/katex.min.css" />
<style>
$themeVars
* { box-sizing: border-box; }
html, body {
  margin: 0; padding: 0;
  background: transparent;
  color: var(--ui-fg);
  font-family: var(--ui-font-sans);
  font-size: ${basePx}px;
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
  -webkit-font-smoothing: antialiased;
  overflow-x: hidden;
  overflow-y: hidden;
}
#genui-root {
  padding: 2px 0 8px 0;
  width: 100%;
}
svg { max-width: 100%; height: auto; display: block; }
svg text { font-family: var(--ui-font-sans); }
.chart-title {
  font-size: ${ctrlPx}px;
  font-weight: 500;
  color: var(--ui-fg);
  margin: 14px 0 6px 0;
}
.chart-title:first-child { margin-top: 4px; }
p, .caption, figcaption { margin: 10px 0 0 0; font-size: ${captionPx}px; line-height: 1.6; color: var(--ui-fg-muted); overflow-wrap: anywhere; }
.caption .katex { font-size: 0.94em; }
.caption .katex-display { margin: 5px 0; overflow-x: auto; overflow-y: hidden; }
label { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: ${ctrlPx}px; color: var(--ui-fg-secondary); }
table { width: 100%; border-collapse: collapse; margin: 10px 0; font-size: ${labelPx}px; }
th, td { padding: 7px 9px; border-bottom: 1px solid var(--ui-border); text-align: left; }
th { color: var(--ui-fg-muted); font-weight: 600; background: var(--ui-surface-subtle); }
button, input, select {
  font-family: inherit;
  font-size: ${pillPx}px;
  color: var(--ui-fg);
  background: var(--ui-surface-subtle);
  border: 1px solid var(--ui-border);
  border-radius: 999px;
  padding: 7px 15px;
  min-height: 36px;
  transition: transform 0.12s ease, opacity 0.12s ease, background-color 0.15s ease;
  -webkit-tap-highlight-color: transparent;
}
select {
  width: 100%;
  -webkit-appearance: none;
  appearance: none;
  height: 42px;
  padding: 0 38px 0 16px;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='14' height='14' viewBox='0 0 24 24' fill='none' stroke='$chevronStroke' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpolyline points='6 9 12 15 18 9'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 14px center;
}
button.primary {
  background: var(--ui-fg);
  color: var(--ui-bg);
  border-color: transparent;
  font-weight: 600;
}
button:active {
  transform: scale(0.97);
  opacity: 0.85;
}
input[type="range"] {
  -webkit-appearance: none;
  appearance: none;
  width: 100%;
  height: 30px;
  min-height: 30px;
  border: none;
  border-radius: 0;
  padding: 0;
  margin: 0;
  background: transparent;
  touch-action: none;
  cursor: pointer;
}
input[type="range"]::-webkit-slider-runnable-track {
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(
    to right,
    var(--ui-fg-secondary) 0%,
    var(--ui-fg-secondary) var(--pct, 0%),
    var(--ui-border) var(--pct, 0%),
    var(--ui-border) 100%
  );
}
input[type="range"]::-webkit-slider-thumb {
  -webkit-appearance: none;
  appearance: none;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--ui-fg);
  border: none;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.35);
  margin-top: -7px;
  transition: transform 0.12s ease;
}
input[type="range"]:active::-webkit-slider-thumb {
  transform: scale(1.18);
}
canvas { max-width: 100%; display: block; touch-action: pan-y; }
.stage {
  background: transparent !important;
  border: none !important;
  border-radius: 0 !important;
  padding: 4px 0 !important;
  margin: 10px 0 !important;
  overflow: visible;
}
.legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 14px;
  margin: 6px 0 8px 0;
  font-size: ${labelPx}px;
  color: var(--ui-fg-secondary);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.legend-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  flex-shrink: 0;
}
.kpi-row {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 12px 0;
}
.kpi {
  background: var(--ui-surface-subtle);
  border: 1px solid var(--ui-border);
  border-radius: 14px;
  padding: 11px 15px;
}
.kpi-label {
  font-size: ${labelPx}px;
  font-weight: 400;
  line-height: 1.35;
  color: var(--ui-fg-muted);
  margin-bottom: 4px;
}
.kpi-val {
  font-size: ${kpiValPx}px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--ui-fg);
  font-variant-numeric: tabular-nums;
}
.controls {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 6px 0 12px 0;
}
.control-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.control-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  font-size: ${ctrlPx}px;
  font-weight: 400;
  color: var(--ui-fg-secondary);
}
.control-head > * {
  width: auto !important;
  margin: 0 !important;
}
.control-val {
  font-size: ${ctrlPx}px;
  font-weight: 500;
  color: var(--ui-fg);
  background: transparent !important;
  border: none !important;
  padding: 0 !important;
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
  text-align: right;
}
.pill-group {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pill {
  padding: 6px 14px;
  min-height: 34px;
  border-radius: 999px;
  font-size: ${pillPx}px;
  font-weight: 500;
  background: var(--ui-surface-subtle);
  color: var(--ui-fg-secondary);
  border: 1px solid var(--ui-border);
}
.pill.active {
  background: var(--ui-fg);
  color: var(--ui-bg);
  border-color: var(--ui-fg);
  font-weight: 600;
}
</style>
<script>
(function() {
  if (typeof CanvasRenderingContext2D === 'undefined') return;
  function resolveCssColor(val) {
    if (typeof val !== 'string') return val;
    var trimmed = val.trim();
    if (trimmed.indexOf('var(') === -1) return val;
    var cs = getComputedStyle(document.documentElement);
    return trimmed.replace(/var\(\s*(--[a-zA-Z0-9_-]+)\s*(?:,\s*([^)]+))?\)/g, function(_, name, fallback) {
      var resolved = (cs.getPropertyValue(name) || '').trim();
      return resolved || (fallback ? fallback.trim() : '#888888');
    });
  }
  ['fillStyle', 'strokeStyle', 'shadowColor'].forEach(function(prop) {
    var desc = Object.getOwnPropertyDescriptor(CanvasRenderingContext2D.prototype, prop);
    if (desc && desc.set && desc.get) {
      Object.defineProperty(CanvasRenderingContext2D.prototype, prop, {
        configurable: true,
        enumerable: true,
        get: function() { return desc.get.call(this); },
        set: function(v) { desc.set.call(this, resolveCssColor(v)); }
      });
    }
  });
})();
</script>
<script src="/assets/genui/libs/katex.min.js"></script>
<script src="/assets/genui/libs/chart.umd.min.js"></script>
<script src="/assets/genui/libs/three.min.js"></script>
</head>
<body>
<div id="genui-root">$userBundle</div>
<script>
(function() {
  let hostPort = null;
  const root = document.getElementById('genui-root');
  function send(obj) {
    if (hostPort) {
      try { hostPort.postMessage(JSON.stringify(obj)); } catch (_) {}
    }
  }
  function renderKatexInTree(container) {
    if (!container || typeof katex === 'undefined') return;
    const skipTags = { SCRIPT: 1, STYLE: 1, SVG: 1, CANVAS: 1, CODE: 1, PRE: 1, TEXTAREA: 1 };
    const mathRe = /\$\$([\s\S]+?)\$\$|\\\\?\[([\s\S]+?)\\\\?\]|\\\\?\(([\s\S]+?)\\\\?\)|\$(?!\s)([^$\n]+?)(?<!\s)\$/g;
    function normalizeTex(tex, display) {
      let out = tex.replace(/(?<!\\)\\\\(?=[a-zA-Z]{2,})/g, '\\');
      if (!display && out.indexOf('\\begin{') === -1) {
        out = out.replace(/(?<!\\)\\\\([{}|,;!:])/g, '\\$1');
      }
      return out;
    }
    const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT, {
      acceptNode: function(node) {
        if (!node.nodeValue || (node.nodeValue.indexOf('$') === -1 && node.nodeValue.indexOf('\\(') === -1 && node.nodeValue.indexOf('\\[') === -1)) {
          return NodeFilter.FILTER_REJECT;
        }
        let p = node.parentElement;
        while (p) {
          if (skipTags[p.tagName] || (p.classList && p.classList.contains('katex'))) return NodeFilter.FILTER_REJECT;
          p = p.parentElement;
        }
        return NodeFilter.FILTER_ACCEPT;
      }
    });
    const targets = [];
    let cur;
    while ((cur = walker.nextNode())) targets.push(cur);
    targets.forEach(function(textNode) {
      const str = textNode.nodeValue;
      mathRe.lastIndex = 0;
      let match, lastIdx = 0;
      const frag = document.createDocumentFragment();
      let changed = false;
      while ((match = mathRe.exec(str)) !== null) {
        changed = true;
        if (match.index > lastIdx) frag.appendChild(document.createTextNode(str.slice(lastIdx, match.index)));
        const display = !!(match[1] || match[2]);
        const tex = (match[1] || match[2] || match[3] || match[4] || '').trim();
        const span = document.createElement('span');
        try {
          span.innerHTML = katex.renderToString(normalizeTex(tex, display), { displayMode: display, throwOnError: false, strict: false });
        } catch (_) {
          span.textContent = match[0];
        }
        frag.appendChild(span);
        lastIdx = mathRe.lastIndex;
      }
      if (changed) {
        if (lastIdx < str.length) frag.appendChild(document.createTextNode(str.slice(lastIdx)));
        textNode.parentNode.replaceChild(frag, textNode);
      }
    });
  }
  function reportHeight() {
    const rootH = root ? Math.ceil(root.getBoundingClientRect().height) : 0;
    const h = Math.max(rootH, Math.ceil(document.body.scrollHeight));
    if (h > 0) send({ type: 'resize', height: h });
  }
  function syncRangeTrack(el) {
    if (!el || el.tagName !== 'INPUT' || el.type !== 'range') return;
    const min = parseFloat(el.min === '' ? '0' : el.min);
    const max = parseFloat(el.max === '' ? '100' : el.max);
    const val = parseFloat(el.value === '' ? String(min) : el.value);
    const pct = (max > min) ? Math.max(0, Math.min(100, ((val - min) / (max - min)) * 100)) : 0;
    el.style.setProperty('--pct', pct.toFixed(2) + '%');
  }
  function syncAllRanges(container) {
    if (!container) return;
    const list = container.querySelectorAll('input[type="range"]');
    for (let i = 0; i < list.length; i++) syncRangeTrack(list[i]);
  }
  if (root) {
    root.addEventListener('input', function(e) { syncRangeTrack(e.target); }, true);
    root.addEventListener('change', function(e) { syncRangeTrack(e.target); }, true);
  }
  function normalizeGenUiLayout(container) {
    if (!container) return;
    var kpiRows = container.querySelectorAll('.kpi-row');
    for (var i = 0; i < kpiRows.length; i++) {
      var kr = kpiRows[i];
      var cards = kr.children;
      if (cards.length === 2 || cards.length === 4) {
        kr.style.setProperty('display', 'grid', 'important');
        kr.style.setProperty('grid-template-columns', 'repeat(2, minmax(0, 1fr))', 'important');
        kr.style.setProperty('gap', '8px', 'important');
      } else {
        kr.style.setProperty('display', 'flex', 'important');
        kr.style.setProperty('flex-direction', 'column', 'important');
        kr.style.setProperty('gap', '8px', 'important');
      }
      for (var j = 0; j < cards.length; j++) {
        cards[j].style.setProperty('min-width', '0', 'important');
        cards[j].style.setProperty('background', 'var(--ui-surface-subtle)', 'important');
        cards[j].style.setProperty('border', '1px solid var(--ui-border)', 'important');
        cards[j].style.setProperty('border-radius', '14px', 'important');
        cards[j].style.setProperty('padding', '11px 15px', 'important');
      }
    }
    var controlRows = container.querySelectorAll('.control-row, .controls > div');
    for (var k = 0; k < controlRows.length; k++) {
      var cr = controlRows[k];
      if (cr.getAttribute('data-lumina-ctrl') === '1') continue;
      var directRange = null;
      var hasHead = false;
      var others = [];
      for (var c = 0; c < cr.children.length; c++) {
        var ch = cr.children[c];
        if (ch.classList && ch.classList.contains('control-head')) {
          hasHead = true;
        } else if (!directRange && ch.tagName === 'INPUT' && ch.type === 'range') {
          directRange = ch;
        } else {
          others.push(ch);
        }
      }
      if (directRange && !hasHead && others.length >= 2) {
        var head = document.createElement('div');
        head.className = 'control-head';
        for (var m = 0; m < others.length; m++) {
          if (m === others.length - 1 && others[m].tagName !== 'LABEL') {
            others[m].classList.add('control-val');
          }
          head.appendChild(others[m]);
        }
        cr.insertBefore(head, directRange);
        cr.style.setProperty('display', 'flex', 'important');
        cr.style.setProperty('flex-direction', 'column', 'important');
        cr.style.setProperty('gap', '2px', 'important');
        cr.setAttribute('data-lumina-ctrl', '1');
      }
    }
    var svgTexts = container.querySelectorAll('svg text');
    for (var s = 0; s < svgTexts.length; s++) {
      var st = svgTexts[s];
      if (st.getAttribute('data-lumina-fs') === '1') continue;
      var fsAttr = parseFloat(st.getAttribute('font-size') || '');
      if (!isNaN(fsAttr) && fsAttr > 0 && fsAttr < 11.5) {
        st.setAttribute('font-size', '11.5');
      }
      st.setAttribute('data-lumina-fs', '1');
    }
  }
  normalizeGenUiLayout(root);
  syncAllRanges(root);
  renderKatexInTree(root);
  if (typeof MutationObserver !== 'undefined' && root) {
    let mathTimer = null;
    new MutationObserver(function() {
      clearTimeout(mathTimer);
      mathTimer = setTimeout(function() { normalizeGenUiLayout(root); syncAllRanges(root); renderKatexInTree(root); reportHeight(); }, 80);
    }).observe(root, { childList: true, subtree: true, characterData: true });
  }
  window.addEventListener('message', function(e) {
    if (e.data === 'init' && e.ports && e.ports[0]) {
      hostPort = e.ports[0];
      reportHeight();
    }
  });
  window.addEventListener('error', function(e) {
    send({ type: 'error', message: String(e.message || 'Script error') });
  });
  if (typeof ResizeObserver !== 'undefined') {
    const ro = new ResizeObserver(reportHeight);
    ro.observe(document.body);
    if (root) ro.observe(root);
  }
  if (document.fonts && document.fonts.ready) {
    document.fonts.ready.then(reportHeight);
  }
  window.addEventListener('load', function() {
    window.dispatchEvent(new Event('resize'));
    reportHeight();
  });
  setTimeout(function() {
    window.dispatchEvent(new Event('resize'));
    reportHeight();
  }, 120);
  setTimeout(reportHeight, 450);
  setTimeout(reportHeight, 1000);
})();
</script>
</body>
</html>
    """.trimIndent()
}
