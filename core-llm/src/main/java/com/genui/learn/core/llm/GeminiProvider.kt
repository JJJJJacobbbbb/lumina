package com.genui.learn.core.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class GeminiProvider(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : LlmProvider {

    override fun streamChat(request: LlmRequest): Flow<LlmStreamEvent> {
        val cfg = request.config
        val base = cfg.baseUrl.trim().trimEnd('/')
        val endpoint = "$base/v1beta/models/${cfg.model}:streamGenerateContent?alt=sse"

        val effectiveEffort = ReasoningCapabilityResolver.resolveEffective(
            providerType = LlmProviderType.GEMINI,
            modelId = cfg.model,
            requested = ReasoningEffort.fromWire(cfg.reasoningEffort),
        )
        val thinkingBudget = when (effectiveEffort) {
            ReasoningEffort.LOW -> 2048
            ReasoningEffort.HIGH -> 12288
            ReasoningEffort.XHIGH -> 20480
            ReasoningEffort.MAX -> 24576
            else -> null
        }

        val payload = buildJsonObject {
            if (request.systemPrompt.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", request.systemPrompt) })
                    })
                })
            }
            put("contents", buildJsonArray {
                request.messages.filter { it.role != LlmRole.SYSTEM }.forEach { msg ->
                    add(buildJsonObject {
                        put("role", if (msg.role == LlmRole.USER) "user" else "model")
                        put("parts", buildJsonArray {
                            msg.images.forEach { img ->
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", img.mimeType)
                                        put("data", img.base64Data)
                                    })
                                })
                            }
                            if (msg.text.isNotBlank()) {
                                add(buildJsonObject { put("text", msg.text) })
                            }
                        })
                    })
                }
            })
            put("generationConfig", buildJsonObject {
                cfg.temperature?.let { put("temperature", it) }
                cfg.maxTokens?.let { put("maxOutputTokens", it) }
                if (thinkingBudget != null) {
                    put("thinkingConfig", buildJsonObject {
                        put("thinkingBudget", thinkingBudget)
                        put("includeThoughts", true)
                    })
                }
            })
            cfg.extraParams?.entries?.sortedBy { it.key }?.forEach { (k, v) -> put(k, v) }
        }

        val httpRequest = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", cfg.apiKey)
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return SseStreamHelper.streamSse(client, httpRequest) { _, data, emit ->
            val obj = json.parseToJsonElement(data).asObjectOrNull() ?: return@streamSse
            obj["usageMetadata"].asObjectOrNull()?.let { u ->
                val p = u["promptTokenCount"].intValOrNull() ?: 0
                val c = u["candidatesTokenCount"].intValOrNull() ?: 0
                val cached = u["cachedContentTokenCount"].intValOrNull() ?: 0
                emit(LlmStreamEvent.Usage(TokenUsage(p, c, p + c, cachedTokens = cached)))
            }
            val parts = obj["candidates"].asArrayOrNull()?.firstOrNull().asObjectOrNull()
                ?.get("content").asObjectOrNull()?.get("parts").asArrayOrNull() ?: return@streamSse
            for (partEl in parts) {
                val pObj = partEl.asObjectOrNull() ?: continue
                val text = pObj["text"].strOrNull() ?: continue
                val isThought = pObj["thought"].boolValOrNull() == true
                if (isThought) {
                    emit(LlmStreamEvent.ReasoningDelta(text))
                } else {
                    emit(LlmStreamEvent.TextDelta(text))
                }
            }
        }
    }
}
