package com.genui.learn.core.genui

enum class GenUiBlockKind { DECLARATIVE, DYNAMIC_HTML }

sealed interface MessageSegment {
    val id: String

    data class Markdown(override val id: String, val content: String) : MessageSegment
    data class PendingComponent(override val id: String, val kind: GenUiBlockKind, val previewTitle: String? = null) : MessageSegment
    data class DeclarativeComponent(
        override val id: String,
        val rawJson: String,
        val spec: GenUiSpec,
    ) : MessageSegment
    data class DynamicComponent(
        override val id: String,
        val htmlBundle: String,
        val title: String?,
    ) : MessageSegment
    data class ComponentError(
        override val id: String,
        val kind: GenUiBlockKind,
        val rawCode: String,
        val reason: String,
    ) : MessageSegment
}

/**
 * Streaming-safe segmenter that intercepts ```genui-v1 and ```genui-html-v1 fenced blocks
 * before they reach the Markdown renderer, preventing raw JSON/HTML leakage and flicker.
 */
object GenUiStreamParser {
    private val openFenceRegex = Regex("""^`{3,}\s*(genui-v1|genui-html-v1)\b.*$""", RegexOption.IGNORE_CASE)
    private val partialOpenFenceRegex = Regex("""^`{3,}\s*genui.*$""", RegexOption.IGNORE_CASE)
    private val closeFenceRegex = Regex("""^`{3,}\s*$""")
    private val htmlTitleRegex = Regex("""<!--\s*title\s*:\s*(.+?)\s*-->""", RegexOption.IGNORE_CASE)
    private val jsonTitleRegex = Regex(""""title"\s*:\s*"([^"\\]{1,48})"""")

    fun parse(rawText: String, isStreaming: Boolean): List<MessageSegment> {
        if (rawText.isEmpty()) return emptyList()
        val lines = rawText.split("\n")
        val segments = mutableListOf<MessageSegment>()
        val mdBuf = StringBuilder()
        var blockKind: GenUiBlockKind? = null
        val codeBuf = StringBuilder()
        var segIdx = 0

        fun flushMarkdown() {
            val text = mdBuf.toString()
            if (text.isNotBlank()) {
                segments.add(MessageSegment.Markdown("md_${segIdx++}", text.trimEnd()))
            }
            mdBuf.clear()
        }

        for (i in lines.indices) {
            val line = lines[i]
            val trimmed = line.trim()

            if (blockKind == null) {
                // Hide partial opening fence while streaming (e.g. "```genui")
                if (isStreaming && i == lines.lastIndex && partialOpenFenceRegex.matches(trimmed)) {
                    flushMarkdown()
                    segments.add(MessageSegment.PendingComponent("comp_${segIdx++}", GenUiBlockKind.DECLARATIVE))
                    return segments
                }
                val match = openFenceRegex.matchEntire(trimmed)
                if (match != null) {
                    flushMarkdown()
                    blockKind = if (match.groupValues[1].equals("genui-v1", ignoreCase = true)) {
                        GenUiBlockKind.DECLARATIVE
                    } else {
                        GenUiBlockKind.DYNAMIC_HTML
                    }
                    codeBuf.clear()
                } else {
                    if (mdBuf.isNotEmpty()) mdBuf.append('\n')
                    mdBuf.append(line)
                }
            } else {
                if (closeFenceRegex.matches(trimmed)) {
                    val rawCode = codeBuf.toString().trim()
                    val id = "comp_${segIdx++}"
                    segments.add(buildValidatedSegment(id, blockKind, rawCode))
                    blockKind = null
                    codeBuf.clear()
                } else {
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(line)
                }
            }
        }

        if (blockKind != null) {
            val id = "comp_${segIdx++}"
            if (isStreaming) {
                val partialCode = codeBuf.toString()
                val preview = if (blockKind == GenUiBlockKind.DECLARATIVE) {
                    jsonTitleRegex.find(partialCode)?.groupValues?.getOrNull(1)?.trim()
                } else {
                    htmlTitleRegex.find(partialCode)?.groupValues?.getOrNull(1)?.trim()
                }?.takeIf { it.isNotBlank() }
                segments.add(MessageSegment.PendingComponent(id, blockKind, preview))
            } else {
                val rawCode = codeBuf.toString().trim()
                // Recover unclosed-but-complete declarative JSON blocks when stream ended without closing ```
                if (blockKind == GenUiBlockKind.DECLARATIVE) {
                    when (val res = GenUiValidator.validateDeclarative(rawCode)) {
                        is ValidationResult.Valid -> segments.add(MessageSegment.DeclarativeComponent(id, rawCode, res.value))
                        is ValidationResult.Invalid -> segments.add(
                            MessageSegment.ComponentError(
                                id = id,
                                kind = blockKind,
                                rawCode = rawCode,
                                reason = "组件代码块未正常闭合（${res.reason}）",
                            ),
                        )
                    }
                } else {
                    val looksCompleteHtml = rawCode.length >= 24 && (
                        rawCode.endsWith("</script>", ignoreCase = true) ||
                            rawCode.endsWith("</div>", ignoreCase = true) ||
                            rawCode.endsWith("</html>", ignoreCase = true) ||
                            rawCode.endsWith("</svg>", ignoreCase = true) ||
                            rawCode.endsWith("</style>", ignoreCase = true)
                        )
                    val recovered = if (looksCompleteHtml) GenUiValidator.validateDynamicHtml(rawCode) else null
                    if (recovered is ValidationResult.Valid) {
                        val title = htmlTitleRegex.find(recovered.value)?.groupValues?.getOrNull(1)?.trim()
                        segments.add(MessageSegment.DynamicComponent(id, recovered.value, title))
                    } else {
                        segments.add(
                            MessageSegment.ComponentError(
                                id = id,
                                kind = blockKind,
                                rawCode = rawCode,
                                reason = "组件代码块未正常闭合",
                            ),
                        )
                    }
                }
            }
        } else {
            flushMarkdown()
        }

        return segments
    }

    private fun buildValidatedSegment(
        id: String,
        kind: GenUiBlockKind,
        rawCode: String,
    ): MessageSegment = when (kind) {
        GenUiBlockKind.DECLARATIVE -> when (val res = GenUiValidator.validateDeclarative(rawCode)) {
            is ValidationResult.Valid -> MessageSegment.DeclarativeComponent(id, rawCode, res.value)
            is ValidationResult.Invalid -> MessageSegment.ComponentError(id, kind, rawCode, res.reason)
        }
        GenUiBlockKind.DYNAMIC_HTML -> when (val res = GenUiValidator.validateDynamicHtml(rawCode)) {
            is ValidationResult.Valid -> {
                val title = htmlTitleRegex.find(res.value)?.groupValues?.getOrNull(1)?.trim()
                MessageSegment.DynamicComponent(id, res.value, title)
            }
            is ValidationResult.Invalid -> MessageSegment.ComponentError(id, kind, rawCode, res.reason)
        }
    }
}
