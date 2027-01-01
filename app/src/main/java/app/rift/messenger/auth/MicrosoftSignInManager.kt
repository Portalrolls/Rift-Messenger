package app.rift.messenger.auth

import android.app.Activity
import android.content.Intent
import android.net.Uri
import app.rift.messenger.BuildConfig
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Native Microsoft public-client Authorization Code + PKCE flow.
 * The Prism Client ID identifies the OAuth app; it is not an API key.
 */
class MicrosoftSignInManager {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun signIn(activity: Activity, onResult: (Result<String>) -> Unit) {
        Thread({
            val result = runCatching { authorize(activity) }
            activity.runOnUiThread { onResult(result) }
        }, "rift-microsoft-oauth").start()
    }

    private fun authorize(activity: Activity): String {
        val clientId = BuildConfig.MICROSOFT_CLIENT_ID
        require(clientId.isNotBlank()) { "Microsoft Client ID не настроен." }

        ServerSocket(0).use { server ->
            server.soTimeout = CALLBACK_TIMEOUT_MS
            val redirectUri = "http://localhost:${server.localPort}/"
            val verifier = randomUrlSafe(32)
            val challenge = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
            val state = randomUrlSafe(24)

            val authorizationUri = Uri.parse(AUTHORIZE_ENDPOINT).buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("response_mode", "query")
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("prompt", "select_account")
                .build()

            activity.runOnUiThread {
                activity.startActivity(Intent(Intent.ACTION_VIEW, authorizationUri))
            }

            val code = server.accept().use { socket ->
                require(socket.inetAddress.isLoopbackAddress) {
                    "OAuth callback пришёл не с локального устройства."
                }
                socket.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine().orEmpty()
                require(requestLine.startsWith("GET ")) { "Неверный формат OAuth callback." }
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                }

                val requestTarget = requestLine.split(' ').getOrNull(1)
                    ?: error("Не удалось прочитать OAuth callback.")
                val query = Uri.parse("http://localhost$requestTarget").encodedQuery.orEmpty()
                val parameters = parseQuery(query)
                val receivedState = parameters["state"].orEmpty()
                require(MessageDigest.isEqual(
                    state.toByteArray(Charsets.UTF_8),
                    receivedState.toByteArray(Charsets.UTF_8)
                )) { "Microsoft вернул неправильный OAuth state. Повторите вход." }

                val authorizationCode = parameters["code"].orEmpty()
                val oauthError = parameters["error"]
                val oauthDescription = parameters["error_description"]
                writeBrowserResponse(
                    socket,
                    if (authorizationCode.isNotBlank()) "Вход завершён. Вернитесь в Rift Messenger."
                    else "Не удалось завершить вход. Вернитесь в Rift Messenger."
                )
                if (!oauthError.isNullOrBlank()) {
                    error(oauthDescription?.takeIf { it.isNotBlank() } ?: "Microsoft OAuth: $oauthError")
                }
                require(authorizationCode.isNotBlank()) { "Microsoft не вернул authorization code." }
                authorizationCode
            }

            return exchangeAuthorizationCode(code, redirectUri, verifier)
        }
    }

    private fun exchangeAuthorizationCode(code: String, redirectUri: String, verifier: String): String {
        val form = FormBody.Builder()
            .add("client_id", BuildConfig.MICROSOFT_CLIENT_ID)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", verifier)
            .add("scope", SCOPES)
            .build()

        val request = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .header("Accept", "application/json")
            .post(form)
            .build()

        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errorJson = runCatching { JSONObject(body) }.getOrNull()
                val description = errorJson?.optString("error_description")
                    ?.takeIf { it.isNotBlank() }
                throw IllegalStateException(
                    description ?: "Microsoft token exchange завершился с HTTP ${response.code}."
                )
            }
            val token = JSONObject(body).optString("access_token")
            require(token.isNotBlank()) { "Microsoft не вернул access_token." }
            return token
        }
    }

    private fun parseQuery(query: String): Map<String, String> =
        query.split('&')
            .filter { it.isNotBlank() }
            .mapNotNull { part ->
                val index = part.indexOf('=')
                if (index < 0) null else {
                    URLDecoder.decode(part.substring(0, index), "UTF-8") to
                        URLDecoder.decode(part.substring(index + 1), "UTF-8")
                }
            }
            .toMap()

    private fun writeBrowserResponse(socket: java.net.Socket, message: String) {
        val body = """
            <!doctype html>
            <html lang="en"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>Rift Messenger</title>
            <body style="background:#101114;color:#f1f2f3;font:16px system-ui;padding:48px 24px">
            <main style="max-width:460px;margin:auto">
            <p style="color:#e2434b;font-weight:700;letter-spacing:.12em">RIFT MESSENGER</p>
            <h2>$message</h2><p style="color:#929ba5">Это окно можно закрыть.</p>
            </main></body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val output = socket.getOutputStream()
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        private const val CALLBACK_TIMEOUT_MS = 300_000
        private const val SCOPES = "XboxLive.SignIn XboxLive.offline_access"
        private const val AUTHORIZE_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize"
        private const val TOKEN_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    }
}
