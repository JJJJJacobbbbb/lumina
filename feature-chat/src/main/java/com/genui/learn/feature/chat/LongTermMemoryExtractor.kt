package com.genui.learn.feature.chat

import com.genui.learn.core.data.ChatRepository
import com.genui.learn.core.data.MessageEntity
import com.genui.learn.core.data.UserMemoryEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface MemoryOp {
    data class Add(val content: String) : MemoryOp
    data class Update(val id: String, val content: String) : MemoryOp
}

/**
 * Pure, low-frequency long-term user profile extractor.
 * Extracts only enduring, non-sensitive learning profile facts (major, coursework, preferred
 * explanation depth/style, tools/stack) as strict JSON operations.
 */
object LongTermMemoryExtractor {
    private val json = Json { ignoreUnknownKeys = true }

    const val EXTRACTION_SYSTEM_PROMPT: String = """
你是长期学习画像提炼器。你的任务是从对话片段中识别“值得跨对话长期记住”的用户学习画像。
严格规则：
1. 仅记录长期稳定事实：专业/学科方向、备考目标、常用技术栈、偏好的讲解风格或深度（例如“计算机大三，正在备考信号与系统”、“偏好先讲物理直觉再推公式”）。
2. 严禁记录单次临时问题、闲聊、情绪波动，严禁记录任何敏感隐私（密码、账号、证件号、健康、财务、地址等）。
3. 每条记忆必须简洁客观，不超过 60 个汉字。
4. 若与已有记忆重复或无新价值信息，必须输出空数组 `[]`。
5. 仅输出合法 JSON 数组，不要输出任何额外解释文字。格式：
   - 新增：`{"action":"ADD","content":"..."}`
   - 更新已有条目：`{"action":"UPDATE","id":"已有条目的id","content":"更新后的完整内容"}`
"""

    fun buildExtractionUserPrompt(
        existingMemories: List<UserMemoryEntity>,
        recentMessages: List<MessageEntity>,
    ): String = buildString {
        append("【已有长期画像】\n")
        if (existingMemories.isEmpty()) {
            append("（暂无）\n")
        } else {
            existingMemories.forEach { m ->
                append("- id=\"${m.id}\": ${m.content}\n")
            }
        }
        append("\n【近期对话片段】\n")
        recentMessages.takeLast(8).forEach { msg ->
            val roleLabel = if (msg.role == "USER") "用户" else "助手"
            val cleaned = ContextWindowManager.stripGenUiBlocks(msg.content).take(600)
            if (cleaned.isNotBlank()) {
                append("$roleLabel：$cleaned\n")
            }
        }
        append("\n请输出 JSON 数组（无新增或更新时输出 `[]`）：")
    }

    fun parseOps(rawOutput: String): List<MemoryOp> {
        val trimmed = rawOutput.trim()
        if (trimmed.isEmpty()) return emptyList()
        val unwrapped = trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val startIdx = unwrapped.indexOf('[')
        val endIdx = unwrapped.lastIndexOf(']')
        if (startIdx < 0 || endIdx <= startIdx) return emptyList()
        val slice = unwrapped.substring(startIdx, endIdx + 1)

        val arr = runCatching { json.parseToJsonElement(slice) as? JsonArray }.getOrNull()
            ?: return emptyList()

        val ops = mutableListOf<MemoryOp>()
        for (el in arr) {
            val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
            val action = obj["action"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase() ?: continue
            val content = obj["content"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.take(ChatRepository.MAX_MEMORY_CHARS)
                ?.takeIf { it.isNotEmpty() } ?: continue
            when (action) {
                "ADD" -> ops.add(MemoryOp.Add(content))
                "UPDATE" -> {
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isNotEmpty()) {
                        ops.add(MemoryOp.Update(id, content))
                    }
                }
            }
        }
        return ops.take(4)
    }
}
