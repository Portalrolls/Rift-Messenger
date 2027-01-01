package app.rift.messenger.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import app.rift.messenger.data.Parse.arr
import app.rift.messenger.data.Parse.bool
import app.rift.messenger.data.Parse.int
import app.rift.messenger.data.Parse.obj
import app.rift.messenger.data.Parse.str
import app.rift.messenger.data.Parse.time
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

/** Участник сервера в настройках: ник на сервере и роли. */
data class ServerMember(
    val user: MessengerUser,
    val nickname: String? = null,
    val roleIds: List<String> = emptyList()
)

data class ServerBan(val userId: String, val username: String, val reason: String?, val permanent: Boolean, val expiresAt: Long?)
data class ServerMute(val userId: String, val username: String?, val reason: String?, val expiresAt: Long?)
data class AuditRow(val actor: String, val action: String, val detail: String, val createdAt: Long?)
data class InviteRow(val code: String, val creatorId: String?, val uses: Int, val maxUses: Int?, val expiresAt: Long?)

data class ServerSafety(
    val verificationLevel: Int = 0,
    val explicitFilter: String = "disabled",
    val notifyDefault: String = "all",
    val systemChannelId: String? = null,
    val rulesChannelId: String? = null
)

/**
 * Управление своим сервером — те же маршруты /api/messenger, что и в окне
 * «Настройки сервера» MC-Messenger (uclientBridge.ts). Ответы бывают обёрнуты в {data:…}.
 */
object ServerAdmin {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun conv(id: String) = "/conversations/" + enc(id)

    private fun data(e: JsonElement?): JsonObject? {
        val o = e.obj() ?: return null
        return o.get("data").obj() ?: o
    }

    private fun json(vararg pairs: Pair<String, Any?>): String {
        val o = JsonObject()
        pairs.forEach { (k, v) -> o.add(k, toJson(v)) }
        return o.toString()
    }

    private fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull.INSTANCE
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject().also { o -> v.forEach { (k, x) -> o.add(k.toString(), toJson(x)) } }
        is Iterable<*> -> JsonArray().also { a -> v.forEach { a.add(toJson(it)) } }
        else -> JsonPrimitive(v.toString())
    }

    // ---------- Создание и вход ----------

    /** POST /conversations/group {title, kind:'server'} + описание и значок. Возвращает id сервера. */
    suspend fun create(title: String, description: String, avatarDataUrl: String?): Result<String> = runCatching {
        val res = Social.send("POST", "/conversations/group", json("title" to title, "kind" to "server")).getOrThrow()
        val d = data(res)
        val c = d?.get("conversation").obj() ?: d
        val id = c?.str("id") ?: error("Сервер не вернул id")
        if (description.isNotBlank()) Social.send("PATCH", conv(id), json("description" to description))
        if (avatarDataUrl != null) Social.send("PATCH", conv(id), json("avatarDataUrl" to avatarDataUrl))
        id
    }

    suspend fun leave(id: String, meId: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/members/" + enc(meId), null).map { }

    suspend fun delete(id: String): Result<Unit> = Social.send("DELETE", conv(id), null).map { }

    // ---------- Обзор ----------

    suspend fun updateOverview(id: String, title: String, description: String): Result<Unit> =
        Social.send("PATCH", conv(id), json("title" to title, "description" to description)).map { }

    suspend fun setAvatar(id: String, dataUrl: String): Result<Unit> =
        Social.send("PATCH", conv(id), json("avatarDataUrl" to dataUrl)).map { }

    suspend fun setCover(id: String, dataUrl: String): Result<Unit> =
        Social.send("PATCH", conv(id), json("coverDataUrl" to dataUrl)).map { }

    // ---------- Безопасность ----------

    suspend fun safety(id: String): Result<ServerSafety> = Social.send("GET", conv(id) + "/settings", null).map { e ->
        val d = data(e)
        val s = d?.get("settings").obj() ?: d
        ServerSafety(
            verificationLevel = (s?.int("verification_level", "verificationLevel") ?: 0).let { if (it == 3) 0 else it },
            explicitFilter = s?.str("explicit_filter", "explicitFilter") ?: "disabled",
            notifyDefault = s?.str("notify_default", "notifyDefault") ?: "all",
            systemChannelId = s?.str("system_channel_id", "systemChannelId"),
            rulesChannelId = s?.str("rules_channel_id", "rulesChannelId")
        )
    }

    suspend fun saveSafety(id: String, s: ServerSafety): Result<Unit> = Social.send("PATCH", conv(id) + "/settings", json(
        "verification_level" to s.verificationLevel,
        "explicit_filter" to s.explicitFilter,
        "notify_default" to s.notifyDefault,
        "system_channel_id" to s.systemChannelId?.takeIf { it.isNotBlank() },
        "rules_channel_id" to s.rulesChannelId?.takeIf { it.isNotBlank() }
    )).map { }

    // ---------- Сообщество ----------

    suspend fun saveSocial(id: String, fields: Map<String, Any?>): Result<Unit> =
        Social.send("PATCH", conv(id) + "/social", toJson(fields).toString()).map { Social.loadServer(id); Unit }

    suspend fun saveTag(id: String, name: String, icon: String, color: String): Result<Unit> =
        Social.send("PATCH", conv(id) + "/tag", json("name" to name, "icon" to icon, "color" to color)).map { Social.loadServer(id); Unit }

    // ---------- Люди ----------

    suspend fun members(id: String): Result<List<ServerMember>> = Social.send("GET", conv(id) + "/members", null).map { e ->
        Parse.list(e, "members", "users").mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val user = Parse.user(o.get("user").obj() ?: o) ?: return@mapNotNull null
            val roles = (o.get("roleIds") ?: o.get("role_ids") ?: o.get("roles")).arr()?.mapNotNull { r ->
                when {
                    r.isJsonPrimitive -> r.asString
                    r.isJsonObject -> r.asJsonObject.str("id")
                    else -> null
                }
            }.orEmpty()
            ServerMember(user, o.str("nickname", "nick", "serverNickname"), roles)
        }
    }

    suspend fun setNickname(id: String, userId: String, nickname: String): Result<Unit> =
        Social.send("PATCH", conv(id) + "/members/" + enc(userId) + "/nickname", json("nickname" to nickname.ifBlank { null })).map { }

    suspend fun roles(id: String): Result<List<ServerRole>> = Social.send("GET", conv(id) + "/roles", null).map { e ->
        Parse.list(e, "roles").mapNotNull { Parse.role(it) }.sortedByDescending { it.position }
    }

    suspend fun createRole(id: String): Result<ServerRole?> = Social.send("POST", conv(id) + "/roles", json(
        "name" to "новая роль", "color" to "#99AAB5",
        "permissions" to mapOf("send_messages" to true, "add_reactions" to true, "attach_files" to true, "connect" to true, "speak" to true)
    )).map { e -> val d = data(e); Parse.role(d?.get("role") ?: d) }

    suspend fun updateRole(id: String, roleId: String, name: String, color: String, permissions: Map<String, Boolean>): Result<Unit> =
        Social.send("PATCH", conv(id) + "/roles/" + enc(roleId), json("name" to name, "color" to color, "permissions" to permissions)).map { }

    suspend fun deleteRole(id: String, roleId: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/roles/" + enc(roleId), null).map { }

    suspend fun assignRole(id: String, userId: String, roleId: String): Result<Unit> =
        Social.send("POST", conv(id) + "/members/" + enc(userId) + "/roles", json("roleId" to roleId)).map { }

    suspend fun removeRole(id: String, userId: String, roleId: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/members/" + enc(userId) + "/roles/" + enc(roleId), null).map { }

    suspend fun invites(id: String): Result<List<InviteRow>> = Social.send("GET", conv(id) + "/invites", null).map { e ->
        Parse.list(e, "invites").mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val code = o.str("token", "code") ?: return@mapNotNull null
            InviteRow(code, o.str("createdBy", "creatorId"), o.int("uses") ?: 0, o.int("maxUses", "max_uses")?.takeIf { it > 0 }, o.time("expiresAt", "expires_at"))
        }
    }

    /** maxUses 0 — без лимита, seconds 0 — бессрочно. Возвращает код приглашения. */
    suspend fun createInvite(id: String, maxUses: Int, seconds: Long): Result<String> {
        val expires = if (seconds > 0) java.time.Instant.ofEpochMilli(System.currentTimeMillis() + seconds * 1000).toString() else null
        return Social.send("POST", conv(id) + "/invites", json("expiresAt" to expires, "maxUses" to maxUses.takeIf { it > 0 })).map { e ->
            val d = data(e)
            d?.get("invite").obj()?.str("token") ?: d?.str("token") ?: error("Сервер не вернул код приглашения")
        }
    }

    suspend fun deleteInvite(id: String, code: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/invites/" + enc(code), null).map { }

    // ---------- Модерация ----------

    suspend fun audit(id: String): Result<List<AuditRow>> = Social.send("GET", conv(id) + "/audit", null).map { e ->
        Parse.list(e, "audit").mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            AuditRow(o.str("actor_name", "actorName") ?: "—", o.str("action") ?: "", o.str("detail", "target_name", "targetName") ?: "—", o.time("created_at", "createdAt"))
        }
    }

    suspend fun bans(id: String): Result<List<ServerBan>> = Social.send("GET", conv(id) + "/bans", null).map { e ->
        Parse.list(e, "bans").mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val uid = o.str("user_id", "userId") ?: return@mapNotNull null
            ServerBan(uid, o.str("username") ?: "Игрок", o.str("reason"), o.bool("is_permanent", "permanent") ?: false, o.time("expires_at", "expiresAt"))
        }
    }

    suspend fun unban(id: String, userId: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/bans/" + enc(userId), null).map { }

    suspend fun mutes(id: String): Result<List<ServerMute>> = Social.send("GET", conv(id) + "/mutes", null).map { e ->
        Parse.list(e, "mutes").mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val uid = o.str("user_id", "userId") ?: return@mapNotNull null
            ServerMute(uid, o.str("username"), o.str("reason"), o.time("expires_at", "expiresAt"))
        }
    }

    suspend fun unmute(id: String, userId: String): Result<Unit> =
        Social.send("DELETE", conv(id) + "/members/" + enc(userId) + "/mute", null).map { }

    suspend fun transfer(id: String, userId: String): Result<Unit> =
        Social.send("POST", conv(id) + "/transfer", json("userId" to userId)).map { }

    // ---------- Профиль ----------

    suspend fun saveProfile(bio: String, links: Map<String, String>): Result<Unit> =
        Social.send("PATCH", "/me/profile", json("bio" to bio, "links" to links)).map { }

    suspend fun setGuildTag(serverId: String?): Result<Unit> =
        Social.send("PATCH", "/me/guild-tag", json("serverId" to serverId)).map { }

    suspend fun setBanner(dataUrl: String): Result<Unit> =
        Social.send("PATCH", "/me/banner", json("dataUrl" to dataUrl)).map { }

    /** Сжимает картинку из галереи в data:image/jpeg;base64 (меньше 1.8 МБ, как в MC). */
    suspend fun imageDataUrl(context: Context, uri: Uri, maxSide: Int): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val scale = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true) else raw
            var quality = 88
            var bytes: ByteArray
            do {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                bytes = out.toByteArray()
                quality -= 12
            } while (bytes.size > 1_800_000 && quality > 30)
            "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrNull()
    }
}
