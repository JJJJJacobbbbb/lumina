package com.genui.learn.core.genui

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebMessagePortCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.genui.learn.core.design.LocalCompactMode
import com.genui.learn.core.design.LocalDrawerGestureLock
import com.genui.learn.core.design.LocalFontScale
import com.genui.learn.core.design.LocalLuminaPalette
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private const val KATEX_ORIGIN = "https://appassets.androidplatform.net"
private const val KATEX_SHELL_PATH = "/katex-shell.html"

/**
 * WebView subclass that cooperates with parent Compose LazyColumn and ModalNavigationDrawer:
 * - Tracks inner CSS container horizontal overflow ([hasHorizontalOverflow]) reported by JS,
 *   because Android WebView.canScrollHorizontally only checks the root document viewport.
 * - Acquires [onInteractionChange] (DrawerGestureLock) and claims horizontal drags so wide
 *   KaTeX formulas scroll smoothly without triggering the navigation drawer or blocking chat scroll.
 */
internal class TouchFriendlyWebView(context: Context) : WebView(context) {
    @Volatile
    var hasHorizontalOverflow: Boolean = false

    var onInteractionChange: ((Boolean) -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private var dragAxis = 0 // 0 = undecided, 1 = horizontal, 2 = vertical
    private var interactionActive = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(8f)

    init {
        isFocusable = false
        isFocusableInTouchMode = false
    }

    override fun requestRectangleOnScreen(rectangle: android.graphics.Rect?, immediate: Boolean): Boolean {
        return false
    }

    private fun setInteraction(active: Boolean) {
        if (interactionActive != active) {
            interactionActive = active
            onInteractionChange?.invoke(active)
        }
    }

    fun resetInteraction() {
        dragAxis = 0
        setInteraction(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val canScrollX = hasHorizontalOverflow || canScrollHorizontally(1) || canScrollHorizontally(-1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragAxis = 0
                if (canScrollX) {
                    setInteraction(true)
                }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragAxis == 0) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dx > touchSlop * 0.5f || dy > touchSlop * 0.5f) {
                        if (dx > dy * 1.15f && canScrollX) {
                            dragAxis = 1
                            setInteraction(true)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        } else {
                            dragAxis = 2
                            setInteraction(false)
                            parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                } else if (dragAxis == 1) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else {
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
        resetInteraction()
        super.onDetachedFromWindow()
    }
}

/**
 * Reusable pool of pre-loaded KaTeX WebViews.
 * Each pooled WebView loads katex.min.css + katex.min.js + fonts ONCE and renders subsequent
 * formulas via evaluateJavascript("window.renderLatex(...)") in ~2–5ms with zero page reload.
 */
object KatexWebViewPool {
    private const val MAX_POOL_SIZE = 8
    private val pool = ArrayDeque<KatexHostView>()
    private val tokenGen = AtomicInteger(1)

    @Volatile
    private var cachedAssetLoader: WebViewAssetLoader? = null

    private fun assetLoader(appContext: Context): WebViewAssetLoader =
        cachedAssetLoader ?: synchronized(this) {
            cachedAssetLoader ?: WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
                .build()
                .also { cachedAssetLoader = it }
        }

    fun prewarm(context: Context, count: Int = 2) {
        val appCtx = context.applicationContext
        while (pool.size < count.coerceAtMost(MAX_POOL_SIZE)) {
            pool.addLast(KatexHostView(appCtx, assetLoader(appCtx)))
        }
    }

    internal fun acquire(context: Context): KatexHostView {
        val host = if (pool.isNotEmpty()) {
            pool.removeLast()
        } else {
            val appCtx = context.applicationContext
            KatexHostView(appCtx, assetLoader(appCtx))
        }
        host.attachContext(context)
        return host
    }

    internal fun release(host: KatexHostView) {
        host.detachAndClear()
        if (pool.size < MAX_POOL_SIZE) {
            pool.addLast(host)
        } else {
            host.destroy()
        }
    }

    internal fun nextToken(): Int = tokenGen.incrementAndGet()
}

@SuppressLint("SetJavaScriptEnabled")
internal class KatexHostView(
    private val appContext: Context,
    private val assetLoader: WebViewAssetLoader,
) {
    private val ctxWrapper = MutableContextWrapper(appContext)
    val webView: TouchFriendlyWebView = TouchFriendlyWebView(ctxWrapper)

    private var isReady = false
    private var activeToken = 0
    private data class PendingLatex(val latex: String, val fgHex: String, val tok: Int, val compact: Boolean, val fontScale: Float)
    private var pendingCall: PendingLatex? = null
    private var heightCallback: ((Int) -> Unit)? = null

    init {
        webView.apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = WebView.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                textZoom = 100
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val uri = request.url
                    if (uri.host == "appassets.androidplatform.net" && uri.scheme == "https") {
                        if (uri.path == KATEX_SHELL_PATH) {
                            return WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Cache-Control" to "no-store"),
                                ByteArrayInputStream(KATEX_SHELL_HTML.toByteArray(Charsets.UTF_8)),
                            )
                        }
                        return assetLoader.shouldInterceptRequest(uri)
                    }
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        403,
                        "Blocked",
                        emptyMap(),
                        ByteArrayInputStream(ByteArray(0)),
                    )
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    setupMessageChannel(view)
                }
            }
            loadUrl("$KATEX_ORIGIN$KATEX_SHELL_PATH")
        }
    }

    fun attachContext(context: Context) {
        ctxWrapper.baseContext = context
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.setBackgroundColor(AndroidColor.TRANSPARENT)
    }

    fun render(latex: String, fgHex: String, compact: Boolean, fontScale: Float = 1.0f, onHeight: (Int) -> Unit) {
        val tok = KatexWebViewPool.nextToken()
        activeToken = tok
        heightCallback = onHeight
        webView.hasHorizontalOverflow = false
        if (isReady) {
            invokeRenderJs(latex, fgHex, tok, compact, fontScale)
        } else {
            pendingCall = PendingLatex(latex, fgHex, tok, compact, fontScale)
        }
    }

    fun detachAndClear() {
        activeToken = 0
        pendingCall = null
        heightCallback = null
        webView.hasHorizontalOverflow = false
        webView.resetInteraction()
        webView.onInteractionChange = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        if (isReady) {
            webView.evaluateJavascript("window.clearLatex && window.clearLatex();", null)
        }
        ctxWrapper.baseContext = appContext
    }

    fun destroy() {
        detachAndClear()
        webView.stopLoading()
        webView.destroy()
    }

    private fun invokeRenderJs(latex: String, fgHex: String, tok: Int, compact: Boolean, fontScale: Float) {
        val safeTex = Json.encodeToString(latex).replace("</", "<\\/")
        val safeFg = Json.encodeToString(fgHex)
        val scale = (if (compact) 0.84f else 1.0f) * fontScale.coerceIn(0.80f, 1.30f)
        val padV = if (compact) 8 else 16
        webView.evaluateJavascript("window.renderLatex($safeTex, $safeFg, $tok, $scale, $padV);", null)
    }

    private fun setupMessageChannel(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.CREATE_WEB_MESSAGE_CHANNEL) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.POST_WEB_MESSAGE)
        ) return
        val channel = WebViewCompat.createWebMessageChannel(view)
        channel[0].setWebMessageCallback(object : WebMessagePortCompat.WebMessageCallbackCompat() {
            override fun onMessage(port: WebMessagePortCompat, message: WebMessageCompat?) {
                val raw = message?.data ?: return
                try {
                    val obj = Json.parseToJsonElement(raw).jsonObject
                    if (obj["ready"]?.jsonPrimitive?.booleanOrNull == true) {
                        isReady = true
                        pendingCall?.let { p ->
                            pendingCall = null
                            if (p.tok == activeToken) {
                                invokeRenderJs(p.latex, p.fgHex, p.tok, p.compact, p.fontScale)
                            }
                        }
                        return
                    }
                    val tok = obj["token"]?.jsonPrimitive?.intOrNull ?: return
                    if (tok != activeToken) return
                    obj["canScrollX"]?.jsonPrimitive?.booleanOrNull?.let { canScroll ->
                        webView.hasHorizontalOverflow = canScroll
                    }
                    val h = obj["height"]?.jsonPrimitive?.intOrNull
                    if (h != null && h > 0) {
                        heightCallback?.invoke(h)
                    }
                } catch (_: Exception) {
                }
            }
        })
        WebViewCompat.postWebMessage(
            view,
            WebMessageCompat("init", arrayOf(channel[1])),
            Uri.parse(KATEX_ORIGIN),
        )
    }
}

private val KATEX_SHELL_HTML = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; font-src 'self' data:;" />
<link rel="stylesheet" href="/assets/genui/libs/katex.min.css" />
<style>
* { box-sizing: border-box; }
html, body, #math-wrap, #math, .katex-display {
  background: transparent !important;
  background-color: transparent !important;
}
html, body {
  margin: 0; padding: 0;
  width: 100%;
  overflow-x: hidden;
  overflow-y: visible;
}
#math-wrap {
  width: 100%;
  display: flex;
  align-items: center;
  padding: 16px 4px;
  overflow-x: auto;
  overflow-y: hidden;
  -webkit-overflow-scrolling: touch;
  touch-action: pan-x pan-y;
  scrollbar-width: none;
}
#math-wrap::-webkit-scrollbar { display: none; }
#math {
  margin: 0 auto;
  min-width: 100%;
  width: max-content;
  flex-shrink: 0;
  text-align: center;
  padding: 0 8px;
}
.katex-display { margin: 0 !important; text-align: center !important; position: relative; }
.katex-display > .katex { display: inline-flex !important; align-items: center; justify-content: center; gap: 1.2em; text-align: center !important; white-space: nowrap; }
.katex-display > .katex > .katex-html > .tag { position: static !important; margin-left: 0.4em !important; flex-shrink: 0; }
.katex { font-size: 1.0em; line-height: 1.35; }
</style>
<script src="/assets/genui/libs/katex.min.js"></script>
</head>
<body>
<div id="math-wrap"><div id="math"></div></div>
<script>
(function() {
  var wrap = document.getElementById('math-wrap');
  var el = document.getElementById('math');
  var port = null;
  var currentToken = 0;
  var currentPadV = 16;
  function report(tok) {
    if (!port || tok !== currentToken) return;
    var mathH = el ? Math.ceil(el.getBoundingClientRect().height) : 0;
    var h = mathH > 0 ? (mathH + currentPadV * 2 + 2) : 0;
    var canScrollX = wrap ? (wrap.scrollWidth > wrap.clientWidth + 2) : false;
    if (h > 0) port.postMessage(JSON.stringify({ token: tok, height: h, canScrollX: canScrollX }));
  }
  window.renderLatex = function(rawTex, fg, tok, scale, padV) {
    currentToken = tok;
    currentPadV = (typeof padV === 'number') ? padV : 16;
    var sc = (typeof scale === 'number') ? scale : 1.0;
    document.body.style.color = fg;
    el.style.color = fg;
    el.style.fontSize = sc + 'em';
    if (wrap) {
      wrap.style.padding = currentPadV + 'px 4px';
      wrap.scrollLeft = 0;
    }
    var src = String(rawTex || '').replace(/(?<!\\)\\\\(?=[a-zA-Z]{2,})/g, '\\');
    try {
      katex.render(src, el, { displayMode: true, throwOnError: false, strict: false });
    } catch (e) {
      el.textContent = src;
    }
    report(tok);
    requestAnimationFrame(function() { report(tok); });
    if (document.fonts && document.fonts.ready) {
      document.fonts.ready.then(function() { report(tok); });
    }
  };
  window.clearLatex = function() {
    currentToken++;
    el.innerHTML = '';
  };
  window.addEventListener('resize', function() {
    if (currentToken > 0) report(currentToken);
  });
  window.addEventListener('message', function(e) {
    if (e.data === 'init' && e.ports && e.ports[0]) {
      port = e.ports[0];
      port.postMessage(JSON.stringify({ ready: true }));
    }
  });
})();
</script>
</body>
</html>
""".trimIndent()

/**
 * Offline KaTeX block-math renderer backed by [KatexWebViewPool].
 * Zero WebView creation or JS/CSS reload on scroll; renders directly on the chat canvas.
 */
@Composable
fun OfflineKatexBlock(
    latex: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val compact = LocalCompactMode.current
    val fontScale = LocalFontScale.current
    val drawerLock = LocalDrawerGestureLock.current
    val fontScalePct = (fontScale * 100f).toInt()
    val context = LocalContext.current
    val fgHex = remember(palette) { palette.textPrimary.toCssHex() }
    val minH = if (compact) 36 else 48
    val defaultH = if (compact) 46 else 64

    val cacheKey = remember(latex, compact, fontScalePct) {
        (latex.hashCode() * 31 + (if (compact) 17 else 5)) * 31 + fontScalePct
    }
    var heightDp by remember(latex, compact, fontScalePct) {
        mutableIntStateOf(GenUiHeightCache.get(context, cacheKey) ?: defaultH)
    }
    val host = remember { KatexWebViewPool.acquire(context) }

    DisposableEffect(host, drawerLock) {
        var lockHeld = false
        host.webView.onInteractionChange = { active ->
            if (active && !lockHeld) {
                lockHeld = true
                drawerLock?.acquire()
            } else if (!active && lockHeld) {
                lockHeld = false
                drawerLock?.release()
            }
        }
        onDispose {
            if (lockHeld) {
                lockHeld = false
                drawerLock?.release()
            }
            host.webView.onInteractionChange = null
        }
    }

    DisposableEffect(host) {
        onDispose {
            KatexWebViewPool.release(host)
        }
    }

    LaunchedEffect(host, latex, fgHex, compact, fontScalePct) {
        host.render(latex, fgHex, compact, fontScale) { h ->
            val nextH = h.coerceIn(minH, 1200)
            if (abs(nextH - heightDp) >= 2) {
                heightDp = nextH
                GenUiHeightCache.put(context, cacheKey, nextH)
            }
        }
    }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.coerceIn(minH, 1200).dp),
        factory = {
            host.webView.apply { setBackgroundColor(AndroidColor.TRANSPARENT) }
        },
        update = { it.setBackgroundColor(AndroidColor.TRANSPARENT) },
    )
}

private fun androidx.compose.ui.graphics.Color.toCssHex(): String {
    val r = (red * 255f).toInt().coerceIn(0, 255)
    val g = (green * 255f).toInt().coerceIn(0, 255)
    val b = (blue * 255f).toInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(r, g, b)
}
