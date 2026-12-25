package com.genui.learn.core.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiProvider(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : LlmProvider {

    override fun streamChat(request: LlmRequest): Flow<LlmStreamEvent> {
        val cfg = request.config
        val endpoint = normalizeOpenAiEndpoint(cfg.baseUrl)
        val effectiveEffort = ReasoningCapabilityResolver.resolveEffective(
            providerType = cfg.type,
            modelId = cfg.model,
            requested = ReasoningEffort.fromWire(cfg.reasoningEffort),
        )
        val payload = buildJsonObject {
            put("model", cfg.model)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            cfg.temperature?.let { put("temperature", it) }
            cfg.maxTokens?.let { put("max_tokens", it) }
            effectiveEffort?.wireValue?.let { put("reasoning_effort", it) }
            if (isOfficialOpenAiEndpoint(endpoint) && !request.cacheKey.isNullOrBlank()) {
                put("prompt_cache_key", "lumina:${request.cacheKey}")
            }
            put("messages", buildMessagesArray(request.systemPrompt, request.messages))
            cfg.extraParams?.entries?.sortedBy { it.key }?.forEach { (k, v) -> put(k, v) }
        }

        val httpRequest = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${cfg.apiKey}")
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return SseStreamHelper.streamSse(client, httpRequest) { _, data, emit ->
            val obj = json.parseToJsonElement(data).asObjectOrNull() ?: return@streamSse
            obj["error"].asObjectOrNull()?.let { errObj ->
                val msg = errObj["message"].strOrNull() ?: errObj.toString()
                emit(LlmStreamEvent.Error(msg))
                return@streamSse
            }
            obj["usage"].asObjectOrNull()?.let { u ->
                val prompt = u["prompt_tokens"].intValOrNull() ?: 0
                val comp = u["completion_tokens"].intValOrNull() ?: 0
                val cached = u["prompt_tokens_details"].asObjectOrNull()?.get("cached_tokens").intValOrNull()
                    ?: u["prompt_cache_hit_tokens"].intValOrNull()
                    ?: 0
                emit(LlmStreamEvent.Usage(TokenUsage(prompt, comp, prompt + comp, cachedTokens = cached)))
            }
            val choices = obj["choices"].asArrayOrNull() ?: return@streamSse
            val first = choices.firstOrNull().asObjectOrNull() ?: return@streamSse
            val delta = first["delta"].asObjectOrNull() ?: return@streamSse
            delta["reasoning_content"].strOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { emit(LlmStreamEvent.ReasoningDelta(it)) }
            delta["reasoning"].strOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { emit(LlmStreamEvent.ReasoningDelta(it)) }
            delta["content"].strOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { emit(LlmStreamEvent.TextDelta(it)) }
        }
    }

    private fun buildMessagesArray(systemPrompt: String, messages: List<LlmMessage>): JsonArray =
        buildJsonArray {
            if (systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            messages.forEach { msg ->
                val roleStr = when (msg.role) {
                    LlmRole.SYSTEM -> "system"
                    LlmRole.USER -> "user"
                    LlmRole.ASSISTANT -> "assistant"
                }
                add(buildJsonObject {
                    put("role", roleStr)
                    if (msg.images.isEmpty()) {
                        put("content", msg.text)
                    } else {
                        put("content", buildJsonArray {
                            if (msg.text.isNotBlank()) {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", msg.text)
                                })
                            }
                            msg.images.forEach { img ->
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject {
                                        put("url", "data:${img.mimeType};base64,${img.base64Data}")
                                    })
                                })
                            }
                        })
                    }
                })
            }
        }

    companion object {
        fun isOfficialOpenAiEndpoint(endpoint: String): Boolean {
            val host = runCatching { java.net.URI(endpoint).host?.lowercase() }.getOrNull().orEmpty()
            return host == "api.openai.com" || host.endsWith(".api.openai.com")
        }

        fun normalizeOpenAiEndpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return when {
                trimmed.endsWith("/chat/completions") -> trimmed
                trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
                else -> "$trimmed/v1/chat/completions"
            }
        }
    }
}
