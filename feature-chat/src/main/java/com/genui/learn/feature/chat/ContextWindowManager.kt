package com.genui.learn.feature.chat

import com.genui.learn.core.data.MessageEntity
import com.genui.learn.core.llm.LlmMessage
import com.genui.learn.core.llm.LlmRole

data class AnchoredHistory(
    val activeSummary: String,
    val recentMessages: List<MessageEntity>,
)

data class CompactionSlice(
    val messagesToSummarize: List<MessageEntity>,
    val newAnchorMsgId: String,
    val keptRecentCount: Int,
)

/**
 * Pure, provider-agnostic context window hygiene & frozen-summary anchor logic.
 * - Filters empty failed/stopped assistant placeholders before sending to LLM.
 * - Slices messages after the frozen summary anchor (invalidating stale anchors if edited).
 * - Normalizes consecutive same-role messages for strict Anthropic/Gemini/DeepSeek compliance.
 * - Selects older turns for rolling compaction while preserving the latest N turns verbatim.
 */
object ContextWindowManager {
    const val DEFAULT_KEEP_RECENT_TURNS = 4
    const val AUTO_COMPACT_MIN_MESSAGES = 6
    const val MANUAL_COMPACT_MIN_MESSAGES = 4

    fun sanitizeForLlm(messages: List<MessageEntity>): List<MessageEntity> =
        messages.filter { msg ->
            when (msg.role) {
                "ASSISTANT" -> {
                    val hasContent = msg.content.isNotBlank()
                    val hasAttachments = hasNonEmptyAttachments(msg.attachmentHashesJson)
                    val isFailedEmpty = (msg.status == "ERROR" || msg.status == "STOPPED" || msg.status == "STREAMING") &&
                        !hasContent && !hasAttachments
                    !isFailedEmpty && (hasContent || hasAttachments)
                }
                "USER" -> msg.content.isNotBlank() || hasNonEmptyAttachments(msg.attachmentHashesJson)
                else -> msg.content.isNotBlank()
            }
        }

    fun sliceAfterSummaryAnchor(
        messages: List<MessageEntity>,
        summaryText: String,
        summaryUpToMsgId: String?,
    ): AnchoredHistory {
        val cleanSummary = summaryText.trim()
        if (cleanSummary.isEmpty() || summaryUpToMsgId.isNullOrBlank()) {
            return AnchoredHistory(activeSummary = "", recentMessages = messages)
        }
        val anchorIdx = messages.indexOfFirst { it.id == summaryUpToMsgId }
        if (anchorIdx < 0) {
            // Anchor message was deleted/edited away; fall back cleanly to full history
            return AnchoredHistory(activeSummary = "", recentMessages = messages)
        }
        return AnchoredHistory(
            activeSummary = cleanSummary,
            recentMessages = messages.drop(anchorIdx + 1),
        )
    }

    /**
     * Wraps a frozen summary as a leading USER/ASSISTANT pair so it works identically across
     * OpenAI, DeepSeek, Anthropic, and Gemini while keeping the top-level system prompt
     * 100% immutable for KV-cache prefix reuse.
     */
    fun buildSummaryLeadMessages(summaryText: String): List<LlmMessage> {
        val clean = summaryText.trim()
        if (clean.isEmpty()) return emptyList()
        return listOf(
            LlmMessage(
                role = LlmRole.USER,
                text = "<conversation_summary>\n以下是本对话较早轮次的压缩摘要（仅供延续上下文参考）：\n$clean\n</conversation_summary>",
            ),
            LlmMessage(
                role = LlmRole.ASSISTANT,
                text = "好的，我已了解以上较早轮次的摘要，请继续。",
            ),
        )
    }

    /**
     * Merges consecutive same-role messages and strips any leading ASSISTANT message
     * so every provider receives a valid alternating USER/ASSISTANT sequence.
     */
    fun normalizeRoleAlternation(messages: List<LlmMessage>): List<LlmMessage> {
        if (messages.isEmpty()) return emptyList()
        val merged = ArrayList<LlmMessage>(messages.size)
        for (msg in messages) {
            if (msg.text.isBlank() && msg.images.isEmpty()) continue
            if (merged.isEmpty() && msg.role == LlmRole.ASSISTANT) continue
            val last = merged.lastOrNull()
            if (last != null && last.role == msg.role) {
                val combinedText = listOf(last.text.trim(), msg.text.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
                merged[merged.lastIndex] = last.copy(
                    text = combinedText,
                    images = last.images + msg.images,
                )
            } else {
                merged.add(msg)
            }
        }
        return merged
    }

    fun selectMessagesToCompact(
        allMessages: List<MessageEntity>,
        summaryText: String,
        summaryUpToMsgId: String?,
        keepRecentTurns: Int = DEFAULT_KEEP_RECENT_TURNS,
        minMessagesAfterAnchor: Int = AUTO_COMPACT_MIN_MESSAGES,
    ): CompactionSlice? {
        val sanitized = sanitizeForLlm(allMessages)
        val anchored = sliceAfterSummaryAnchor(sanitized, summaryText, summaryUpToMsgId)
        val afterAnchor = anchored.recentMessages
        if (afterAnchor.size < minMessagesAfterAnchor) return null

        val userIndices = afterAnchor.indices.filter { afterAnchor[it].role == "USER" }
        val keepStartIdx = if (userIndices.size > keepRecentTurns) {
            userIndices[userIndices.size - keepRecentTurns]
        } else if (afterAnchor.size >= minMessagesAfterAnchor) {
            // Even if fewer than keepRecentTurns user turns exist (e.g. very long turns), keep at least last 2 messages
            (afterAnchor.size - 2).coerceAtLeast(1)
        } else {
            return null
        }

        val toSummarize = afterAnchor.take(keepStartIdx)
        if (toSummarize.size < 2) return null
        val newAnchorId = toSummarize.last().id
        return CompactionSlice(
            messagesToSummarize = toSummarize,
            newAnchorMsgId = newAnchorId,
            keptRecentCount = afterAnchor.size - toSummarize.size,
        )
    }

    fun buildCompactionUserPrompt(
        existingSummary: String,
        messagesToSummarize: List<MessageEntity>,
    ): String = buildString {
        append("请将以下对话记录压缩为一份高密度、结构化的中文上下文摘要（控制在 400 字以内），用于后续对话延续：\n")
        append("要求：\n")
        append("1. 保留用户的核心学习目标、问题背景、已确定的参数/公式/代码结论、尚未解决的疑问；\n")
        append("2. 忽略寒暄、重复解释以及交互组件 JSON/HTML 源码（仅保留组件展示的核心结论）；\n")
        append("3. 用简洁分点输出，不要加开场白或结束语。\n\n")
        if (existingSummary.isNotBlank()) {
            append("【已有历史摘要】\n")
            append(existingSummary.trim())
            append("\n\n")
        }
        append("【新增待压缩对话】\n")
        messagesToSummarize.forEach { msg ->
            val roleLabel = if (msg.role == "USER") "用户" else "助手"
            val cleaned = stripGenUiBlocks(msg.content).take(1200)
            if (cleaned.isNotBlank()) {
                append("$roleLabel：$cleaned\n")
            }
        }
    }

    const val COMPACTION_SYSTEM_PROMPT: String =
        "你是上下文压缩助手。你的唯一任务是将长对话浓缩为准确、客观、精炼的中文摘要，便于主对话无缝衔接。"

    internal fun stripGenUiBlocks(text: String): String {
        val cleaned = text
            .replace(Regex("```genui-(?:v1|html-v1)[\\s\\S]*?```"), "[交互图解]")
            .trim()
        return cleaned
    }

    private fun hasNonEmptyAttachments(rawJson: String): Boolean {
        val trimmed = rawJson.trim()
        return trimmed.length > 2 && trimmed != "[]"
    }
}
