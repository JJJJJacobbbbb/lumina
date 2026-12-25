package com.genui.learn.core.llm

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources

internal object SseStreamHelper {
    fun streamSse(
        client: OkHttpClient,
        httpRequest: Request,
        onEvent: (eventType: String?, data: String, emit: (LlmStreamEvent) -> Unit) -> Unit,
    ): Flow<LlmStreamEvent> = callbackFlow {
        val factory = EventSources.createFactory(client)
        var completed = false
        val source = factory.newEventSource(
            httpRequest,
            object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String,
                ) {
                    val trimmed = data.trim()
                    if (trimmed.isEmpty()) return
                    if (trimmed == "[DONE]") {
                        if (!completed) {
                            completed = true
                            trySend(LlmStreamEvent.Completed)
                        }
                        close()
                        return
                    }
                    try {
                        onEvent(type, data) { ev ->
                            if (ev is LlmStreamEvent.Completed) completed = true
                            trySend(ev)
                        }
                    } catch (e: Exception) {
                        trySend(LlmStreamEvent.Error("Parse error: ${e.message}"))
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    if (!completed) {
                        completed = true
                        trySend(LlmStreamEvent.Completed)
                    }
                    close()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    val rawCode = response?.code
                    val isMidStreamTransportFailure = rawCode != null && rawCode in 200..299
                    val effectiveHttpCode = if (isMidStreamTransportFailure) null else rawCode
                    val bodySnippet = if (!isMidStreamTransportFailure) {
                        try {
                            response?.body?.string()?.take(400)
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                    val detail = bodySnippet?.takeIf { it.isNotBlank() } ?: t?.message ?: "Network error"
                    if (!completed) {
                        trySend(LlmStreamEvent.Error(detail, effectiveHttpCode))
                    }
                    close()
                }
            },
        )
        awaitClose { source.cancel() }
    }
}
