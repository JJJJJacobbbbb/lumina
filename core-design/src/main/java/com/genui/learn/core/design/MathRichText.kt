package com.genui.learn.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import android.graphics.Canvas
import android.graphics.Paint
import android.util.LruCache
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import ru.noties.jlatexmath.JLatexMathDrawable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

private val uniSubMap = mapOf(
    '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
    '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
    'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ',
    'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ', 'p' to 'ₚ', 'r' to 'ᵣ',
    's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ',
)
private val uniSubValues = uniSubMap.values.toSet()

private val canvasSegmentCache = object : LruCache<String, List<MathSegment>>(128) {}

private fun cachedMathSegments(raw: String): List<MathSegment> {
    synchronized(canvasSegmentCache) { canvasSegmentCache.get(raw) }?.let { return it }
    val segments = segmentMathText(raw)
    synchronized(canvasSegmentCache) { canvasSegmentCache.put(raw, segments) }
    return segments
}

private val uniSupMap = mapOf(
    '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
    '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
    'n' to 'ⁿ', 'i' to 'ⁱ', 't' to 'ᵗ', 'x' to 'ˣ', 'y' to 'ʸ', 'k' to 'ᵏ',
)
private val uniSupValues = uniSupMap.values.toSet()

private val mathcalMap = mapOf(
    'L' to "ℒ", 'F' to "ℱ", 'H' to "ℋ", 'E' to "ℰ", 'B' to "ℬ",
    'M' to "ℳ", 'R' to "ℛ", 'O' to "𝒪", 'N' to "𝒩", 'P' to "𝒫",
    'C' to "𝒞", 'D' to "𝒟", 'S' to "𝒮", 'T' to "𝒯", 'G' to "𝒢",
)
private val mathbbMap = mapOf(
    'R' to "ℝ", 'C' to "ℂ", 'Z' to "ℤ", 'N' to "ℕ", 'Q' to "ℚ",
    'E' to "𝔼", 'P' to "ℙ", 'H' to "ℍ",
)

private fun extractBalancedBraceGroup(s: String, start: Int): Pair<String, Int>? {
    var i = start
    while (i < s.length && s[i] == ' ') i++
    if (i >= s.length) return null
    if (s[i] != '{') return null
    var depth = 0
    val contentStart = i + 1
    while (i < s.length) {
        when (s[i]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return s.substring(contentStart, i) to (i + 1)
            }
        }
        i++
    }
    return null
}

private fun extractLatexArg(s: String, start: Int): Pair<String, Int>? {
    extractBalancedBraceGroup(s, start)?.let { return it }
    var i = start
    while (i < s.length && s[i] == ' ') i++
    if (i >= s.length) return null
    return s[i].toString() to (i + 1)
}

private fun replaceSingleArgCommand(input: String, cmd: String, allowBareChar: Boolean = false, transform: (String) -> String): String {
    var s = input
    var guard = 0
    while (guard++ < 40) {
        val idx = s.indexOf(cmd)
        if (idx < 0) break
        val after = idx + cmd.length
        // Avoid matching a prefix of a longer command (e.g. \bar matching \barfoo)
        if (after < s.length && s[after].isLetter()) {
            // Skip past this false match by searching further
            var searchFrom = after
            var foundIdx = -1
            while (searchFrom < s.length) {
                val next = s.indexOf(cmd, searchFrom)
                if (next < 0) break
                val nextAfter = next + cmd.length
                if (nextAfter >= s.length || !s[nextAfter].isLetter()) {
                    foundIdx = next
                    break
                }
                searchFrom = nextAfter
            }
            if (foundIdx < 0) break
            val arg = if (allowBareChar) extractLatexArg(s, foundIdx + cmd.length) else extractBalancedBraceGroup(s, foundIdx + cmd.length)
            if (arg == null) break
            s = s.substring(0, foundIdx) + transform(arg.first) + s.substring(arg.second)
            continue
        }
        val arg = if (allowBareChar) extractLatexArg(s, after) else extractBalancedBraceGroup(s, after)
        if (arg == null) break
        s = s.substring(0, idx) + transform(arg.first) + s.substring(arg.second)
    }
    return s
}

private fun replaceTwoArgCommand(input: String, cmd: String, transform: (String, String) -> String): String {
    var s = input
    var guard = 0
    while (guard++ < 40) {
        val idx = s.indexOf(cmd)
        if (idx < 0) break
        val after = idx + cmd.length
        if (after < s.length && s[after].isLetter()) break
        val first = extractLatexArg(s, after) ?: break
        val second = extractLatexArg(s, first.second) ?: break
        s = s.substring(0, idx) + transform(first.first, second.first) + s.substring(second.second)
    }
    return s
}

private fun replaceLatexSqrt(input: String): String {
    var s = input
    var guard = 0
    while (guard++ < 32) {
        val m = Regex("""\\sqrt\b""").find(s) ?: break
        var pos = m.range.last + 1
        while (pos < s.length && s[pos] == ' ') pos++
        var degree: String? = null
        if (pos < s.length && s[pos] == '[') {
            val close = s.indexOf(']', pos + 1)
            if (close > pos) {
                degree = s.substring(pos + 1, close).trim()
                pos = close + 1
            }
        }
        val arg = extractBalancedBraceGroup(s, pos) ?: break
        val inner = arg.first.trim()
        val prefix = when (degree) {
            null, "", "2" -> "√"
            "3" -> "∛"
            "4" -> "∜"
            else -> degree.map { uniSupMap[it] ?: it }.joinToString("") + "√"
        }
        val body = if (inner.length == 1) inner else "($inner)"
        s = s.substring(0, m.range.first) + "$prefix$body" + s.substring(arg.second)
    }
    return s.replace("\\sqrt", "√")
}

private fun formatLatexEnvironments(input: String): String {
    var s = input
    s = Regex("""\\begin\{cases\}([\s\S]*?)\\end\{cases\}""").replace(s) { m ->
        val rows = m.groupValues[1].trim().split(Regex("""\\\\""")).mapNotNull { row ->
            val clean = row.trim()
            if (clean.isEmpty()) return@mapNotNull null
            val parts = clean.split("&").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) "${parts[0]} (${parts.drop(1).joinToString(", ")})" else parts.firstOrNull()
        }
        "{ ${rows.joinToString(";  ")} }"
    }
    s = Regex("""\\begin\{(p|b|v|B|V)?matrix\}([\s\S]*?)\\end\{(?:p|b|v|B|V)?matrix\}""").replace(s) { m ->
        val kind = m.groupValues[1]
        val (lDel, rDel) = when (kind) {
            "p" -> "(" to ")"
            "v", "V" -> "|" to "|"
            "B" -> "{" to "}"
            else -> "[" to "]"
        }
        val rows = m.groupValues[2].trim().split(Regex("""\\\\""")).mapNotNull { row ->
            val clean = row.trim()
            if (clean.isEmpty()) return@mapNotNull null
            clean.split("&").joinToString(", ") { it.trim() }
        }
        "$lDel${rows.joinToString(";  ")}$rDel"
    }
    s = Regex("""\\begin\{(?:aligned|align\*?|gathered|gather\*?|split|equation\*?)\}([\s\S]*?)\\end\{(?:aligned|align\*?|gathered|gather\*?|split|equation\*?)\}""").replace(s) { m ->
        val rows = m.groupValues[1].trim().split(Regex("""\\\\""")).mapNotNull { row ->
            val clean = row.replace("&", "").trim()
            clean.takeIf { it.isNotEmpty() }
        }
        rows.joinToString("\n")
    }
    return s
}

/**
 * Cleans LaTeX commands, environments, accents, symbols, and optional fractions/scripts.
 * When [keepFractions] is true, `\frac{...}{...}` is preserved (normalized to `\frac`) so
 * [MathRichText] can render true stacked fractions with a horizontal fraction bar.
 * When [keepScripts] is true, `_{...}` / `^{...}` / `_x` / `^x` are preserved so [MathRichText]
 * can render true typographic subscripts and superscripts via `BaselineShift`.
 */
internal fun cleanLatexCore(
    raw: String,
    keepFractions: Boolean,
    keepScripts: Boolean,
): String {
    var s = raw
        .replace("\\(", "").replace("\\)", "")
        .replace("\\[", "").replace("\\]", "")
        .replace("$", "")

    // 1. Environments
    s = formatLatexEnvironments(s)

    // 2. Normalize \dfrac / \tfrac to \frac
    s = s.replace("\\dfrac", "\\frac").replace("\\tfrac", "\\frac")

    // 3. Unwrap color / text / font wrappers
    for (cmd in listOf("\\color", "\\colorbox", "\\textcolor")) {
        s = replaceTwoArgCommand(s, cmd) { _, inner -> inner }
    }
    for (cmd in listOf(
        "\\text", "\\textrm", "\\textbf", "\\textit", "\\mathrm", "\\mathbf", "\\mathit",
        "\\mathsf", "\\mathtt", "\\operatorname", "\\boldsymbol", "\\bm", "\\boxed",
        "\\cancel", "\\mathfrak", "\\mathscr", "\\phantom", "\\hphantom", "\\underbrace", "\\overbrace",
    )) {
        s = replaceSingleArgCommand(s, cmd) { it }
    }
    s = replaceSingleArgCommand(s, "\\mathcal") { inner ->
        val t = inner.trim()
        if (t.length == 1) mathcalMap[t[0]] ?: t else t
    }
    s = replaceSingleArgCommand(s, "\\mathbb") { inner ->
        val t = inner.trim()
        if (t.length == 1) mathbbMap[t[0]] ?: t else t
    }

    // 4. Accents (braced & unbraced)
    s = replaceSingleArgCommand(s, "\\widehat", allowBareChar = true) { "${it.trim()}\u0302" }
    s = replaceSingleArgCommand(s, "\\hat", allowBareChar = true) { "${it.trim()}\u0302" }
    s = replaceSingleArgCommand(s, "\\overline", allowBareChar = true) { "${it.trim()}\u0304" }
    s = replaceSingleArgCommand(s, "\\bar", allowBareChar = true) { "${it.trim()}\u0304" }
    s = replaceSingleArgCommand(s, "\\overrightarrow", allowBareChar = true) { "${it.trim()}\u20D7" }
    s = replaceSingleArgCommand(s, "\\vec", allowBareChar = true) { "${it.trim()}\u20D7" }
    s = replaceSingleArgCommand(s, "\\widetilde", allowBareChar = true) { "${it.trim()}\u0303" }
    s = replaceSingleArgCommand(s, "\\tilde", allowBareChar = true) { "${it.trim()}\u0303" }
    s = replaceSingleArgCommand(s, "\\ddot", allowBareChar = true) { "${it.trim()}\u0308" }
    s = replaceSingleArgCommand(s, "\\dot", allowBareChar = true) { "${it.trim()}\u0307" }
    s = replaceSingleArgCommand(s, "\\underline", allowBareChar = true) { "${it.trim()}\u0332" }

    // 5. Sizing, style directives, spacing, escaped punctuation
    s = Regex("""\\(?:displaystyle|textstyle|scriptstyle|scriptscriptstyle|limits|nolimits|left|right|middle|Biggl|Biggr|biggl|biggr|Bigl|Bigr|bigl|bigr|Bigg|bigg|Big|big|rm|bf|it)\b""").replace(s, "")
    s = s.replace("^{\\circ}", "°")
        .replace("^\\circ", "°")
        .replace("\\degree", "°")
        .replace("\\circ", "°")
        .replace("\\|", "‖")
        .replace("\\{", "{")
        .replace("\\}", "}")
        .replace("\\%", "%")
        .replace("\\&", "&")
        .replace("\\#", "#")
        .replace("\\qquad", "  ")
        .replace("\\quad", " ")
        .replace("\\,", " ")
        .replace("\\;", " ")
        .replace("\\:", " ")
        .replace("\\!", "")
        .replace("\\ ", " ")

    // 6. Standard math function names
    s = Regex("""\\(arcsin|arccos|arctan|sinh|cosh|tanh|log|ln|lg|exp|sin|cos|tan|cot|sec|csc|lim|max|min|sup|inf|arg|det|dim|gcd|deg|bmod|pmod|mod)\b""").replace(s) {
        it.groupValues[1]
    }

    // 7. Greek & math operators (longest first)
    val symbols = listOf(
        "\\leftrightarrow" to "↔", "\\Leftrightarrow" to "⇔",
        "\\rightarrow" to "→", "\\Rightarrow" to "⇒",
        "\\leftarrow" to "←", "\\Leftarrow" to "⇐",
        "\\mapsto" to "↦", "\\implies" to "⇒", "\\iff" to "⇔",
        "\\subseteq" to "⊆", "\\supseteq" to "⊇",
        "\\subset" to "⊂", "\\supset" to "⊃",
        "\\notin" to "∉", "\\varnothing" to "∅", "\\emptyset" to "∅",
        "\\infty" to "∞", "\\approx" to "≈", "\\propto" to "∝",
        "\\simeq" to "≃", "\\cong" to "≅", "\\equiv" to "≡",
        "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥",
        "\\neq" to "≠", "\\ne" to "≠",
        "\\ll" to "≪", "\\gg" to "≫",
        "\\forall" to "∀", "\\exists" to "∃",
        "\\partial" to "∂", "\\nabla" to "∇",
        "\\oint" to "∮", "\\sum" to "∑", "\\prod" to "∏", "\\int" to "∫",
        "\\cdot" to "·", "\\times" to "×", "\\div" to "÷",
        "\\pm" to "±", "\\mp" to "∓",
        "\\oplus" to "⊕", "\\otimes" to "⊗",
        "\\perp" to "⊥", "\\parallel" to "∥", "\\angle" to "∠",
        "\\cup" to "∪", "\\cap" to "∩",
        "\\wedge" to "∧", "\\vee" to "∨", "\\lnot" to "¬", "\\neg" to "¬",
        "\\cdots" to "⋯", "\\ldots" to "…", "\\vdots" to "⋮", "\\ddots" to "⋱", "\\dots" to "…",
        "\\langle" to "⟨", "\\rangle" to "⟩",
        "\\lceil" to "⌈", "\\rceil" to "⌉", "\\lfloor" to "⌊", "\\rfloor" to "⌋",
        "\\dagger" to "†", "\\aleph" to "ℵ", "\\hbar" to "ℏ", "\\ell" to "ℓ",
        "\\Re" to "Re", "\\Im" to "Im", "\\star" to "★", "\\ast" to "∗", "\\bullet" to "•",
        "\\therefore" to "∴", "\\because" to "∵",
        "\\varepsilon" to "ε", "\\epsilon" to "ε",
        "\\varphi" to "φ", "\\phi" to "φ", "\\Phi" to "Φ",
        "\\omega" to "ω", "\\Omega" to "Ω",
        "\\theta" to "θ", "\\Theta" to "Θ",
        "\\Delta" to "Δ", "\\delta" to "δ",
        "\\sigma" to "σ", "\\Sigma" to "Σ",
        "\\alpha" to "α", "\\beta" to "β",
        "\\gamma" to "γ", "\\Gamma" to "Γ",
        "\\lambda" to "λ", "\\Lambda" to "Λ",
        "\\Pi" to "Π", "\\pi" to "π",
        "\\tau" to "τ", "\\mu" to "μ", "\\eta" to "η", "\\rho" to "ρ",
        "\\zeta" to "ζ", "\\kappa" to "κ", "\\nu" to "ν", "\\xi" to "ξ",
        "\\chi" to "χ", "\\iota" to "ι",
        "\\psi" to "ψ", "\\Psi" to "Ψ",
        "\\sim" to "∼",
    )
    for ((k, v) in symbols) {
        s = s.replace(k, v)
    }
    s = Regex("""\\in\b""").replace(s, "∈")
    s = Regex("""\\ni\b""").replace(s, "∋")
    s = Regex("""\\to\b""").replace(s, "→")

    // 8. Roots
    s = replaceLatexSqrt(s)

    // 9. Fractions (only flatten to a/b when keepFractions == false)
    if (!keepFractions) {
        s = replaceTwoArgCommand(s, "\\frac") { numRaw, denRaw ->
            val num = numRaw.trim()
            val den = denRaw.trim()
            val numSimple = num.length <= 2 && num.none { it == ' ' || it == '+' || it == '-' || it == '/' }
            val denSimple = den.length <= 2 && den.none { it == ' ' || it == '+' || it == '-' || it == '/' }
            val nPart = if (numSimple) num else "($num)"
            val dPart = if (denSimple) den else "($den)"
            "$nPart/$dPart"
        }
    }

    // 10. Subscripts & superscripts (only flatten to Unicode when keepScripts == false)
    if (!keepScripts) {
        val subBrace = Regex("""_\{([^{}]+)\}""")
        val subSingle = Regex("""(?<=[A-Za-zΑ-Ωα-ω\)\]])_([0-9a-z])(?![0-9A-Za-z_])""")
        val supBrace = Regex("""\^\{([^{}]+)\}""")
        val supSingle = Regex("""\^([0-9nitxyk+-])""")
        repeat(4) {
            val before = s
            s = subSingle.replace(s) { m -> uniSubMap[m.groupValues[1][0]]?.toString() ?: m.value }
            s = supSingle.replace(s) { m -> uniSupMap[m.groupValues[1][0]]?.toString() ?: m.value }
            s = subBrace.replace(s) { m ->
                val inner = m.groupValues[1].trim()
                if (inner.isNotEmpty() && inner.all { it in uniSubMap || it in uniSubValues }) {
                    inner.map { uniSubMap[it] ?: it }.joinToString("")
                } else {
                    "_$inner"
                }
            }
            s = supBrace.replace(s) { m ->
                val inner = m.groupValues[1].trim()
                if (inner.isNotEmpty() && inner.all { it in uniSupMap || it in uniSupValues }) {
                    inner.map { uniSupMap[it] ?: it }.joinToString("")
                } else {
                    "^($inner)"
                }
            }
            if (s == before) return@repeat
        }
    }

    return s.lines().joinToString("\n") { line ->
        line.replace(Regex(""" {2,}"""), " ").trimEnd()
    }
}

/**
 * Plain Unicode string formatting for Canvas-drawn text (plot axes, 3D axis labels, canvas shapes)
 * and streaming previews where Compose `InlineTextContent` cannot be used.
 */
fun formatMathToPlainUnicode(raw: String): String =
    cleanLatexCore(raw, keepFractions = false, keepScripts = false)

private data class FractionSlot(
    val id: String,
    val num: String,
    val den: String,
)

private data class LimitSlot(
    val id: String,
    val op: String,
    val lower: String,
    val upper: String,
)

private fun parseScriptArg(s: String, idx: Int): Pair<String, Int>? {
    if (idx >= s.length) return null
    extractBalancedBraceGroup(s, idx)?.let { return it.first.trim() to it.second }
    var p = idx
    while (p < s.length && s[p] == ' ') p++
    if (p >= s.length) return null
    // Allow signed single token like -∞ or single char
    if ((s[p] == '-' || s[p] == '+') && p + 1 < s.length) {
        return s.substring(p, p + 2) to (p + 2)
    }
    return s[p].toString() to (p + 1)
}

private fun tryParseStackedLimit(s: String, opIdx: Int): Triple<String, String, Int>? {
    var p = opIdx + 1
    while (p < s.length && s[p] == ' ') p++
    if (p >= s.length) return null
    var lower: String? = null
    var upper: String? = null
    if (s[p] == '_') {
        val a = parseScriptArg(s, p + 1) ?: return null
        lower = a.first
        p = a.second
        while (p < s.length && s[p] == ' ') p++
        if (p < s.length && s[p] == '^') {
            val b = parseScriptArg(s, p + 1) ?: return null
            upper = b.first
            p = b.second
        }
    } else if (s[p] == '^') {
        val a = parseScriptArg(s, p + 1) ?: return null
        upper = a.first
        p = a.second
        while (p < s.length && s[p] == ' ') p++
        if (p < s.length && s[p] == '_') {
            val b = parseScriptArg(s, p + 1) ?: return null
            lower = b.first
            p = b.second
        }
    }
    if (lower != null && upper != null) {
        return Triple(lower, upper, p)
    }
    return null
}

private fun estimateVisualUnits(s: String): Float {
    var units = 0f
    for (ch in s) {
        units += when {
            ch.code > 0x2E80 -> 1.05f // CJK
            ch == ' ' -> 0.35f
            ch in "ilI1.,|:;'!()[]" -> 0.42f
            ch in "mwMW∑∫∇∂Ω" -> 0.85f
            else -> 0.64f
        }
    }
    return units
}

private fun appendRichScripts(
    builder: AnnotatedString.Builder,
    segment: String,
    baseFontSize: TextUnit,
) {
    val scriptSize = if (baseFontSize.isSpecified) baseFontSize * 0.72f else 10.sp
    var i = 0
    val n = segment.length
    while (i < n) {
        val ch = segment[i]
        if (ch == '_' || ch == '^') {
            val isSub = ch == '_'
            val shift = if (isSub) BaselineShift.Subscript else BaselineShift.Superscript
            val braceGrp = extractBalancedBraceGroup(segment, i + 1)
            if (braceGrp != null) {
                val inner = braceGrp.first.trim()
                if (inner.isNotEmpty()) {
                    builder.withStyle(SpanStyle(fontSize = scriptSize, baselineShift = shift)) {
                        appendRichScripts(this, inner, scriptSize)
                    }
                }
                i = braceGrp.second
                continue
            }
            // Single-character unbraced subscript/superscript (guard against snake_case identifiers)
            if (i + 1 < n) {
                val next = segment[i + 1]
                val prev = if (i > 0) segment[i - 1] else ' '
                val afterNext = if (i + 2 < n) segment[i + 2] else ' '
                val isMathSingleSub = isSub &&
                    (prev.isLetterOrDigit() || prev in ")]}∫∑∏") &&
                    (next.isLetterOrDigit() || next in "∞+-") &&
                    !(next.isLetter() && (afterNext.isLetterOrDigit() || afterNext == '_'))
                val isMathSingleSup = !isSub && (next.isLetterOrDigit() || next in "∞+-*′")
                if (isMathSingleSub || isMathSingleSup) {
                    builder.withStyle(SpanStyle(fontSize = scriptSize, baselineShift = shift)) {
                        append(next)
                    }
                    i += 2
                    continue
                }
            }
        }
        builder.append(ch)
        i++
    }
}

private data class MathParsedResult(
    val annotated: AnnotatedString,
    val fractions: List<FractionSlot>,
    val limits: List<LimitSlot>,
)

private fun buildMathAnnotated(
    raw: String,
    baseFontSize: TextUnit,
): MathParsedResult {
    val cleaned = cleanLatexCore(raw, keepFractions = true, keepScripts = true)
    val fractions = mutableListOf<FractionSlot>()
    val limits = mutableListOf<LimitSlot>()
    val annotated = buildAnnotatedString {
        var cursor = 0
        val n = cleaned.length
        val plainBuf = StringBuilder()

        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                appendRichScripts(this, plainBuf.toString(), baseFontSize)
                plainBuf.setLength(0)
            }
        }

        while (cursor < n) {
            if (cleaned.startsWith("\\frac", cursor)) {
                val after = cursor + 5
                val numArg = extractLatexArg(cleaned, after)
                val denArg = if (numArg != null) extractLatexArg(cleaned, numArg.second) else null
                if (numArg != null && denArg != null) {
                    flushPlain()
                    val id = "math_frac_${fractions.size}"
                    val numFlat = cleanLatexCore(numArg.first.trim(), keepFractions = false, keepScripts = true)
                    val denFlat = cleanLatexCore(denArg.first.trim(), keepFractions = false, keepScripts = true)
                    fractions.add(FractionSlot(id, numFlat, denFlat))
                    appendInlineContent(id, "($numFlat/$denFlat)")
                    cursor = denArg.second
                    continue
                }
            }
            val ch = cleaned[cursor]
            if (ch == '∫' || ch == '∮' || ch == '∑' || ch == '∏') {
                val parsedLim = tryParseStackedLimit(cleaned, cursor)
                if (parsedLim != null) {
                    flushPlain()
                    val (low, up, nextPos) = parsedLim
                    val id = "math_lim_${limits.size}"
                    limits.add(LimitSlot(id, ch.toString(), low, up))
                    appendInlineContent(id, "$ch($low..$up)")
                    cursor = nextPos
                    continue
                }
            }
            plainBuf.append(ch)
            cursor++
        }
        flushPlain()
    }
    return MathParsedResult(annotated, fractions, limits)
}

/**
 * Native Jetpack Compose math-aware Text composable:
 * - Renders `\frac{a}{b}` as true vertical stacked fractions with a horizontal bar inline.
 * - Renders subscripts (`f_c`, `SNR_{dB}`, `\sum_{k=1}^n`) and superscripts (`e^{i\pi}`, `e^{-x^2}`)
 *   with true typographic `BaselineShift` for all Unicode characters.
 * - Supports LaTeX environments (`cases`, `pmatrix`/`bmatrix`/`vmatrix`, `aligned`), accents,
 *   Greek letters, math functions, and operators.
 */
@Composable
internal fun MathRichTextFallback(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val baseFontSize = if (style.fontSize.isSpecified) style.fontSize else 14.sp
    val parsed = remember(text, baseFontSize) {
        buildMathAnnotated(text, baseFontSize)
    }

    if (parsed.fractions.isEmpty() && parsed.limits.isEmpty()) {
        Text(
            text = parsed.annotated,
            modifier = modifier,
            color = color,
            style = style,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
    } else {
        val fracFontSize = baseFontSize * 0.80f
        val fracLineHeight = fracFontSize * 1.18f
        val fracStyle = style.copy(
            fontSize = fracFontSize,
            lineHeight = fracLineHeight,
        )
        val limFontSize = baseFontSize * 0.66f
        val limStyle = style.copy(
            fontSize = limFontSize,
            lineHeight = limFontSize * 1.12f,
        )
        val opStyle = style.copy(
            fontSize = baseFontSize * 1.32f,
            lineHeight = baseFontSize * 1.4f,
        )
        val barColor = if (color != Color.Unspecified) color else style.color
        val inlineContent = remember(parsed.fractions, parsed.limits, fracStyle, limStyle, opStyle, barColor) {
            buildMap<String, InlineTextContent> {
                parsed.fractions.forEach { slot ->
                    val numPlain = cleanLatexCore(slot.num, keepFractions = false, keepScripts = false)
                    val denPlain = cleanLatexCore(slot.den, keepFractions = false, keepScripts = false)
                    val maxUnits = maxOf(estimateVisualUnits(numPlain), estimateVisualUnits(denPlain))
                    val widthEm = (maxUnits * 0.86f + 0.65f).coerceIn(1.35f, 16f).em
                    val heightEm = 2.35.em
                    val numAnnotated = buildAnnotatedString { appendRichScripts(this, slot.num, fracFontSize) }
                    val denAnnotated = buildAnnotatedString { appendRichScripts(this, slot.den, fracFontSize) }
                    put(
                        slot.id,
                        InlineTextContent(
                            placeholder = Placeholder(
                                width = widthEm,
                                height = heightEm,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            ),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .width(IntrinsicSize.Max)
                                        .padding(horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = numAnnotated,
                                        style = fracStyle,
                                        color = color,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 1.dp)
                                            .height(1.dp)
                                            .background(
                                                if (barColor != Color.Unspecified) barColor.copy(alpha = 0.85f)
                                                else Color.Gray,
                                            ),
                                    )
                                    Text(
                                        text = denAnnotated,
                                        style = fracStyle,
                                        color = color,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        },
                    )
                }
                parsed.limits.forEach { slot ->
                    val lowPlain = cleanLatexCore(slot.lower, keepFractions = false, keepScripts = false)
                    val upPlain = cleanLatexCore(slot.upper, keepFractions = false, keepScripts = false)
                    val limUnits = maxOf(estimateVisualUnits(lowPlain), estimateVisualUnits(upPlain))
                    val widthEm = (1.15f + limUnits * 0.72f).coerceIn(1.75f, 8f).em
                    val heightEm = 2.25.em
                    val upAnnotated = buildAnnotatedString { appendRichScripts(this, slot.upper, limFontSize) }
                    val lowAnnotated = buildAnnotatedString { appendRichScripts(this, slot.lower, limFontSize) }
                    put(
                        slot.id,
                        InlineTextContent(
                            placeholder = Placeholder(
                                width = widthEm,
                                height = heightEm,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = slot.op,
                                    style = opStyle,
                                    color = color,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Column(
                                    modifier = Modifier.padding(start = 1.dp),
                                    horizontalAlignment = Alignment.Start,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = upAnnotated,
                                        style = limStyle,
                                        color = color,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = lowAnnotated,
                                        style = limStyle,
                                        color = color,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
        Text(
            text = parsed.annotated,
            modifier = modifier,
            color = color,
            style = style,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
            inlineContent = inlineContent,
        )
    }
}


/**
 * Draws math-formatted text directly onto an Android [Canvas] with real typographic subscripts
 * and superscripts (scaled to 72% with vertical baseline offset), supporting LEFT/CENTER/RIGHT align.
 */
internal fun drawMathCanvasTextFallback(
    canvas: Canvas,
    raw: String,
    x: Float,
    y: Float,
    paint: Paint,
) {
    val cleaned = cleanLatexCore(raw, keepFractions = false, keepScripts = true)
    // Parse into (text, scriptMode: 0=normal, -1=sub, 1=sup)
    val runs = ArrayList<Pair<String, Int>>()
    val buf = StringBuilder()
    fun flushNormal() {
        if (buf.isNotEmpty()) {
            runs.add(buf.toString() to 0)
            buf.setLength(0)
        }
    }
    var i = 0
    val n = cleaned.length
    while (i < n) {
        val ch = cleaned[i]
        if (ch == '_' || ch == '^') {
            val mode = if (ch == '_') -1 else 1
            val braceGrp = extractBalancedBraceGroup(cleaned, i + 1)
            if (braceGrp != null) {
                val inner = braceGrp.first.trim()
                if (inner.isNotEmpty()) {
                    flushNormal()
                    runs.add(inner to mode)
                }
                i = braceGrp.second
                continue
            }
            if (i + 1 < n) {
                val next = cleaned[i + 1]
                val prev = if (i > 0) cleaned[i - 1] else ' '
                val afterNext = if (i + 2 < n) cleaned[i + 2] else ' '
                val isMathSingleSub = mode == -1 &&
                    (prev.isLetterOrDigit() || prev in ")]}∫∑∏") &&
                    (next.isLetterOrDigit() || next in "∞+-") &&
                    !(next.isLetter() && (afterNext.isLetterOrDigit() || afterNext == '_'))
                val isMathSingleSup = mode == 1 && (next.isLetterOrDigit() || next in "∞+-*′")
                if (isMathSingleSub || isMathSingleSup) {
                    flushNormal()
                    runs.add(next.toString() to mode)
                    i += 2
                    continue
                }
            }
        }
        buf.append(ch)
        i++
    }
    flushNormal()

    if (runs.isEmpty()) return
    if (runs.size == 1 && runs[0].second == 0) {
        canvas.drawText(runs[0].first, x, y, paint)
        return
    }

    val origSize = paint.textSize
    val origAlign = paint.textAlign
    val subSupSize = origSize * 0.72f

    var totalWidth = 0f
    for ((txt, mode) in runs) {
        paint.textSize = if (mode == 0) origSize else subSupSize
        totalWidth += paint.measureText(txt)
    }
    var curX = when (origAlign) {
        Paint.Align.CENTER -> x - totalWidth * 0.5f
        Paint.Align.RIGHT -> x - totalWidth
        else -> x
    }
    paint.textAlign = Paint.Align.LEFT
    for ((txt, mode) in runs) {
        paint.textSize = if (mode == 0) origSize else subSupSize
        val dy = when (mode) {
            -1 -> origSize * 0.24f
            1 -> -origSize * 0.36f
            else -> 0f
        }
        canvas.drawText(txt, curX, y + dy, paint)
        curX += paint.measureText(txt)
    }
    paint.textSize = origSize
    paint.textAlign = origAlign
}


/**
 * Primary Jetpack Compose math-aware Text composable powered by JLaTeXMath-Android:
 * - Segments prose, inline math (`$...$`, `\(...\)`, bare LaTeX spans), and display math
 *   (`$$...$$`, `\[...\]`, `\begin{cases|pmatrix|aligned|...}`).
 * - Renders true TeX typography (multi-level fractions, radicals, integrals/sums with limits,
 *   matrices, cases, accents, Greek & math fonts) natively onto Canvas with zero WebView.
 * - Automatically falls back to [MathRichTextFallback] when a formula contains CJK characters
 *   or non-standard TeX syntax.
 */
@Composable
fun MathRichText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val context = LocalContext.current
    initMathEngine(context)

    val segments = remember(text) { segmentMathText(text) }
    val hasMath = remember(segments) { segments.any { it !is MathSegment.TextSeg } }
    if (!hasMath) {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            style = style,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
        return
    }

    val density = LocalDensity.current
    val resolvedColor = when {
        color != Color.Unspecified -> color
        style.color != Color.Unspecified -> style.color
        else -> LocalContentColor.current
    }
    val baseFontSize = if (style.fontSize.isSpecified) style.fontSize else 14.sp
    val inlineTextSizePx = with(density) { baseFontSize.toPx() * 1.06f }
    val colorInt = resolvedColor.toArgb()

    val hasDisplay = remember(segments) { segments.any { it is MathSegment.DisplayMathSeg } }
    if (hasDisplay && maxLines == Int.MAX_VALUE) {
        Column(modifier = modifier) {
            val inlineBuffer = ArrayList<MathSegment>()
            @Composable
            fun FlushInlineBuffer() {
                if (inlineBuffer.isNotEmpty()) {
                    val snapshot = inlineBuffer.toList()
                    inlineBuffer.clear()
                    RenderInlineMathSegments(
                        segments = snapshot,
                        modifier = Modifier.fillMaxWidth(),
                        color = resolvedColor,
                        style = style,
                        textAlign = textAlign,
                        maxLines = maxLines,
                        overflow = overflow,
                        inlineTextSizePx = inlineTextSizePx,
                        colorInt = colorInt,
                    )
                }
            }
            for (seg in segments) {
                if (seg is MathSegment.DisplayMathSeg) {
                    FlushInlineBuffer()
                    MathDisplayBlock(
                        latex = seg.latex,
                        fontSize = baseFontSize,
                        color = resolvedColor,
                    )
                } else {
                    inlineBuffer.add(seg)
                }
            }
            FlushInlineBuffer()
        }
    } else {
        RenderInlineMathSegments(
            segments = segments,
            modifier = modifier,
            color = resolvedColor,
            style = style,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
            inlineTextSizePx = inlineTextSizePx,
            colorInt = colorInt,
        )
    }
}

@Composable
private fun RenderInlineMathSegments(
    segments: List<MathSegment>,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    textAlign: TextAlign?,
    maxLines: Int,
    overflow: TextOverflow,
    inlineTextSizePx: Float,
    colorInt: Int,
) {
    val density = LocalDensity.current
    val maxInlineWidthPx = with(density) { 320.dp.toPx() }
    val baseFontSize = if (style.fontSize.isSpecified) style.fontSize else 14.sp

    val (annotated, inlineContent) = remember(segments, inlineTextSizePx, colorInt, maxInlineWidthPx) {
        val slots = LinkedHashMap<String, InlineTextContent>()
        var idx = 0
        val built = buildAnnotatedString {
            for (seg in segments) {
                when (seg) {
                    is MathSegment.TextSeg -> append(seg.text)
                    is MathSegment.InlineMathSeg -> {
                        val drawable = renderJLatexDrawable(
                            latex = seg.latex,
                            textSizePx = inlineTextSizePx,
                            colorInt = colorInt,
                            align = JLatexMathDrawable.ALIGN_LEFT,
                        )
                        if (drawable != null) {
                            val id = "jlm_${idx++}"
                            slots[id] = buildInlineMathContent(drawable, density, maxInlineWidthPx)
                            appendInlineContent(id, "[math]")
                        } else {
                            // Graceful fallback for CJK-inside-math or malformed TeX
                            val cleaned = cleanLatexCore(seg.latex, keepFractions = false, keepScripts = true)
                            appendRichScripts(this, cleaned, baseFontSize)
                        }
                    }
                    is MathSegment.DisplayMathSeg -> {
                        val drawable = renderJLatexDrawable(
                            latex = seg.latex,
                            textSizePx = inlineTextSizePx,
                            colorInt = colorInt,
                            align = JLatexMathDrawable.ALIGN_LEFT,
                        )
                        if (drawable != null) {
                            val id = "jlm_${idx++}"
                            slots[id] = buildInlineMathContent(drawable, density, maxInlineWidthPx)
                            appendInlineContent(id, "[math]")
                        } else {
                            val cleaned = cleanLatexCore(seg.latex, keepFractions = false, keepScripts = true)
                            appendRichScripts(this, cleaned, baseFontSize)
                        }
                    }
                }
            }
        }
        built to slots
    }

    Text(
        text = annotated,
        modifier = modifier,
        color = color,
        style = style,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = inlineContent,
    )
}

/**
 * Draws math-formatted text directly onto an Android [Canvas] using JLaTeXMath-Android for
 * LaTeX segments and native [Paint] for surrounding prose (supporting LEFT/CENTER/RIGHT align).
 * Falls back to [drawMathCanvasTextFallback] when JLaTeXMath cannot render a segment.
 */
fun drawMathCanvasText(
    canvas: Canvas,
    raw: String,
    x: Float,
    y: Float,
    paint: Paint,
) {
    if (raw.isEmpty()) return
    val segments = cachedMathSegments(raw)
    val hasMath = segments.any { it !is MathSegment.TextSeg }
    if (!hasMath || !isMathEngineReady()) {
        drawMathCanvasTextFallback(canvas, raw, x, y, paint)
        return
    }

    data class CanvasRun(val text: String?, val drawable: JLatexMathDrawable?)

    val runs = ArrayList<CanvasRun>(segments.size)
    var anyDrawable = false
    val mathSizePx = paint.textSize * 1.06f
    val colorInt = paint.color

    for (seg in segments) {
        when (seg) {
            is MathSegment.TextSeg -> {
                if (seg.text.isNotEmpty()) runs.add(CanvasRun(seg.text, null))
            }
            is MathSegment.InlineMathSeg -> {
                val d = renderJLatexDrawable(seg.latex, mathSizePx, colorInt)
                if (d != null) {
                    anyDrawable = true
                    runs.add(CanvasRun(null, d))
                } else {
                    runs.add(CanvasRun(formatMathToPlainUnicode(seg.latex), null))
                }
            }
            is MathSegment.DisplayMathSeg -> {
                val d = renderJLatexDrawable(seg.latex, mathSizePx, colorInt)
                if (d != null) {
                    anyDrawable = true
                    runs.add(CanvasRun(null, d))
                } else {
                    runs.add(CanvasRun(formatMathToPlainUnicode(seg.latex), null))
                }
            }
        }
    }

    if (!anyDrawable) {
        drawMathCanvasTextFallback(canvas, raw, x, y, paint)
        return
    }

    var totalWidth = 0f
    for (run in runs) {
        totalWidth += when {
            run.drawable != null -> run.drawable.intrinsicWidth.toFloat()
            run.text != null -> paint.measureText(run.text)
            else -> 0f
        }
    }

    val origAlign = paint.textAlign
    var curX = when (origAlign) {
        Paint.Align.CENTER -> x - totalWidth * 0.5f
        Paint.Align.RIGHT -> x - totalWidth
        else -> x
    }
    paint.textAlign = Paint.Align.LEFT

    for (run in runs) {
        val d = run.drawable
        if (d != null) {
            val baseRatio = runCatching { d.icon().baseLine }.getOrDefault(0.75f).coerceIn(0.55f, 0.90f)
            val topY = y - d.intrinsicHeight * baseRatio
            canvas.save()
            canvas.translate(curX, topY)
            d.draw(canvas)
            canvas.restore()
            curX += d.intrinsicWidth.toFloat()
        } else if (run.text != null) {
            canvas.drawText(run.text, curX, y, paint)
            curX += paint.measureText(run.text)
        }
    }
    paint.textAlign = origAlign
}
