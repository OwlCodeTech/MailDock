package com.maildock.android.push

import android.content.Context
import com.maildock.android.core.MailDockRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

class NtfyWebSocketTransport(private val runtime: MailDockRuntime) : PushTransport {
    override val id = "ntfy_ws"
    override val displayName = "ntfy / WebSocket"
    private val client by lazy {
        OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).followRedirects(false).build()
    }
    private var job: Job? = null
    @Volatile private var status = "未连接"

    override fun statusSummary() = status

    private fun request(): Request.Builder {
        val url = runtime.preferences.ntfyWsUrl
        require(url.startsWith("wss://", ignoreCase = true))
        return Request.Builder().url(url)
    }

    override fun isAvailable(context: Context) = runCatching { request() }.isSuccess

    private fun update(value: String) {
        status = value
        runtime.repository.pushStatusChanged(value)
    }

    override suspend fun start(context: Context) {
        stop(context)
        val builder = request()
        val token = runtime.preferences.ntfyWsToken
        if (token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
        val request = builder.build()
        update("正在连接 WebSocket")
        job = runtime.scope.launch {
            var retry = 3
            while (isActive) {
                val frames = Channel<String>(16)
                val listener = object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        frames.trySend("") // A successful handshake resets the retry delay.
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.isNotEmpty() && text.length <= 65536) frames.trySend(text)
                    }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        if (bytes.size <= 65536) onMessage(webSocket, bytes.utf8())
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, null)
                        frames.close()
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { frames.close() }
                }
                val socket = client.newWebSocket(request, listener)
                try {
                    for (frame in frames) {
                        if (frame.isEmpty()) {
                            retry = 3
                            update("WebSocket 已连接")
                        } else runtime.payloads.process(frame)
                    }
                } finally {
                    socket.cancel()
                    frames.cancel()
                }
                update("WebSocket 已断开，${retry} 秒后重试")
                delay(retry * 1000L)
                retry = (retry * 2).coerceAtMost(120)
            }
        }
    }

    override suspend fun stop(context: Context) {
        job?.cancelAndJoin()
        job = null
        status = "未连接"
    }
}
