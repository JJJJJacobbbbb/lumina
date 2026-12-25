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

class AnthropicProvider(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : LlmProvider {

    override fun streamChat(request: LlmRequest): Flow<LlmStreamEvent> {
        val cfg = request.config
        val base = cfg.baseUrl.trim().trimEnd('/')
        val endpoint = if (base.endsWith("/v1/messages")) base else "$base/v1/messages"

        val effectiveEffort = ReasoningCapabilityResolver.resolveEffective(
            providerType = LlmProviderType.ANTHROPIC,
            modelId = cfg.model,
            requested = ReasoningEffort.fromWire(cfg.reasoningEffort),
        )
        val thinkingBudget = when (effectiveEffort) {
            ReasoningEffort.LOW -> 2048
            ReasoningEffort.HIGH -> 10240
            ReasoningEffort.XHIGH -> 20480
            ReasoningEffort.MAX -> 32768
            else -> null
        }
        val baseMaxTokens = cfg.maxTokens ?: 16384
        val resolvedMaxTokens = if (thinkingBudget != null) {
            maxOf(baseMaxTokens, thinkingBudget + 4096)
        } else {
            baseMaxTokens
        }

        val payload = buildJsonObject {
            put("model", cfg.model)
            put("stream", true)
            put("max_tokens", resolvedMaxTokens)
            if (thinkingBudget != null) {
                // Anthropic extended thinking requires temperature to be omitted or 1.0
                put("thinking", buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", thinkingBudget)
                })
            } else {
                cfg.temperature?.let { put("temperature", it) }
            }
            val cacheControlObj = buildJsonObject { put("type", "ephemeral") }
            if (request.systemPrompt.isNotBlank()) {
                val staticPrefix = request.systemPromptStaticPrefix?.trim().orEmpty()
                put("system", buildJsonArray {
                    if (staticPrefix.isNotEmpty() && request.systemPrompt.startsWith(staticPrefix)) {
                        val suffix = request.systemPrompt.removePrefix(staticPrefix).trim()
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", staticPrefix)
                            put("cache_control", cacheControlObj)
                        })
                        if (suffix.isNotEmpty()) {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", suffix)
                                put("cache_control", cacheControlObj)
                            })
                        }
                    } else {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", request.systemPrompt)
                            put("cache_control", cacheControlObj)
                        })
                    }
                })
            }
            val nonSystemMessages = request.messages.filter { it.role != LlmRole.SYSTEM }
            val historyBreakpointIdx = if (nonSystemMessages.size >= 2) nonSystemMessages.lastIndex - 1 else -1
            put("messages", buildJsonArray {
                nonSystemMessages.forEachIndexed { msgIdx, msg ->
                    val markCacheBreakpoint = msgIdx == historyBreakpointIdx
                    val hasText = msg.text.isNotBlank()
                    add(buildJsonObject {
                        put("role", if (msg.role == LlmRole.USER) "user" else "assistant")
                        put("content", buildJsonArray {
                            msg.images.forEachIndexed { imgIdx, img ->
                                val isLastBlock = !hasText && imgIdx == msg.images.lastIndex
                                add(buildJsonObject {
                                    put("type", "image")
                                    put("source", buildJsonObject {
                                        put("type", "base64")
                                        put("media_type", img.mimeType)
                                        put("data", img.base64Data)
                                    })
                                    if (markCacheBreakpoint && isLastBlock) {
                                        put("cache_control", cacheControlObj)
                                    }
                                })
                            }
                            if (hasText) {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", msg.text)
                                    if (markCacheBreakpoint) {
                                        put("cache_control", cacheControlObj)
                                    }
                                })
                            }
                        })
                    })
                }
            })
            cfg.extraParams?.entries?.sortedBy { it.key }?.forEach { (k, v) -> put(k, v) }
        }

        val httpRequest = Request.Builder()
            .url(endpoint)
            .header("x-api-key", cfg.apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        var inputTokens = 0
        var cacheReadTokens = 0
        var cacheWriteTokens = 0
        return SseStreamHelper.streamSse(client, httpRequest) { eventType, data, emit ->
            val obj = json.parseToJsonElement(data).asObjectOrNull() ?: return@streamSse
            when (eventType ?: obj["type"].strOrNull()) {
                "message_start" -> {
                    val u = obj["message"].asObjectOrNull()?.get("usage").asObjectOrNull()
                    val uncached = u?.get("input_tokens").intValOrNull() ?: 0
                    cacheReadTokens = u?.get("cache_read_input_tokens").intValOrNull() ?: 0
                    cacheWriteTokens = u?.get("cache_creation_input_tokens").intValOrNull() ?: 0
                    inputTokens = uncached + cacheReadTokens + cacheWriteTokens
                }
                "content_block_delta" -> {
                    val delta = obj["delta"].asObjectOrNull() ?: return@streamSse
                    when (delta["type"].strOrNull()) {
                        "text_delta" -> delta["text"].strOrNull()?.let { emit(LlmStreamEvent.TextDelta(it)) }
                        "thinking_delta" -> delta["thinking"].strOrNull()?.let { emit(LlmStreamEvent.ReasoningDelta(it)) }
                    }
                }
                "message_delta" -> {
                    val out = obj["usage"].asObjectOrNull()?.get("output_tokens").intValOrNull() ?: 0
                    emit(
                        LlmStreamEvent.Usage(
                            TokenUsage(
                                promptTokens = inputTokens,
                                completionTokens = out,
                                totalTokens = inputTokens + out,
                                cachedTokens = cacheReadTokens,
                                cacheWriteTokens = cacheWriteTokens,
                            ),
                        ),
                    )
                }
                "message_stop" -> emit(LlmStreamEvent.Completed)
                "error" -> {
                    val msg = obj["error"].asObjectOrNull()?.get("message").strOrNull() ?: "Anthropic error"
                    emit(LlmStreamEvent.Error(msg))
                }
            }
        }
    }
}
