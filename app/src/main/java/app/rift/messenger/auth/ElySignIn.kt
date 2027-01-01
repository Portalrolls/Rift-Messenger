package app.rift.messenger.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.rift.messenger.data.Edge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID

/**
 * Вход через Ely.by (OAuth2), те же параметры, что в MC-Messenger:
 * client_id=uclient, redirect http://127.0.0.1:29123/oauth2/ely.
 * Редирект перехватывается во встроенном WebView, код меняется на токен,
 * затем берётся профиль и скин, и токен отправляется в мессенджер (provider=ely).
 */
object ElySignIn {
    const val CLIENT_ID = "uclient"
    private const val CLIENT_SECRET = "KPapApmB4JpjLQ63b_LzZ_PVrGKNEJeu8mGe1NZHxAQpGssI039iZmvZjnmAxZX3"
    const val REDIRECT = "http://127.0.0.1:29123/oauth2/ely"
    private const val SCOPE = "account_info offline_access minecraft_server_session"

    data class Result(val accessToken: String, val refreshToken: String?, val username: String, val uuid: String?, val skinUrl: String?)

    fun newState(): String = UUID.randomUUID().toString().replace("-", "")

    fun authorizeUrl(state: String): String = Uri.parse("https://account.ely.by/oauth2/v1").buildUpon()
        .appendQueryParameter("client_id", CLIENT_ID)
        .appendQueryParameter("redirect_uri", REDIRECT)
        .appendQueryParameter("response_type", "code")
        .appendQueryParameter("scope", SCOPE)
        .appendQueryParameter("state", state)
        .appendQueryParameter("prompt", "select_account")
        .build().toString()

    suspend fun exchange(code: String): Result = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("client_id", CLIENT_ID)
            .add("client_secret", CLIENT_SECRET)
            .add("redirect_uri", REDIRECT)
            .build()
        val tokenJson = Edge.client.newCall(Request.Builder().url("https://account.ely.by/api/oauth2/v1/token").post(form).build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            val o = runCatching { JSONObject(body) }.getOrNull()
            if (!res.isSuccessful || o == null || o.optString("access_token").isBlank()) {
                error(o?.optString("message")?.ifBlank { null } ?: o?.optString("error_description")?.ifBlank { null } ?: "Ely.by отклонил вход (HTTP ${res.code}).")
            }
            o
        }
        val access = tokenJson.getString("access_token")
        val refresh = tokenJson.optString("refresh_token").ifBlank { null }
        val info = Edge.client.newCall(Request.Builder().url("https://account.ely.by/api/account/v1/info").header("Authorization", "Bearer $access").build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("Не удалось получить профиль Ely.by (HTTP ${res.code}).")
            JSONObject(body)
        }
        val username = info.optString("username")
        val uuid = info.optString("uuid").ifBlank { null }
        val skin = runCatching {
            Edge.client.newCall(Request.Builder().url("https://skinsystem.ely.by/textures/" + Uri.encode(username)).build()).execute().use { res ->
                if (!res.isSuccessful) return@use null
                JSONObject(res.body?.string().orEmpty()).optJSONObject("SKIN")?.optString("url")?.ifBlank { null }
            }
        }.getOrNull()
        Result(access, refresh, username, uuid, skin)
    }

    /** Подготовить WebView: чистые куки, перехват редиректа на 127.0.0.1. */
    @SuppressLint("SetJavaScriptEnabled")
    fun setup(webView: WebView, state: String, onCode: (String) -> Unit, onError: (String) -> Unit) {
        CookieManager.getInstance().removeAllCookies(null)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.userAgentString = webView.settings.userAgentString + " UndefinedClient"
        webView.webViewClient = object : WebViewClient() {
            private fun handle(url: String): Boolean {
                if (!url.startsWith(REDIRECT)) return false
                val uri = Uri.parse(url)
                val code = uri.getQueryParameter("code")
                val back = uri.getQueryParameter("state")
                when {
                    uri.getQueryParameter("error") != null -> onError(uri.getQueryParameter("error_description") ?: "Вход отменён.")
                    code.isNullOrBlank() -> onError("Ely.by не вернул код входа.")
                    back != state -> onError("Ответ Ely.by не прошёл проверку. Повторите вход.")
                    else -> onCode(code)
                }
                return true
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = handle(request.url.toString())
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handle(url)
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (url.startsWith(REDIRECT)) { view.stopLoading(); handle(url) }
            }
        }
        webView.loadUrl(authorizeUrl(state))
    }
}
