package app.rift.messenger.auth

import android.app.Activity
import android.app.Dialog
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import app.rift.messenger.BuildConfig
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android-native port of EML Lib 2.7.3 MicrosoftAuth.
 *
 * EML's MicrosoftAuth needs Electron's BrowserWindow and cannot be loaded
 * directly into a native Android app. This reproduces its public-client flow:
 * the official Minecraft client ID, live.com desktop callback, and Xbox scope.
 */
class MicrosoftSignInManager {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun signIn(activity: Activity, onResult: (Result<String>) -> Unit) {
        activity.runOnUiThread {
            val webView = WebView(activity)
            val dialog = Dialog(activity)
            val completed = AtomicBoolean(false)

            fun finish(result: Result<String>) {
                if (!completed.compareAndSet(false, true)) return
                if (dialog.isShowing) dialog.dismiss()
                runCatching { webView.stopLoading() }
                runCatching { webView.webChromeClient = null }
                runCatching { webView.webViewClient = WebViewClient() }
                runCatching { webView.destroy() }
                onResult(result)
            }

            fun exchangeInBackground(code: String) {
                val progress = TextView(activity).apply {
                    text = "Вход завершён. Получаем токен Microsoft…"
                    textSize = 15f
                    setTextColor(android.graphics.Color.WHITE)
                    setBackgroundColor(android.graphics.Color.rgb(14, 16, 18))
                    gravity = android.view.Gravity.CENTER
                    setPadding(24, 24, 24, 24)
                }
                dialog.setContentView(progress)

                Thread({
                    val result = runCatching { exchangeAuthorizationCode(code) }
                    activity.runOnUiThread { finish(result) }
                }, "rift-microsoft-token-exchange").start()
            }

            fun handleCallback(rawUrl: String): Boolean {
                val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
                if (!uri.scheme.equals("https", ignoreCase = true) ||
                    !uri.host.equals(CALLBACK_HOST, ignoreCase = true) ||
                    uri.path != CALLBACK_PATH
                ) {
                    return false
                }

                val error = uri.getQueryParameter("error")
                if (!error.isNullOrBlank()) {
                    val description = uri.getQueryParameter("error_description")
                    finish(
                        Result.failure(
                            IllegalStateException(
                                description?.takeIf { it.isNotBlank() }
                                    ?: "Microsoft завершил вход с ошибкой: $error"
                            )
                        )
                    )
                    return true
                }

                val code = uri.getQueryParameter("code").orEmpty()
                if (code.isBlank()) {
                    finish(Result.failure(IllegalStateException("Microsoft не вернул код авторизации.")))
                } else {
                    exchangeInBackground(code)
                }
                return true
            }

            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.loadsImagesAutomatically = true
            webView.webChromeClient = WebChromeClient()
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean = handleCallback(request.url.toString())

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                    handleCallback(url)

                override fun onPageStarted(
                    view: WebView,
                    url: String,
                    favicon: android.graphics.Bitmap?
                ) {
                    if (!handleCallback(url)) super.onPageStarted(view, url, favicon)
                }
            }

            dialog.setTitle("Вход через Microsoft")
            dialog.setContentView(
                webView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            dialog.setCancelable(true)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnCancelListener {
                finish(Result.failure(InterruptedException("Вход через Microsoft отменён.")))
            }
            dialog.show()
            val metrics = activity.resources.displayMetrics
            dialog.window?.setLayout(
                (metrics.widthPixels * 0.94f).toInt(),
                (metrics.heightPixels * 0.84f).toInt()
            )

            // EML clears live.com cookies before displaying its login window.
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                if (!completed.get()) webView.loadUrl(buildAuthorizationUrl())
            }
        }
    }

    private fun buildAuthorizationUrl(): String =
        Uri.parse(AUTHORIZE_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", BuildConfig.MICROSOFT_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("cobrandid", COBRAND_ID)
            .appendQueryParameter("prompt", "select_account")
            .build()
            .toString()

    private fun exchangeAuthorizationCode(code: String): String {
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.MICROSOFT_CLIENT_ID)
            .add("code", code)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", REDIRECT_URI)
            .build()

        val request = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .header("Accept", "application/json")
            .post(body)
            .build()

        http.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val details = runCatching { JSONObject(payload) }.getOrNull()
                val description = details?.optString("error_description")
                    ?.takeIf { it.isNotBlank() }
                throw IOException(
                    description ?: "Microsoft token exchange вернул HTTP ${response.code}: ${payload.take(240)}"
                )
            }

            val token = JSONObject(payload).optString("access_token")
            if (token.isBlank()) throw IOException("Microsoft не вернул access_token.")
            return token
        }
    }

    companion object {
        private const val CLIENT_ID_EXPECTED = "00000000402b5328"
        private const val REDIRECT_URI = "https://login.live.com/oauth20_desktop.srf"
        private const val CALLBACK_HOST = "login.live.com"
        private const val CALLBACK_PATH = "/oauth20_desktop.srf"
        private const val SCOPES = "XboxLive.signin offline_access"
        private const val COBRAND_ID = "8058f65d-ce06-4c30-9559-473c9275a65d"
        private const val AUTHORIZE_ENDPOINT = "https://login.live.com/oauth20_authorize.srf"
        private const val TOKEN_ENDPOINT = "https://login.live.com/oauth20_token.srf"

        init {
            check(BuildConfig.MICROSOFT_CLIENT_ID == CLIENT_ID_EXPECTED) {
                "This flow requires the official Minecraft Microsoft client ID."
            }
        }
    }
}
