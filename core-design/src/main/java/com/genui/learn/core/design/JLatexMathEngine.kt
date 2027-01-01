package com.genui.learn.core.design

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import ru.noties.jlatexmath.JLatexMathAndroid
import ru.noties.jlatexmath.JLatexMathDrawable
import java.util.concurrent.atomic.AtomicBoolean

private val jlatexInitialized = AtomicBoolean(false)

/**
 * Initializes the JLaTeXMath Android asset/font loader once per process.
 * Safe to call multiple times from Application.onCreate() or Compose.
 */
fun initMathEngine(context: Context) {
    if (jlatexInitialized.compareAndSet(false, true)) {
        runCatching {
            JLatexMathAndroid.init(context.applicationContext)
        }.onFailure {
            jlatexInitialized.set(false)
        }
    }
}

internal fun isMathEngineReady(): Boolean = jlatexInitialized.get()

private val drawableCache = object : LruCache<String, JLatexMathDrawable>(256) {}

internal fun Char.isCjkChar(): Boolean {
    val code = this.code
    return code in 0x4E00..0x9FFF ||
        code in 0x3400..0x4DBF ||
        code in 0x3000..0x303F ||
        code in 0xFF00..0xFFEF ||
        code in 0x3040..0x30FF ||
        code in 0xAC00..0xD7AF
}

internal fun String.containsCjk(): Boolean = any { it.isCjkChar() }

/**
 * Normalizes common LLM LaTeX syntax variations into clean TeX accepted by JLaTeXMath.
 */
internal fun normalizeLatexForJLatexMath(raw: String): String {
    var s = raw.trim()
    // Strip accidental outer delimiters
    if (s.startsWith("$$") && s.endsWith("$$") && s.length > 4) {
        s = s.substring(2, s.length - 2).trim()
    } else if (s.startsWith("\\[") && s.endsWith("\\]") && s.length > 4) {
        s = s.substring(2, s.length - 2).trim()
    } else if (s.startsWith("\\(") && s.endsWith("\\)") && s.length > 4) {
        s = s.substring(2, s.length - 2).trim()
    } else if (s.startsWith("$") && s.endsWith("$") && s.length > 2) {
        s = s.substring(1, s.length - 1).trim()
    }

    // JLaTeXMath compatibility shims
    s = s
        .replace("\\bm{", "\\mathbf{")
        .replace("\\boldsymbol{", "\\mathbf{")
        .replace("\\operatorname{", "\\mathrm{")
        .replace("\\implies", "\\Rightarrow")
        .replace("\\iff", "\\Leftrightarrow")
        .replace("\\lt", "<")
        .replace("\\gt", ">")
        .replace("∞", "\\infty ")
        .replace("π", "\\pi ")
        .replace("θ", "\\theta ")
        .replace("α", "\\alpha ")
        .replace("β", "\\beta ")
        .replace("γ", "\\gamma ")
        .replace("δ", "\\delta ")
        .replace("ε", "\\varepsilon ")
        .replace("λ", "\\lambda ")
        .replace("μ", "\\mu ")
        .replace("σ", "\\sigma ")
        .replace("ω", "\\omega ")
        .replace("Ω", "\\Omega ")
        .replace("Δ", "\\Delta ")
        .replace("Σ", "\\Sigma ")
        .replace("Φ", "\\Phi ")
        .replace("φ", "\\phi ")
        .replace("ψ", "\\psi ")
        .replace("τ", "\\tau ")
        .replace("ρ", "\\rho ")
        .replace("η", "\\eta ")
        .replace("≥", "\\ge ")
        .replace("≤", "\\le ")
        .replace("≠", "\\ne ")
        .replace("≈", "\\approx ")
        .replace("×", "\\times ")
        .replace("·", "\\cdot ")
        .replace("±", "\\pm ")
        .replace("∂", "\\partial ")
        .replace("∇", "\\nabla ")
        .replace("∫", "\\int ")
        .replace("∮", "\\oint ")
        .replace("∑", "\\sum ")
        .replace("∏", "\\prod ")
        .replace("→", "\\to ")
        .replace("⇒", "\\Rightarrow ")
        .replace("∈", "\\in ")
        .replace("²", "^2")
        .replace("³", "^3")
        .replace("−", "-")

    // Handle bare `e^(...)` -> `e^{...}` when LLM used parens for superscript
    s = Regex("""\^\(([^()]+)\)""").replace(s) { m -> "^{${m.groupValues[1]}}" }

    return s.trim()
}

/**
 * Renders a LaTeX expression into a cached [JLatexMathDrawable] sized to [textSizePx] and tinted
 * with [colorInt]. Returns `null` if the engine is not initialized (e.g. JVM unit tests),
 * if the expression contains CJK glyphs (unsupported by Computer Modern fonts), or if TeX parsing fails.
 */
fun renderJLatexDrawable(
    latex: String,
    textSizePx: Float,
    colorInt: Int,
    align: Int = JLatexMathDrawable.ALIGN_LEFT,
): JLatexMathDrawable? {
    if (!jlatexInitialized.get()) return null
    val normalized = normalizeLatexForJLatexMath(latex)
    if (normalized.isEmpty() || normalized.containsCjk()) return null

    val quantizedSize = textSizePx.coerceIn(10f, 200f).toInt()
    val key = "$normalized|$quantizedSize|$colorInt|$align"
    synchronized(drawableCache) {
        drawableCache.get(key)?.let { return it }
    }

    val built = runCatching {
        JLatexMathDrawable.builder(normalized)
            .textSize(quantizedSize.toFloat())
            .color(colorInt)
            .align(align)
            .fitCanvas(false)
            .build()
            .also { d ->
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                    d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight)
                }
            }
    }.getOrNull() ?: return null

    if (built.intrinsicWidth <= 0 || built.intrinsicHeight <= 0) return null

    synchronized(drawableCache) {
        drawableCache.put(key, built)
    }
    return built
}

internal sealed interface MathSegment {
    data class TextSeg(val text: String) : MathSegment
    data class InlineMathSeg(val latex: String) : MathSegment
    data class DisplayMathSeg(val latex: String) : MathSegment
}

private val explicitMathRegex = Regex(
    """\$\$([\s\S]+?)\$\$""" +
        """|\\\[([\s\S]+?)\\\]""" +
        """|(\\begin\{(?:cases|pmatrix|bmatrix|vmatrix|Bmatrix|Vmatrix|matrix|aligned|align\*?|gathered|gather\*?|split|equation\*?)\}[\s\S]+?\\end\{(?:cases|pmatrix|bmatrix|vmatrix|Bmatrix|Vmatrix|matrix|aligned|align\*?|gathered|gather\*?|split|equation\*?)\})""" +
        """|\\\(([\s\S]+?)\\\)""" +
        """|\$(?!\$)(?!\s)((?:[^$\n\\]|\\.)+?)(?<!\s)\$""",
)

private val latexCommandProbe = Regex("""\\[a-zA-Z]{2,}|\\[,;!]|\\\{|\\\}""")
private val mathScriptProbe = Regex("""[A-Za-z0-9)\]}∫∑∏](\^\{[^}]+\}|\^[(][^)]+[)]|\^[A-Za-z0-9+\-∞*]|_\{[^}]+\}|_[A-Za-z0-9∞](?![A-Za-z0-9_]))""")
private val peelProseRegex = Regex("""^([A-Za-z][A-Za-z0-9\s:.,-]*?\s+)([\\A-Za-z0-9|(\[]+(?:[_^\\].*))$""")

private fun looksLikeBareLatex(s: String): Boolean {
    val t = s.trim()
    if (t.isEmpty() || t.containsCjk()) return false
    if (latexCommandProbe.containsMatchIn(t)) return true
    if (mathScriptProbe.containsMatchIn(t)) return true
    return false
}

/**
 * Splits a non-delimited string that may mix CJK prose with bare LaTeX expressions
 * (e.g. "f_c（截止频率）", "幅频 |H(f)| = 1/\\sqrt{1+(f/f_c)^2}", "canvas label 测试 e^{i\\theta}")
 * into [MathSegment.TextSeg] and [MathSegment.InlineMathSeg] runs.
 */
private fun splitBareMathFromText(chunk: String, out: MutableList<MathSegment>) {
    if (chunk.isEmpty()) return
    if (looksLikeBareLatex(chunk)) {
        out.add(MathSegment.InlineMathSeg(chunk.trim()))
        return
    }
    if (!latexCommandProbe.containsMatchIn(chunk) && !mathScriptProbe.containsMatchIn(chunk)) {
        out.add(MathSegment.TextSeg(chunk))
        return
    }

    // Split along CJK runs vs non-CJK runs; promote non-CJK runs that contain real LaTeX/scripts
    var i = 0
    val n = chunk.length
    while (i < n) {
        if (chunk[i].isCjkChar()) {
            val start = i
            while (i < n && chunk[i].isCjkChar()) i++
            out.add(MathSegment.TextSeg(chunk.substring(start, i)))
        } else {
            val start = i
            while (i < n && !chunk[i].isCjkChar()) i++
            val span = chunk.substring(start, i)
            val trimmed = span.trim()
            if (trimmed.isNotEmpty() && (latexCommandProbe.containsMatchIn(trimmed) || mathScriptProbe.containsMatchIn(trimmed))) {
                // Keep leading/trailing ASCII prose words separate if separated from a single math token
                val leadingSpaces = span.takeWhile { it.isWhitespace() }
                val trailingSpaces = span.takeLastWhile { it.isWhitespace() }
                if (leadingSpaces.isNotEmpty()) out.add(MathSegment.TextSeg(leadingSpaces))
                // If span looks like "canvas label  e^{i\theta}" (plain English words + trailing math token),
                // peel leading pure-word prose so English stays in normal text font.
                val peel = peelProseRegex.find(trimmed)
                if (peel != null && !latexCommandProbe.containsMatchIn(peel.groupValues[1]) && !mathScriptProbe.containsMatchIn(peel.groupValues[1])) {
                    out.add(MathSegment.TextSeg(peel.groupValues[1]))
                    out.add(MathSegment.InlineMathSeg(peel.groupValues[2].trim()))
                } else {
                    out.add(MathSegment.InlineMathSeg(trimmed))
                }
                if (trailingSpaces.isNotEmpty()) out.add(MathSegment.TextSeg(trailingSpaces))
            } else {
                out.add(MathSegment.TextSeg(span))
            }
        }
    }
}

/**
 * Segments a string into prose, inline LaTeX math, and display LaTeX math.
 */
internal fun segmentMathText(raw: String): List<MathSegment> {
    if (raw.isEmpty()) return emptyList()
    val out = ArrayList<MathSegment>()
    var cursor = 0
    for (m in explicitMathRegex.findAll(raw)) {
        if (m.range.first > cursor) {
            splitBareMathFromText(raw.substring(cursor, m.range.first), out)
        }
        val g1 = m.groups[1]?.value // $$...$$
        val g2 = m.groups[2]?.value // \[...\]
        val g3 = m.groups[3]?.value // \begin{env}...\end{env}
        val g4 = m.groups[4]?.value // \(...\)
        val g5 = m.groups[5]?.value // $...$
        when {
            g1 != null -> out.add(MathSegment.DisplayMathSeg(g1.trim()))
            g2 != null -> out.add(MathSegment.DisplayMathSeg(g2.trim()))
            g3 != null -> out.add(MathSegment.DisplayMathSeg(g3.trim()))
            g4 != null -> out.add(MathSegment.InlineMathSeg(g4.trim()))
            g5 != null -> out.add(MathSegment.InlineMathSeg(g5.trim()))
        }
        cursor = m.range.last + 1
    }
    if (cursor < raw.length) {
        splitBareMathFromText(raw.substring(cursor), out)
    }
    return out
}

/**
 * Builds an [InlineTextContent] that draws a [JLatexMathDrawable] crisply inline inside Compose Text.
 * Automatically scales down proportionally if the formula exceeds [maxWidthPx].
 */
fun buildInlineMathContent(
    drawable: JLatexMathDrawable,
    density: Density,
    maxWidthPx: Float = 960f,
): InlineTextContent {
    val rawW = drawable.intrinsicWidth.toFloat().coerceAtLeast(1f)
    val rawH = drawable.intrinsicHeight.toFloat().coerceAtLeast(1f)
    val scale = if (rawW > maxWidthPx) maxWidthPx / rawW else 1f
    val drawW = rawW * scale
    val drawH = rawH * scale
    val widthSp = with(density) { (drawW + 2f).toSp() }
    val heightSp = with(density) { (drawH + 2f).toSp() }
    return InlineTextContent(
        placeholder = Placeholder(
            width = widthSp,
            height = heightSp,
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
        ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                val s = (size.width / rawW).coerceAtMost(size.height / rawH).coerceAtMost(1f)
                val dx = (size.width - rawW * s) * 0.5f
                val dy = (size.height - rawH * s) * 0.5f
                nc.translate(dx, dy)
                if (s < 0.999f) nc.scale(s, s)
                drawable.draw(nc)
                nc.restore()
            }
        }
    }
}

/**
 * Native Compose display-math block powered by JLaTeXMath-Android (zero WebView).
 * Horizontally scrollable for wide equations/matrices and automatically themed to [color].
 */
@Composable
fun MathDisplayBlock(
    latex: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 16.sp,
    color: Color = Color.Unspecified,
) {
    val context = LocalContext.current
    initMathEngine(context)
    val density = LocalDensity.current
    val resolvedColor = when {
        color != Color.Unspecified -> color
        LocalTextStyle.current.color != Color.Unspecified -> LocalTextStyle.current.color
        else -> LocalContentColor.current
    }
    val textSizePx = with(density) {
        (if (fontSize.isSpecified) fontSize else 16.sp).toPx() * 1.15f
    }
    val drawable = remember(latex, textSizePx, resolvedColor) {
        renderJLatexDrawable(
            latex = latex,
            textSizePx = textSizePx,
            colorInt = resolvedColor.toArgb(),
            align = JLatexMathDrawable.ALIGN_CENTER,
        )
    }

    if (drawable != null) {
        val wDp = with(density) { drawable.intrinsicWidth.toDp() }
        val hDp = with(density) { drawable.intrinsicHeight.toDp() }
        Box(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .width(wDp + 4.dp)
                    .height(hDp + 4.dp),
            ) {
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    nc.save()
                    nc.translate(2f, 2f)
                    drawable.draw(nc)
                    nc.restore()
                }
            }
        }
    } else {
        MathRichTextFallback(
            text = latex,
            modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = resolvedColor,
            style = LocalTextStyle.current.copy(fontSize = fontSize),
        )
    }
}
