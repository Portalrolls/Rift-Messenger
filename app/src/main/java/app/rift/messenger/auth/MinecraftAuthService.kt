package app.rift.messenger.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class MinecraftIdentity(
    val accessToken: String,
    val uuid: String?,
    val username: String?,
    val skinUrl: String?
)

/**
 * Exchanges the short-lived Microsoft access token for a Minecraft Services
 * access token. Only the final Messenger session is persisted by TokenVault.
 */
class MinecraftAuthService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun exchangeMicrosoftToken(msaAccessToken: String): MinecraftIdentity =
        withContext(Dispatchers.IO) {
            require(msaAccessToken.isNotBlank()) { "Microsoft не вернул access token." }

            val xboxRequest = JSONObject()
                .put("Properties", JSONObject()
                    .put("AuthMethod", "RPS")
                    .put("SiteName", "user.auth.xboxlive.com")
                    .put("RpsTicket", "d=" + msaAccessToken))
                .put("RelyingParty", "http://auth.xboxlive.com")
                .put("TokenType", "JWT")

            val xbox = postJson(
                "https://user.auth.xboxlive.com/user/authenticate",
                xboxRequest
            )
            val xboxToken = xbox.optString("Token")
            val userHash = xbox.optJSONObject("DisplayClaims")
                ?.optJSONArray("xui")
                ?.optJSONObject(0)
                ?.optString("uhs")
                .orEmpty()
            check(xboxToken.isNotBlank() && userHash.isNotBlank()) {
                "Xbox Live не вернул токен пользователя."
            }

            val xstsRequest = JSONObject()
                .put("Properties", JSONObject()
                    .put("SandboxId", "RETAIL")
                    .put("UserTokens", JSONArray().put(xboxToken)))
                .put("RelyingParty", "rp://api.minecraftservices.com/")
                .put("TokenType", "JWT")

            val xsts = postJson(
                "https://xsts.auth.xboxlive.com/xsts/authorize",
                xstsRequest
            )
            val xstsToken = xsts.optString("Token")
            check(xstsToken.isNotBlank()) {
                "Xbox XSTS не выдал токен доступа."
            }

            val minecraftRequest = JSONObject()
                .put("identityToken", "XBL3.0 x=" + userHash + ";" + xstsToken)
            val minecraft = postJson(
                "https://api.minecraftservices.com/authentication/login_with_xbox",
                minecraftRequest
            )
            val minecraftToken = minecraft.optString("access_token")
            check(minecraftToken.isNotBlank()) {
                "Minecraft Services не вернул access token."
            }

            // Match EML Lib MicrosoftAuth: verify Java Edition ownership.
            val entitlementsRequest = Request.Builder()
                .url("https://api.minecraftservices.com/entitlements/mcstore")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + minecraftToken)
                .get()
                .build()

            val entitlements = client.newCall(entitlementsRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("Не удалось проверить Minecraft entitlement: HTTP " + response.code)
                }
                JSONObject(body)
            }
            val ownedItems = entitlements.optJSONArray("items") ?: JSONArray()
            val ownsJava = (0 until ownedItems.length()).any { index ->
                val itemName = ownedItems.optJSONObject(index)?.optString("name").orEmpty()
                itemName == "product_minecraft" || itemName == "game_minecraft"
            }
            check(ownsJava) {
                "Для этого Microsoft-аккаунта не подтверждена покупка Minecraft Java Edition."
            }

            val profileRequest = Request.Builder()
                .url("https://api.minecraftservices.com/minecraft/profile")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + minecraftToken)
                .get()
                .build()

            val profile = client.newCall(profileRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException(
                        if (response.code == 404) {
                            "Для этого аккаунта не найден профиль Minecraft Java."
                        } else {
                            "Не удалось получить профиль Minecraft: HTTP " + response.code
                        }
                    )
                }
                JSONObject(body)
            }

            val skins = profile.optJSONArray("skins")
            val skinUrl = skins?.optJSONObject(0)?.optString("url")
                ?.takeIf { it.isNotBlank() }

            MinecraftIdentity(
                accessToken = minecraftToken,
                uuid = profile.optString("id").takeIf { it.isNotBlank() },
                username = profile.optString("name").takeIf { it.isNotBlank() },
                skinUrl = skinUrl
            )
        }

    private fun postJson(url: String, payload: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()

        return client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val serverCode = runCatching {
                    JSONObject(body).optLong("XErr", 0L)
                }.getOrDefault(0L)
                val message = when (serverCode) {
                    2148916233L -> "Xbox не разрешил авторизацию этого аккаунта."
                    2148916235L -> "Xbox Live недоступен для региона аккаунта."
                    2148916238L -> "Xbox Live отклонил авторизацию аккаунта."
                    else -> "Ошибка Microsoft / Xbox: HTTP " + response.code
                }
                throw IOException(message)
            }
            JSONObject(body)
        }
    }
}
