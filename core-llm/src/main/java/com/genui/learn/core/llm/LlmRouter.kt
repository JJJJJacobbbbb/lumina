package com.genui.learn.core.llm

import kotlinx.coroutines.flow.Flow
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class LlmRouter(
    private val client: OkHttpClient = defaultClient(),
) : LlmProvider {
    private val openAi = OpenAiProvider(client)
    private val anthropic = AnthropicProvider(client)
    private val gemini = GeminiProvider(client)

    override fun streamChat(request: LlmRequest): Flow<LlmStreamEvent> = when (request.config.type) {
        LlmProviderType.OPENAI, LlmProviderType.OPENAI_COMPATIBLE -> openAi.streamChat(request)
        LlmProviderType.ANTHROPIC -> anthropic.streamChat(request)
        LlmProviderType.GEMINI -> gemini.streamChat(request)
    }

    /** Clears pooled/half-open sockets after a background/VPN ECONNABORTED so retries open a fresh TCP connection. */
    fun evictIdleConnections() {
        runCatching { client.connectionPool.evictAll() }
    }

    private class KeepAliveSocketFactory(
        private val delegate: SocketFactory = getDefault(),
    ) : SocketFactory() {
        private fun configure(socket: Socket): Socket = socket.apply {
            runCatching { keepAlive = true }
            runCatching { tcpNoDelay = true }
        }

        override fun createSocket(): Socket = configure(delegate.createSocket())
        override fun createSocket(host: String?, port: Int): Socket =
            configure(delegate.createSocket(host, port))
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            configure(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress?, port: Int): Socket =
            configure(delegate.createSocket(host, port))
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            configure(delegate.createSocket(address, port, localAddress, localPort))
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .socketFactory(KeepAliveSocketFactory())
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // SSE streams stay open
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
