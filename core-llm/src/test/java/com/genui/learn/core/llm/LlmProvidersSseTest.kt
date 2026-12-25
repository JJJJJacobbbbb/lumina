package com.genui.learn.core.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LlmProvidersSseTest {
    @Test
    fun openAiStreamsReasoningTextAndUsage() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """
                    data: {"choices":[{"delta":{"content":null,"reasoning_content":"想一想"}}],"usage":null}

                    data: {"choices":[{"delta":{"content":"你好"}}]}

                    data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":5}}

                    data: [DONE]

                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val provider = OpenAiProvider(OkHttpClient())
            val req = LlmRequest(
                config = LlmProviderConfig(
                    id = "p1", name = "Test", type = LlmProviderType.OPENAI,
                    baseUrl = server.url("/").toString(), apiKey = "sk-test", model = "gpt-4o",
                ),
                systemPrompt = "sys",
                messages = listOf(LlmMessage(LlmRole.USER, "hi")),
            )
            val events = provider.streamChat(req).toList()
            assertTrue(events.any { it is LlmStreamEvent.ReasoningDelta && it.delta == "想一想" })
            assertTrue(events.any { it is LlmStreamEvent.TextDelta && it.delta == "你好" })
            assertTrue(events.any { it is LlmStreamEvent.Usage && it.usage.totalTokens == 17 })
            assertTrue(events.any { it is LlmStreamEvent.Completed })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun anthropicStreamsThinkingAndText() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """
                    event: message_start
                    data: {"type":"message_start","message":{"usage":{"input_tokens":10}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"推导中"}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"结果是 42"}}

                    event: message_delta
                    data: {"type":"message_delta","usage":{"output_tokens":8}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val provider = AnthropicProvider(OkHttpClient())
            val req = LlmRequest(
                config = LlmProviderConfig(
                    id = "p2", name = "Claude", type = LlmProviderType.ANTHROPIC,
                    baseUrl = server.url("/").toString(), apiKey = "sk-ant", model = "claude-3-7-sonnet",
                ),
                systemPrompt = "sys",
                messages = listOf(LlmMessage(LlmRole.USER, "hi")),
            )
            val events = provider.streamChat(req).toList()
            assertTrue(events.any { it is LlmStreamEvent.ReasoningDelta && it.delta == "推导中" })
            assertTrue(events.any { it is LlmStreamEvent.TextDelta && it.delta == "结果是 42" })
            assertTrue(events.any { it is LlmStreamEvent.Usage && it.usage.totalTokens == 18 })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun modelFetcherParsesOpenAiAndGeminiLists() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"id":"deepseek-reasoner"},{"id":"deepseek-chat"}]}"""),
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"models":[{"name":"models/gemini-2.5-pro"},{"name":"models/gemini-2.5-flash"}]}"""),
        )
        server.start()
        try {
            val client = OkHttpClient()
            val openAiRes = LlmModelFetcher.fetchModels(
                type = LlmProviderType.OPENAI,
                baseUrl = server.url("/").toString(),
                apiKey = "sk-test",
                client = client,
            )
            assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), openAiRes.getOrThrow())

            val geminiRes = LlmModelFetcher.fetchModels(
                type = LlmProviderType.GEMINI,
                baseUrl = server.url("/").toString(),
                apiKey = "g-test",
                client = client,
            )
            assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-pro"), geminiRes.getOrThrow())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parsesDeepSeekAndAnthropicCacheTokensAndInjectsCacheControl() = runTest {
        val server = MockWebServer()
        // 1. DeepSeek-style OpenAI-compatible usage with prompt_cache_hit_tokens
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """
                    data: {"choices":[{"delta":{"content":"OK"}}]}

                    data: {"choices":[],"usage":{"prompt_tokens":2000,"completion_tokens":50,"prompt_cache_hit_tokens":1600}}

                    data: [DONE]

                    """.trimIndent(),
                ),
        )
        // 2. Anthropic multi-turn with cache_control + cache_read_input_tokens
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """
                    event: message_start
                    data: {"type":"message_start","message":{"usage":{"input_tokens":200,"cache_read_input_tokens":1800,"cache_creation_input_tokens":0}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Done"}}

                    event: message_delta
                    data: {"type":"message_delta","usage":{"output_tokens":40}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val client = OkHttpClient()
            val dsEvents = OpenAiProvider(client).streamChat(
                LlmRequest(
                    config = LlmProviderConfig(
                        id = "ds", name = "DeepSeek", type = LlmProviderType.OPENAI_COMPATIBLE,
                        baseUrl = server.url("/").toString(), apiKey = "sk-ds", model = "deepseek-chat",
                    ),
                    systemPrompt = "static\n\npersona",
                    systemPromptStaticPrefix = "static",
                    cacheKey = "conv-1",
                    messages = listOf(LlmMessage(LlmRole.USER, "hi")),
                ),
            ).toList()
            val dsUsage = dsEvents.filterIsInstance<LlmStreamEvent.Usage>().single().usage
            assertEquals(2000, dsUsage.promptTokens)
            assertEquals(1600, dsUsage.cachedTokens)
            val dsReqBody = server.takeRequest().body.readUtf8()
            // Third-party relay must NOT receive OpenAI-only prompt_cache_key
            assertFalse(dsReqBody.contains("prompt_cache_key"))

            val claudeEvents = AnthropicProvider(client).streamChat(
                LlmRequest(
                    config = LlmProviderConfig(
                        id = "cl", name = "Claude", type = LlmProviderType.ANTHROPIC,
                        baseUrl = server.url("/").toString(), apiKey = "sk-ant", model = "claude-sonnet-4-5",
                    ),
                    systemPrompt = "static_protocol\n\n【角色与讲解风格】\n自定义",
                    systemPromptStaticPrefix = "static_protocol",
                    cacheKey = "conv-2",
                    messages = listOf(
                        LlmMessage(LlmRole.USER, "turn 1"),
                        LlmMessage(LlmRole.ASSISTANT, "reply 1"),
                        LlmMessage(LlmRole.USER, "turn 2"),
                    ),
                ),
            ).toList()
            val claudeUsage = claudeEvents.filterIsInstance<LlmStreamEvent.Usage>().single().usage
            assertEquals(2000, claudeUsage.promptTokens)
            assertEquals(1800, claudeUsage.cachedTokens)
            val claudeReqBody = server.takeRequest().body.readUtf8()
            assertTrue(claudeReqBody.contains("\"cache_control\":{\"type\":\"ephemeral\"}"))
        } finally {
            server.shutdown()
        }
    }
}
