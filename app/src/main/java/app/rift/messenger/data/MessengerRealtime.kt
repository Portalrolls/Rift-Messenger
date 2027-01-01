package app.rift.messenger.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * MC-Messenger pushes live updates through SSE. Its current desktop client uses
 * /api/messenger/stream?token=...; keep the URL out of logs and attach the
 * normal Authorization header as well.
 */
class MessengerRealtime(
    private val apiBase: String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    private var source: EventSource? = null
    @Volatile private var stopped = true

    fun connect(
        sessionToken: String,
        onEvent: (String, JsonObject) -> Unit,
        onFailure: () -> Unit,
        onUnauthorized: () -> Unit
    ) {
        close()
        if (sessionToken.isBlank()) return
        stopped = false

        val base = apiBase.trimEnd('/') + "/"
        val encoded = URLEncoder.encode(sessionToken, StandardCharsets.UTF_8.name())
        val request = Request.Builder()
            .url(base + "api/messenger/stream?token=" + encoded)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("Authorization", "Bearer " + sessionToken)
            .header("User-Agent", "Rift-Messenger-Android")
            .get()
            .build()

        source = EventSources.createFactory(http).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    if (stopped) return
                    val payload = runCatching {
                        JsonParser.parseString(data).asJsonObject
                    }.getOrNull() ?: return
                    onEvent(type?.takeIf { it.isNotBlank() } ?: "message", payload)
                }

                override fun onFailure(
                    eventSource: EventSource,
                    t: Throwable?,
                    response: okhttp3.Response?
                ) {
                    source = null
                    if (!stopped) {
                        if (response?.code == 401) {
                            stopped = true
                            onUnauthorized()
                        } else {
                            onFailure()
                        }
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    source = null
                    if (!stopped) onFailure()
                }
            }
        )
    }

    fun close() {
        stopped = true
        source?.cancel()
        source = null
    }
}
