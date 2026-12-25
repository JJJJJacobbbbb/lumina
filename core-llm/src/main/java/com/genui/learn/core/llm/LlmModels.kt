package com.genui.learn.core.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class LlmProviderType {
    OPENAI,
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI,
}

@Serializable
data class LlmProviderConfig(
    val id: String,
    val name: String,
    val type: LlmProviderType,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val temperature: Double? = 0.7,
    val maxTokens: Int? = null,
    val reasoningEffort: String? = null,
    val extraParams: JsonObject? = null,
)

@Serializable
enum class LlmRole { SYSTEM, USER, ASSISTANT }

data class LlmImagePart(
    val mimeType: String,
    val base64Data: String,
)

data class LlmMessage(
    val role: LlmRole,
    val text: String,
    val images: List<LlmImagePart> = emptyList(),
)

data class LlmRequest(
    val config: LlmProviderConfig,
    val systemPrompt: String,
    val messages: List<LlmMessage>,
    val systemPromptStaticPrefix: String? = null,
    val cacheKey: String? = null,
)

@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = promptTokens + completionTokens,
    val cachedTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
)

sealed interface LlmStreamEvent {
    data class TextDelta(val delta: String) : LlmStreamEvent
    data class ReasoningDelta(val delta: String) : LlmStreamEvent
    data class Usage(val usage: TokenUsage) : LlmStreamEvent
    data object Completed : LlmStreamEvent
    data class Error(val message: String, val httpCode: Int? = null) : LlmStreamEvent
}

interface LlmProvider {
    fun streamChat(request: LlmRequest): Flow<LlmStreamEvent>
}
