package app.rift.messenger.hosting

import app.rift.messenger.security.TokenVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/*
 * Публичный адрес своего сервера через реле MC-Messenger — порт game-relay.ts:
 * POST /api/relay/reservations выдаёт постоянный адрес вида nick.uprojects.site,
 * POST /api/relay/sessions открывает сессию, а control-сокет relay.uprojects.site:25570
 * получает строки CONNECT <id> на каждого игрока — под них открываются DATA-каналы,
 * которые перекачивают байты в локальный порт сервера.
 */

object RelayTunnel {
    /** Резервации всегда уходят на московский вход, даже если сайт открыт через Европу. */
    private const val EDGE_MSK = "https://uprojects.site/client/"
    private const val RELAY_HOST_DEFAULT = "relay.uprojects.site"
    private const val RELAY_PORT_DEFAULT = 25570

    data class Reservation(val publicHost: String, val publicPort: Int, val publicSlug: String)
    data class Session(
        val sessionId: String,
        val tunnelToken: String,
        val publicHost: String,
        val publicPort: Int,
        val tunnelHost: String,
        val tunnelPort: Int,
        val localPort: Int,
        val expiresAt: Long
    )

    private val json = "application/json; charset=utf-8".toMediaType()
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun token(): String = TokenVault.currentToken().orEmpty()

    private fun call(relPath: String, method: String, body: JSONObject? = null, base: String = EDGE_MSK): JSONObject? =
        runCatching {
            val builder = Request.Builder()
                .url(base.trimEnd('/') + "/api/relay" + relPath)
                .header("User-Agent", "Undefined-Client")
                .header("Accept", "application/json")
                .header("x-uc-no-failover", "1")
            token().takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
            if (body != null) builder.post(body.toString().toRequestBody(json))
            if (method == "DELETE") builder.delete()
            http.newCall(builder.build()).execute().use { res ->
                val text = res.body?.string().orEmpty().trim()
                if (text.isBlank()) return@runCatching null
                runCatching { JSONObject(text) }.getOrNull()
            }
        }.getOrNull()

    /** Постоянный адрес вида nick.uprojects.site — как reserveHostedAddress(). */
    suspend fun reserveAddress(serverId: String, nickname: String): Result<Reservation> = withContext(Dispatchers.IO) {
        runCatching {
            val t = token()
            require(t.isNotBlank()) { "no_messenger_session" }
            val data = call("/reservations", "POST", JSONObject().put("serverId", serverId).put("nickname", nickname))
                ?: error("reservation_failed")
            if (data.has("error")) error(data.optString("error", "reservation_failed"))
            val host = data.optString("publicHost")
            val port = data.optInt("publicPort")
            require(host.isNotBlank() && port > 0) { "reservation_failed" }
            Reservation(host, port, data.optString("publicSlug"))
        }
    }

    suspend fun releaseAddress(serverId: String) = withContext(Dispatchers.IO) {
        runCatching { call("/reservations/${java.net.URLEncoder.encode(serverId, "UTF-8")}", "DELETE") }
    }

    /** Открыть сессию реле — как startTunnel() без LAN-мира, только свой сервер. */
    suspend fun createSession(localPort: Int, serverId: String): Result<Session> = withContext(Dispatchers.IO) {
        runCatching {
            val t = token()
            require(t.isNotBlank()) { "no_messenger_session" }
            val data = call("/sessions", "POST", JSONObject().put("localPort", localPort).put("serverId", serverId))
                ?: error("relay_create_failed")
            if (data.has("error")) error(data.optString("error", "relay_create_failed"))
            val sessionId = data.optString("sessionId")
            val tunnelToken = data.optString("tunnelToken")
            require(sessionId.isNotBlank() && tunnelToken.isNotBlank()) { "relay_create_failed" }
            Session(
                sessionId = sessionId,
                tunnelToken = tunnelToken,
                publicHost = data.optString("publicHost"),
                publicPort = data.optInt("publicPort"),
                tunnelHost = data.optString("tunnelHost", data.optString("publicHost", RELAY_HOST_DEFAULT)),
                tunnelPort = data.optInt("tunnelPort", RELAY_PORT_DEFAULT),
                localPort = localPort,
                expiresAt = data.optLong("expiresAt", System.currentTimeMillis() + 4 * 3600_000L)
            )
        }
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        runCatching { call("/sessions/${java.net.URLEncoder.encode(sessionId, "UTF-8")}", "DELETE") }
    }

    /** Строка из потока без буферизации: остаток возвращается в поток. */
    private fun readLineBytes(input: java.io.PushbackInputStream, limit: Int = 4096): String? {
        val buf = ByteArray(limit)
        var n = 0
        while (n < limit) {
            val b = input.read()
            if (b < 0) return if (n == 0) null else String(buf, 0, n, Charsets.UTF_8)
            if (b == '\n'.code) {
                var end = n
                if (end > 0 && buf[end - 1] == '\r'.code.toByte()) end -= 1
                return String(buf, 0, end, Charsets.UTF_8)
            }
            buf[n] = b.toByte(); n += 1
        }
        return String(buf, 0, n, Charsets.UTF_8)
    }

    private fun tunnelConnectHost(host: String): String =
        if (host.trim().lowercase() == "uprojects.site") RELAY_HOST_DEFAULT else host

    /**
     * Control-сокет туннеля: держит адрес живым, на CONNECT игрока открывает DATA-канал
     * в локальный порт сервера. Полный порт attachHostControl() + openDataChannel().
     */
    class Control(
        private val session: Session,
        private val onLog: (String) -> Unit,
        private val onDropped: () -> Unit
    ) {
        @Volatile private var closed = false
        private var socket: Socket? = null

        fun start() {
            Thread({
                var attempt = 0
                while (!closed) {
                    try {
                        attachOnce()
                        attempt = 0
                    } catch (e: Exception) {
                        if (closed) return@Thread
                        attempt += 1
                        onLog("Реле оборвалось, поднимаю адрес заново… (${e.message ?: "ошибка"})")
                    }
                    if (closed) break
                    val delay = minOf(30_000L, 2000L * (1L shl minOf(attempt, 4)))
                    try { Thread.sleep(delay) } catch (_: InterruptedException) { return@Thread }
                }
            }, "rift-relay-control").apply { isDaemon = true }.start()
        }

        fun close() {
            closed = true
            runCatching { socket?.close() }
        }

        private fun attachOnce() {
            val sock = Socket()
            socket = sock
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.connect(InetSocketAddress(tunnelConnectHost(session.tunnelHost), session.tunnelPort), 10_000)
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
            writer.write("HOST ${session.sessionId} ${session.tunnelToken}\n")
            writer.flush()
            val hello = reader.readLine() ?: error("socket_closed")
            if (!Regex("^OK\\s+HOST", RegexOption.IGNORE_CASE).containsMatchIn(hello)) {
                error("tunnel_handshake_failed")
            }
            onLog("Публичный адрес поднят: ${session.publicHost}:${session.publicPort}")

            var lastPong = System.currentTimeMillis()
            var pongSeen = false
            val pulseStarted = System.currentTimeMillis()
            val beat = object : Thread("rift-relay-pulse") {
                override fun run() {
                    while (!closed && !sock.isClosed) {
                        if (pongSeen && System.currentTimeMillis() - lastPong > 60_000) {
                            runCatching { sock.close() }
                            return
                        }
                        // Старое реле не читает PING: пара проб — и останавливаемся.
                        if (!pongSeen && System.currentTimeMillis() - pulseStarted > 20_000) return
                        runCatching {
                            writer.write("PING\n")
                            writer.flush()
                        }.onFailure { runCatching { sock.close() } }
                        try { sleep(20_000) } catch (_: InterruptedException) { return }
                    }
                }
            }
            beat.isDaemon = true
            beat.start()

            try {
                while (!closed) {
                    val line = reader.readLine() ?: break
                    val text = line.trim()
                    when {
                        Regex("^PONG\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> {
                            lastPong = System.currentTimeMillis()
                            pongSeen = true
                        }
                        else -> {
                            val m = Regex("^CONNECT\\s+(\\S+)", RegexOption.IGNORE_CASE).find(text) ?: continue
                            openDataChannel(m.groupValues[1])
                        }
                    }
                }
            } finally {
                runCatching { beat.interrupt() }
                runCatching { sock.close() }
            }
            if (!closed) onDropped()
        }

        private fun openDataChannel(connId: String) {
            val data = Socket()
            data.tcpNoDelay = true
            data.connect(InetSocketAddress(tunnelConnectHost(session.tunnelHost), session.tunnelPort), 10_000)
            // Строку хендшейка читаем побайтово: буферизованный reader выгрыз бы из потока
            // игровые байты, идущие сразу после "OK DATA" (в ПК-клиенте это socket.unshift).
            val input = java.io.PushbackInputStream(data.getInputStream(), 4096)
            val writer = BufferedWriter(OutputStreamWriter(data.getOutputStream(), Charsets.UTF_8))
            writer.write("DATA ${session.sessionId} ${session.tunnelToken} $connId\n")
            writer.flush()
            val hello = readLineBytes(input) ?: run { runCatching { data.close() }; return }
            if (!Regex("^OK\\s+DATA", RegexOption.IGNORE_CASE).containsMatchIn(hello)) {
                runCatching { data.close() }
                return
            }
            val local = Socket()
            runCatching { local.connect(InetSocketAddress("127.0.0.1", session.localPort), 5000) }.onFailure {
                runCatching { data.close() }
                return
            }
            // Перекачка байтов в обе стороны: игрок ↔ сервер, как pipeStreams в ПК-клиенте.
            val up = Thread {
                runCatching { local.getInputStream().copyTo(data.getOutputStream()) }
                runCatching { data.close() }
                runCatching { local.close() }
            }
            val down = Thread {
                runCatching { input.copyTo(local.getOutputStream()) }
                runCatching { local.close() }
                runCatching { data.close() }
            }
            up.isDaemon = true; down.isDaemon = true
            up.start(); down.start()
        }
    }
}
