package com.genui.learn.core.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

object LlmModelFetcher {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchModels(
        type: LlmProviderType,
        baseUrl: String,
        apiKey: String,
        client: OkHttpClient = LlmRouter.defaultClient(),
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = baseUrl.trim().trimEnd('/')
            require(trimmed.isNotEmpty()) { "请先填写 Base URL" }
            val request = when (type) {
                LlmProviderType.OPENAI, LlmProviderType.OPENAI_COMPATIBLE -> {
                    val url = when {
                        trimmed.endsWith("/models") -> trimmed
                        trimmed.endsWith("/chat/completions") -> trimmed.removeSuffix("/chat/completions") + "/models"
                        trimmed.endsWith("/v1") -> "$trimmed/models"
                        else -> "$trimmed/v1/models"
                    }
                    Request.Builder()
                        .url(url)
                        .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                        .get()
                        .build()
                }
                LlmProviderType.ANTHROPIC -> {
                    val url = if (trimmed.endsWith("/v1")) "$trimmed/models" else "$trimmed/v1/models"
                    Request.Builder()
                        .url(url)
                        .header("x-api-key", apiKey)
                        .header("anthropic-version", "2023-06-01")
                        .get()
                        .build()
                }
                LlmProviderType.GEMINI -> {
                    val url = "$trimmed/v1beta/models"
                    Request.Builder()
                        .url(url)
                        .header("x-goog-api-key", apiKey)
                        .get()
                        .build()
                }
            }

            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${body.take(200)}")
                }
                val root = json.parseToJsonElement(body).asObjectOrNull()
                    ?: error("无法解析模型列表响应")
                val ids = when (type) {
                    LlmProviderType.GEMINI -> {
                        root["models"].asArrayOrNull().orEmpty().mapNotNull { el ->
                            el.asObjectOrNull()?.get("name").strOrNull()?.removePrefix("models/")
                        }
                    }
                    else -> {
                        root["data"].asArrayOrNull().orEmpty().mapNotNull { el ->
                            el.asObjectOrNull()?.get("id").strOrNull()
                        }
                    }
                }
                ids.distinct().sorted()
            }
        }
    }
}
