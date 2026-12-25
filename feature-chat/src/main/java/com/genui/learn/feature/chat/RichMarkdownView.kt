package com.genui.learn.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.genui.learn.core.design.LocalCompactMode
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaPalette
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isSpecified
import com.genui.learn.core.design.MathDisplayBlock
import com.genui.learn.core.design.buildInlineMathContent
import com.genui.learn.core.design.formatMathToPlainUnicode
import com.genui.learn.core.design.initMathEngine
import com.genui.learn.core.design.renderJLatexDrawable
import kotlinx.coroutines.delay

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Math(val formula: String) : MdBlock
    data class PendingMath(val raw: String) : MdBlock
    data class Bullet(val text: String, val indentLevel: Int = 0) : MdBlock
    data class Numbered(val marker: String, val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data object Divider : MdBlock
}

@Composable
fun RichMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseMdBlocks(markdown, isStreaming = false) }
    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        blocks.forEachIndexed { idx, block ->
            val topPad = if (idx == 0) 0.dp else mdBlockSpacingDp(blocks[idx - 1], block, compact = false).dp
            MarkdownBlockItem(
                block = block,
                modifier = if (topPad > 0.dp) Modifier.padding(top = topPad) else Modifier,
            )
        }
    }
}

@Composable
internal fun MarkdownBlockItem(
    block: MdBlock,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val compact = LocalCompactMode.current
    when (block) {
        is MdBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            SelectionContainer {
                MarkdownInlineText(
                    text = block.text,
                    style = style,
                    color = palette.textPrimary,
                    palette = palette,
                    compact = compact,
                    modifier = modifier.fillMaxWidth().padding(top = if (compact) 5.dp else 10.dp, bottom = if (compact) 1.dp else 2.dp),
                )
            }
        }
        is MdBlock.Paragraph -> {
            SelectionContainer {
                MarkdownInlineText(
                    text = block.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.textReply,
                    palette = palette,
                    compact = compact,
                    modifier = modifier.fillMaxWidth(),
                )
            }
        }
        is MdBlock.Bullet -> {
            val indentDp = (if (compact) 4 else 6) + block.indentLevel.coerceIn(0, 3) * (if (compact) 12 else 16)
            SelectionContainer {
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .padding(start = indentDp.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp),
                ) {
                    Text(
                        text = if (block.indentLevel == 0) "•" else "◦",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textSecondary,
                    )
                    MarkdownInlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textReply,
                        palette = palette,
                        compact = compact,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        is MdBlock.Numbered -> {
            SelectionContainer {
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .padding(start = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = block.marker,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = palette.textSecondary,
                    )
                    MarkdownInlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textReply,
                        palette = palette,
                        compact = compact,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        is MdBlock.Quote -> {
            SelectionContainer {
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.userBubble.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .heightIn(min = 20.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(palette.sectionAccent.copy(alpha = 0.7f)),
                    )
                    MarkdownInlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textReply,
                        palette = palette,
                        compact = compact,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        is MdBlock.Table -> {
            val colCount = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
            val colWidths = remember(block, compact) {
                val minW = if (compact) 72 else 88
                val maxW = if (compact) 168 else 216
                val charUnit = if (compact) 6.5f else 7.8f
                val padPx = if (compact) 22 else 28
                List(colCount) { c ->
                    var maxUnits = 0
                    fun measureUnits(raw: String): Int {
                        val stripped = raw.replace("**", "").replace("`", "")
                        var u = 0
                        for (ch in stripped) {
                            u += if (ch.code > 127) 2 else 1
                        }
                        return u
                    }
                    maxUnits = maxOf(maxUnits, measureUnits(block.headers.getOrNull(c).orEmpty()))
                    block.rows.forEach { r ->
                        maxUnits = maxOf(maxUnits, measureUnits(r.getOrNull(c).orEmpty()))
                    }
                    ((maxUnits * charUnit).toInt() + padPx).coerceIn(minW, maxW).dp
                }
            }
            val totalTableWidth = remember(colWidths) { colWidths.fold(0.dp) { acc, w -> acc + w } }
            SelectionContainer {
                Box(
                    modifier = modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Column(modifier = Modifier.width(totalTableWidth)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.userBubble),
                        ) {
                            for (c in 0 until colCount) {
                                val cellText = block.headers.getOrNull(c).orEmpty()
                                MarkdownInlineText(
                                    text = cellText,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary,
                                    palette = palette,
                                    compact = compact,
                                    baseBold = true,
                                    modifier = Modifier
                                        .width(colWidths[c])
                                        .padding(horizontal = if (compact) 9.dp else 12.dp, vertical = if (compact) 7.dp else 9.dp),
                                )
                            }
                        }
                        block.rows.forEachIndexed { rIdx, row ->
                            HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (rIdx % 2 == 1) palette.surfaceSubtle.copy(alpha = 0.45f) else palette.surface),
                            ) {
                                for (c in 0 until colCount) {
                                    val cellText = row.getOrNull(c).orEmpty()
                                    MarkdownInlineText(
                                        text = cellText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textReply,
                                        palette = palette,
                                        compact = compact,
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .padding(horizontal = if (compact) 9.dp else 12.dp, vertical = if (compact) 7.dp else 9.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        is MdBlock.Math -> {
            MathDisplayBlock(
                latex = block.formula,
                fontSize = if (compact) 14.sp else 16.sp,
                color = palette.textPrimary,
                modifier = modifier,
            )
        }
        is MdBlock.PendingMath -> {
            val preview = remember(block.raw) { prettifyLatex(block.raw) }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                ),
                color = palette.textSecondary,
                modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        }
        MdBlock.Divider -> {
            HorizontalDivider(
                thickness = 1.dp,
                color = palette.hairline,
                modifier = modifier.fillMaxWidth().padding(vertical = if (compact) 6.dp else 10.dp),
            )
        }
        is MdBlock.Code -> {
            val clipboard = LocalClipboardManager.current
            var copied by remember(block.code) { mutableStateOf(false) }
            LaunchedEffect(copied) {
                if (copied) {
                    delay(1500)
                    copied = false
                }
            }
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.codeBackground)
                    .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.userBubble.copy(alpha = 0.75f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = block.lang.ifBlank { "code" },
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                    )
                    Text(
                        text = if (copied) "已复制" else "复制",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (copied) palette.textPrimary else palette.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(block.code))
                                copied = true
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
                SelectionContainer {
                    Text(
                        text = block.code,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (compact) 11.5.sp else 13.sp,
                            lineHeight = if (compact) 17.sp else 20.sp,
                        ),
                        color = palette.textPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(if (compact) 10.dp else 14.dp),
                    )
                }
            }
        }
    }
}

internal fun mdBlockSpacingDp(prev: MdBlock?, cur: MdBlock, compact: Boolean): Int {
    if (prev == null) return if (compact) 6 else 10
    return when {
        cur is MdBlock.Heading && cur.level <= 2 -> if (compact) 11 else 18
        cur is MdBlock.Heading -> if (compact) 9 else 14
        prev is MdBlock.Heading -> if (compact) 4 else 6
        (prev is MdBlock.Bullet || prev is MdBlock.Numbered) &&
            (cur is MdBlock.Bullet || cur is MdBlock.Numbered) -> if (compact) 4 else 6
        cur is MdBlock.Table || cur is MdBlock.Code || cur is MdBlock.Math -> if (compact) 8 else 12
        else -> if (compact) 7 else 11
    }
}

private val numberedRegex = Regex("""^(\d+\.)\s+(.+)$""")
private val tableSepRegex = Regex("""^\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?$""")

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.drop(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split("|").map { it.trim() }
}
private val beginEnvRegex = Regex("""^\\begin\{([a-zA-Z*]+)\}""")

internal fun parseMdBlocks(md: String, isStreaming: Boolean = false): List<MdBlock> {
    val lines = md.split("\n")
    val out = mutableListOf<MdBlock>()
    var i = 0
    val pBuf = StringBuilder()

    fun flushPara() {
        val s = pBuf.toString().trim()
        if (s.isNotEmpty()) out.add(MdBlock.Paragraph(s))
        pBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                flushPara()
                val lang = trimmed.removePrefix("```").trim()
                val codeBuf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(lines[i])
                    i++
                }
                out.add(MdBlock.Code(lang, codeBuf.toString()))
            }
            trimmed.startsWith("$$") -> {
                flushPara()
                if (trimmed.length > 4 && trimmed.endsWith("$$")) {
                    out.add(MdBlock.Math(trimmed.removeSurrounding("$$").trim()))
                } else {
                    val mBuf = StringBuilder(trimmed.removePrefix("$$"))
                    i++
                    while (i < lines.size && !lines[i].trim().endsWith("$$")) {
                        if (mBuf.isNotEmpty()) mBuf.append('\n')
                        mBuf.append(lines[i])
                        i++
                    }
                    val closed = i < lines.size
                    if (closed) {
                        val last = lines[i].trim().removeSuffix("$$")
                        if (last.isNotBlank()) mBuf.append('\n').append(last)
                    }
                    val formula = mBuf.toString().trim()
                    if (isStreaming && !closed) out.add(MdBlock.PendingMath(formula))
                    else out.add(MdBlock.Math(formula))
                }
            }
            trimmed.startsWith("\\[") -> {
                flushPara()
                if (trimmed.endsWith("\\]") && trimmed.length > 4) {
                    out.add(MdBlock.Math(trimmed.removePrefix("\\[").removeSuffix("\\]").trim()))
                } else {
                    val mBuf = StringBuilder(trimmed.removePrefix("\\["))
                    i++
                    while (i < lines.size && !lines[i].trim().endsWith("\\]")) {
                        if (mBuf.isNotEmpty()) mBuf.append('\n')
                        mBuf.append(lines[i])
                        i++
                    }
                    val closed = i < lines.size
                    if (closed) {
                        val last = lines[i].trim().removeSuffix("\\]")
                        if (last.isNotBlank()) mBuf.append('\n').append(last)
                    }
                    val formula = mBuf.toString().trim()
                    if (isStreaming && !closed) out.add(MdBlock.PendingMath(formula))
                    else out.add(MdBlock.Math(formula))
                }
            }
            beginEnvRegex.containsMatchIn(trimmed) -> {
                flushPara()
                val envName = beginEnvRegex.find(trimmed)?.groupValues?.getOrNull(1) ?: "aligned"
                val endMarker = "\\end{$envName}"
                val mBuf = StringBuilder(line)
                if (!trimmed.contains(endMarker)) {
                    i++
                    while (i < lines.size) {
                        mBuf.append('\n').append(lines[i])
                        if (lines[i].contains(endMarker)) break
                        i++
                    }
                }
                out.add(MdBlock.Math(mBuf.toString().trim()))
            }
            trimmed.startsWith("#### ") -> { flushPara(); out.add(MdBlock.Heading(3, trimmed.removePrefix("#### "))) }
            trimmed.startsWith("### ") -> { flushPara(); out.add(MdBlock.Heading(3, trimmed.removePrefix("### "))) }
            trimmed.startsWith("## ") -> { flushPara(); out.add(MdBlock.Heading(2, trimmed.removePrefix("## "))) }
            trimmed.startsWith("# ") -> { flushPara(); out.add(MdBlock.Heading(1, trimmed.removePrefix("# "))) }
            trimmed.contains("|") && i + 1 < lines.size && tableSepRegex.matches(lines[i + 1].trim()) -> {
                flushPara()
                val headers = splitTableRow(trimmed)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size) {
                    val rowTrim = lines[i].trim()
                    if (rowTrim.isEmpty() || !rowTrim.contains("|")) {
                        i--
                        break
                    }
                    rows.add(splitTableRow(rowTrim))
                    i++
                }
                out.add(MdBlock.Table(headers = headers, rows = rows))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushPara()
                var leadingSpaces = 0; for (ch in line) { if (ch == ' ') leadingSpaces++ else if (ch == '\t') leadingSpaces += 2 else break }
                val indent = (leadingSpaces / 2).coerceIn(0, 3)
                out.add(MdBlock.Bullet(trimmed.drop(2), indentLevel = indent))
            }
            numberedRegex.matches(trimmed) -> {
                flushPara()
                numberedRegex.matchEntire(trimmed)?.let { m ->
                    out.add(MdBlock.Numbered(m.groupValues[1], m.groupValues[2]))
                }
            }
            trimmed.startsWith("> ") -> {
                flushPara()
                out.add(MdBlock.Quote(trimmed.removePrefix("> ")))
            }
            trimmed == "---" || trimmed == "***" || trimmed == "___" ||
                (trimmed.length >= 3 && (trimmed.all { it == '-' } || trimmed.all { it == '*' } || trimmed.all { it == '_' })) -> {
                flushPara()
                out.add(MdBlock.Divider)
            }
            trimmed.isEmpty() -> flushPara()
            else -> {
                if (pBuf.isNotEmpty()) pBuf.append('\n')
                pBuf.append(line)
            }
        }
        i++
    }
    flushPara()
    return out
}

// Parse inline tokens recursively so **bold with $math$ inside** renders both bold (Ink) AND math cleanly!
private val inlineTokenRegex = Regex("""(\*\*(?:[^*]|\*(?!\*))+?\*\*|`[^`]+`|\$(?!\s)(?:[^$\n\\]|\\.)+?(?<!\s)\$|\\\((?:[^\\]|\\(?!\)))+?\\\))""")

@Composable
private fun MarkdownInlineText(
    text: String,
    style: TextStyle,
    color: Color,
    palette: LuminaPalette,
    compact: Boolean,
    baseBold: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    initMathEngine(context)
    val density = LocalDensity.current
    val baseFontSize = if (style.fontSize.isSpecified) style.fontSize else 15.sp
    val mathSizePx = with(density) { baseFontSize.toPx() * 1.06f }
    val maxInlineWidthPx = with(density) { 310.dp.toPx() }
    val mathColorInt = palette.textPrimary.toArgb()

    val (annotated, inlineContent) = remember(text, palette, compact, baseBold, mathSizePx, mathColorInt) {
        val slots = LinkedHashMap<String, InlineTextContent>()
        val counter = IntArray(1)
        val built = buildAnnotatedString {
            appendParsedInline(
                builder = this,
                text = text,
                palette = palette,
                density = density,
                mathSizePx = mathSizePx,
                mathColorInt = mathColorInt,
                maxInlineWidthPx = maxInlineWidthPx,
                slots = slots,
                counter = counter,
                baseBold = baseBold,
                compact = compact,
            )
        }
        built to slots
    }

    Text(
        text = annotated,
        style = style,
        color = color,
        inlineContent = inlineContent,
        modifier = modifier,
    )
}

private fun appendParsedInline(
    builder: AnnotatedString.Builder,
    text: String,
    palette: LuminaPalette,
    density: Density,
    mathSizePx: Float,
    mathColorInt: Int,
    maxInlineWidthPx: Float,
    slots: MutableMap<String, InlineTextContent>,
    counter: IntArray,
    baseBold: Boolean,
    compact: Boolean,
) {
    var cursor = 0
    for (m in inlineTokenRegex.findAll(text)) {
        if (m.range.first > cursor) {
            val plain = text.substring(cursor, m.range.first)
            if (baseBold) {
                builder.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.textPrimary)) {
                    append(plain)
                }
            } else {
                builder.append(plain)
            }
        }
        val tok = m.value
        when {
            tok.startsWith("**") && tok.endsWith("**") -> {
                val inner = tok.removeSurrounding("**")
                appendParsedInline(
                    builder = builder,
                    text = inner,
                    palette = palette,
                    density = density,
                    mathSizePx = mathSizePx,
                    mathColorInt = mathColorInt,
                    maxInlineWidthPx = maxInlineWidthPx,
                    slots = slots,
                    counter = counter,
                    baseBold = true,
                    compact = compact,
                )
            }
            tok.startsWith("`") && tok.endsWith("`") -> {
                builder.withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = palette.sectionAccent,
                        fontSize = if (compact) 11.5.sp else 13.5.sp,
                        fontWeight = if (baseBold) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                ) {
                    append(tok.removeSurrounding("`"))
                }
            }
            (tok.startsWith("$") && tok.endsWith("$")) || (tok.startsWith("\\(") && tok.endsWith("\\)")) -> {
                val latex = if (tok.startsWith("$")) tok.removeSurrounding("$")
                else tok.removePrefix("\\(").removeSuffix("\\)")
                val drawable = renderJLatexDrawable(latex, mathSizePx, mathColorInt)
                if (drawable != null) {
                    val id = "md_jlm_${counter[0]++}"
                    slots[id] = buildInlineMathContent(drawable, density, maxInlineWidthPx)
                    builder.appendInlineContent(id, "[math]")
                } else {
                    builder.withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontWeight = if (baseBold) FontWeight.SemiBold else FontWeight.Normal,
                            color = palette.textPrimary,
                        ),
                    ) {
                        append(prettifyLatex(latex))
                    }
                }
            }
            else -> builder.append(tok)
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        val tail = text.substring(cursor)
        if (baseBold) {
            builder.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.textPrimary)) {
                append(tail)
            }
        } else {
            builder.append(tail)
        }
    }
}

internal fun prettifyLatex(raw: String): String = formatMathToPlainUnicode(raw).trim()
