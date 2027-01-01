package app.rift.messenger.data

import android.graphics.Bitmap
import android.util.Base64
import coil3.size.Size
import coil3.transform.Transformation
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Лица игроков как в MC-Messenger (worn-skin.ts): из листа скина вырезается
 * лицо 8×8 с (8,8) и шлем с (40,8). Готовые головы (mc-heads, crafatar) и
 * картинки ботов идут как есть. Текстуры Mojang/Ely грузятся через прокси сайта.
 */
object Faces {
    const val DEFAULT_SKIN = "https://s.namemc.com/i/cbe20ed58814c5e1.png"
    private val SKIN_HOSTS = setOf("mc-heads.net", "mineskin.eu", "textures.minecraft.net", "skinsystem.ely.by", "ely.by", "s.namemc.com")

    /** Что нужно загрузить и надо ли кропать. */
    data class Face(val url: String, val crop: Boolean)

    private val cache = ConcurrentHashMap<String, Face>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun isFinishedHead(raw: String): Boolean =
        Regex("crafatar\\.com/(avatars|renders)/", RegexOption.IGNORE_CASE).containsMatchIn(raw) ||
            Regex("mc-heads\\.net/(avatar|helm|head)/", RegexOption.IGNORE_CASE).containsMatchIn(raw) ||
            Regex("minotar\\.net/(avatar|helm|cube)/", RegexOption.IGNORE_CASE).containsMatchIn(raw) ||
            raw.contains("/avatar/", ignoreCase = true)

    fun isWornTexture(raw: String): Boolean {
        if (raw.isBlank() || isFinishedHead(raw)) return false
        return Regex("textures\\.minecraft\\.net|skinsystem\\.ely\\.by|ely\\.by/storage|mineskin\\.eu|s\\.namemc\\.com", RegexOption.IGNORE_CASE)
            .containsMatchIn(raw)
    }

    private fun https(raw: String) = if (raw.startsWith("http://")) "https://" + raw.removePrefix("http://") else raw

    /** Картинка текстуры через прокси сайта: textures.minecraft.net у части провайдеров закрыт. */
    fun proxied(raw: String): String {
        val text = https(raw.trim())
        val host = runCatching { java.net.URI(text).host.orEmpty() }.getOrDefault("")
        if (host !in SKIN_HOSTS) return text
        return Edge.base + "api/skin/image?url=" + URLEncoder.encode(text, "UTF-8")
    }

    /** Похоже на текстуру скина (а не на готовую картинку): textures.minecraft, ely skins, /skins/. */
    private fun looksLikeSkin(raw: String): Boolean {
        val v = raw.lowercase()
        return "skin" in v || "textures" in v || "texture" in v
    }

    fun isBot(user: MessengerUser?): Boolean =
        user != null && (user.provider == "bot" || user.id?.startsWith("bot:") == true)

    /** Быстрый вариант без сети: хватает, если у пользователя есть skinUrl. */
    fun quick(user: MessengerUser?): Face? {
        if (user == null) return null
        user.id?.let { id -> cache[id]?.let { return it } }
        val raw = user.skinUrl?.trim().orEmpty()
        if (raw.isNotBlank()) {
            val abs = resolveMessengerAssetUrl(raw)
            return when {
                isFinishedHead(raw) -> Face(abs, false)
                isWornTexture(raw) -> Face(proxied(abs), true)
                // Бот или своя картинка — как есть (кроп 8×8 испортил бы иконку бота).
                else -> Face(abs, !isBot(user) && looksLikeSkin(raw))
            }
        }
        val avatar = user.avatarUrl?.trim().orEmpty()
        if (avatar.isNotBlank()) return Face(resolveMessengerAssetUrl(avatar), !isBot(user) && looksLikeSkin(avatar))
        return null
    }

    /** Полный вариант: при пустом skinUrl спрашивает текстуру у профиля Mojang / Ely через сайт. */
    suspend fun resolve(user: MessengerUser?): Face? {
        if (user == null) return null
        quick(user)?.let { return it }
        if (isBot(user)) return null
        val key = user.id ?: user.uuid ?: user.username ?: return null
        cache[key]?.let { return it }
        val lock = locks.getOrPut(key) { Mutex() }
        return lock.withLock {
            cache[key]?.let { return@withLock it }
            val texture = withContext(Dispatchers.IO) { liveTexture(user) }
            val face = Face(proxied(texture ?: DEFAULT_SKIN), true)
            cache[key] = face
            face
        }
    }

    private fun liveTexture(user: MessengerUser): String? = runCatching {
        val provider = user.provider?.lowercase().orEmpty()
        val uuid = user.uuid?.replace("-", "")?.lowercase().orEmpty()
        val name = user.username?.trim().orEmpty()
        if ((provider == "ely" || provider == "yggdrasil") && name.isNotBlank()) {
            val json = get(Edge.base + "api/skin/ely?username=" + URLEncoder.encode(name, "UTF-8")) ?: return@runCatching null
            JsonParser.parseString(json).asJsonObject.get("skinUrl")?.takeUnless { it.isJsonNull }?.asString
        } else if (Regex("^[0-9a-f]{32}$").matches(uuid)) {
            val json = get(Edge.base + "api/skin/profile?uuid=$uuid") ?: return@runCatching null
            val value = JsonParser.parseString(json).asJsonObject.getAsJsonArray("properties")
                ?.firstOrNull()?.asJsonObject?.get("value")?.asString ?: return@runCatching null
            val decoded = String(Base64.decode(value, Base64.DEFAULT))
            JsonParser.parseString(decoded).asJsonObject.getAsJsonObject("textures")
                ?.getAsJsonObject("SKIN")?.get("url")?.asString
        } else null
    }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::https)

    private fun get(url: String): String? =
        Edge.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }
}

/** Вырезает голову из листа скина любого масштаба (64, 128, …); остальные картинки не трогает. */
class HeadTransformation : Transformation() {
    override val cacheKey = "minecraft-head-v2"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (w < 64 || w % 64 != 0) return input
        val scale = w / 64
        val rows = h / scale
        if (rows != 64 && rows != 32) return input
        val face = 8 * scale
        val out = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        val target = android.graphics.Rect(0, 0, 128, 128)
        val src = if (input.config == Bitmap.Config.HARDWARE) input.copy(Bitmap.Config.ARGB_8888, false) else input
        canvas.drawBitmap(src, android.graphics.Rect(8 * scale, 8 * scale, 8 * scale + face, 8 * scale + face), target, paint)
        if (rows == 64 || rows == 32) {
            canvas.drawBitmap(src, android.graphics.Rect(40 * scale, 8 * scale, 40 * scale + face, 8 * scale + face), target, paint)
        }
        return out
    }
}
