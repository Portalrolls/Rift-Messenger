package app.rift.messenger.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Смена скина и плаща, как applyCosmetics / uploadSkinToEly в launcher.ts:
 *  - Microsoft: api.minecraftservices.com/minecraft/profile/skins (multipart) и capes/active;
 *  - Ely.by: ely.by/skins/upload + /skins/wear с токеном аккаунта; если сайт не принял —
 *    открываем личный кабинет Ely.by (openWeb), как делает десктопный клиент.
 */
object SkinApply {
    data class Outcome(val ok: Boolean, val message: String, val openWeb: String? = null)
    data class Cape(val id: String, val name: String, val url: String, val active: Boolean)

    private const val MC = "https://api.minecraftservices.com/minecraft/profile"
    const val ELY_WEB = "https://ely.by/skins"

    suspend fun applySkin(token: String?, provider: String?, png: ByteArray, slim: Boolean): Outcome = withContext(Dispatchers.IO) {
        if (token.isNullOrBlank()) return@withContext Outcome(false, "Войдите заново, чтобы менять скин с телефона.", if (provider == "ely") ELY_WEB else null)
        runCatching {
            if (provider == "ely") elyUpload(token, png, slim)
            else {
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("variant", if (slim) "slim" else "classic")
                    .addFormDataPart("file", "skin.png", png.toRequestBody("image/png".toMediaType()))
                    .build()
                Edge.client.newCall(Request.Builder().url("$MC/skins").header("Authorization", "Bearer $token").post(body).build())
                    .execute().use { r ->
                        when {
                            r.isSuccessful -> Outcome(true, "Скин применён")
                            r.code == 429 -> Outcome(false, "Слишком часто. Подождите минуту и попробуйте снова.")
                            r.code == 401 -> Outcome(false, "Сессия Minecraft истекла. Войдите заново.")
                            else -> Outcome(false, "Не удалось применить скин (HTTP ${r.code}).")
                        }
                    }
            }
        }.getOrElse { Outcome(false, it.message ?: "Не удалось применить скин.") }
    }

    private fun elyUpload(token: String, png: ByteArray, slim: Boolean): Outcome {
        fun attempt(bearer: Boolean): Pair<Int, JSONObject?> {
            val b = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "skin.png", png.toRequestBody("image/png".toMediaType()))
                .addFormDataPart("is_slim", if (slim) "1" else "0")
            if (!bearer) b.addFormDataPart("access_token", token)
            val req = Request.Builder().url("https://ely.by/skins/upload").header("Accept", "application/json").post(b.build())
            if (bearer) req.header("Authorization", "Bearer $token")
            return Edge.client.newCall(req.build()).execute().use { r ->
                r.code to runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
            }
        }
        var (code, data) = attempt(true)
        if (code !in 200..299 || data == null) { val s = attempt(false); code = s.first; data = s.second }
        if (code !in 200..299 || data == null) {
            return Outcome(false, "Ely.by не принимает скин из приложения — смените его в личном кабинете Ely.by.", ELY_WEB)
        }
        val skinId = data.optJSONObject("skin")?.optString("id")?.ifBlank { null } ?: data.optString("id").ifBlank { null }
        if (skinId != null) runCatching {
            val form = okhttp3.FormBody.Builder().add("skinId", skinId).add("access_token", token).build()
            Edge.client.newCall(Request.Builder().url("https://ely.by/skins/wear").header("Authorization", "Bearer $token").post(form).build()).execute().close()
        }
        return Outcome(true, "Скин загружен на Ely.by")
    }

    suspend fun applyCape(token: String?, provider: String?, capeId: String?): Outcome = withContext(Dispatchers.IO) {
        if (provider == "ely") return@withContext Outcome(false, "Плащ Ely.by меняется в личном кабинете.", ELY_WEB)
        if (token.isNullOrBlank()) return@withContext Outcome(false, "Войдите заново, чтобы менять плащ.")
        runCatching {
            val req = Request.Builder().url("$MC/capes/active").header("Authorization", "Bearer $token")
            if (capeId == null) req.delete()
            else req.put(JSONObject().put("capeId", capeId).toString().toRequestBody("application/json".toMediaType()))
            Edge.client.newCall(req.build()).execute().use { r ->
                if (r.isSuccessful) Outcome(true, if (capeId == null) "Плащ снят" else "Плащ надет")
                else Outcome(false, "Не удалось сменить плащ (HTTP ${r.code}).")
            }
        }.getOrElse { Outcome(false, it.message ?: "Не удалось сменить плащ.") }
    }

    /** Плащи аккаунта: профиль Minecraft или CAPE из skinsystem.ely.by. */
    suspend fun capes(token: String?, provider: String?, username: String?): List<Cape> = withContext(Dispatchers.IO) {
        runCatching {
            if (provider == "ely") {
                val nick = username?.takeIf { it.isNotBlank() } ?: return@runCatching emptyList()
                Edge.client.newCall(Request.Builder().url("https://skinsystem.ely.by/textures/" + android.net.Uri.encode(nick)).build()).execute().use { r ->
                    val url = runCatching { JSONObject(r.body?.string().orEmpty()).optJSONObject("CAPE")?.optString("url") }.getOrNull()
                    if (url.isNullOrBlank()) emptyList() else listOf(Cape("ely", "Ely.by", url, true))
                }
            } else {
                if (token.isNullOrBlank()) return@runCatching emptyList()
                Edge.client.newCall(Request.Builder().url(MC).header("Authorization", "Bearer $token").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use emptyList()
                    val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("capes") ?: return@use emptyList()
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        Cape(o.optString("id"), o.optString("alias").ifBlank { "Плащ" },
                            o.optString("url").replace("http://", "https://"), o.optString("state") == "ACTIVE")
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Загрузка PNG текстуры. textures.minecraft.net и mc-heads идут через прокси сайта. */
    suspend fun fetchPng(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val proxied = if (Regex("^https?://(textures\\.minecraft\\.net|mc-heads\\.net|mineskin\\.eu|s\\.namemc\\.com)/").containsMatchIn(url))
            Edge.base + "api/skin/image?url=" + android.net.Uri.encode(url.replace("http://", "https://")) else url
        fun get(u: String) = runCatching {
            Edge.client.newCall(Request.Builder().url(u).build()).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
        }.getOrNull()
        get(proxied) ?: if (proxied != url) get(url) else null
    }

    data class LibraryPage(val items: List<Pair<String, String>>, val next: String?)

    /** Каталог скинов сообщества (/api/skin/library), как community-skins.ts. */
    suspend fun library(query: String, cursor: String?): LibraryPage = withContext(Dispatchers.IO) {
        runCatching {
            val url = Edge.base + "api/skin/library?q=" + android.net.Uri.encode(query) + (cursor?.let { "&cursor=" + android.net.Uri.encode(it) } ?: "")
            Edge.client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
                val o = JSONObject(r.body?.string().orEmpty())
                val arr = o.optJSONArray("items")
                val items = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    val it = arr!!.optJSONObject(i) ?: return@mapNotNull null
                    val t = it.optString("texture"); if (t.isBlank()) null else it.optString("name") to t
                }
                LibraryPage(items, o.optString("next").ifBlank { null }.takeIf { o.has("next") && !o.isNull("next") })
            }
        }.getOrDefault(LibraryPage(emptyList(), null))
    }
}
