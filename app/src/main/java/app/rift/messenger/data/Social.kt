package app.rift.messenger.data

import android.content.Context
import app.rift.messenger.data.Parse.arr
import app.rift.messenger.data.Parse.bool
import app.rift.messenger.data.Parse.int
import app.rift.messenger.data.Parse.obj
import app.rift.messenger.data.Parse.str
import app.rift.messenger.security.TokenVault
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class Badge(val id: String, val label: String, val asset: String, val kind: String) {
    /** Путь для Coil: встроенные assets/... или своя картинка сервера (/client/... или https). */
    val assetUrl: String get() = when {
        asset.startsWith("http") || asset.startsWith("data:") -> asset
        asset.startsWith("assets/") -> mcAsset(asset.removePrefix("assets/"))
        else -> resolveMessengerAssetUrl(asset)
    }
}

data class GuildTag(
    val name: String,
    val icon: String?,
    val iconAsset: String?,
    val color: String?,
    val serverId: String?,
    val serverName: String?
) {
    val iconUrl: String get() {
        val asset = iconAsset?.takeIf { it.isNotBlank() } ?: icon?.let { Social.badge(it)?.asset } ?: "assets/badges/discord/guilds/1.svg"
        return if (asset.startsWith("http")) asset else mcAsset(asset.removePrefix("assets/"))
    }
}

data class ServerSocial(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val membersTotal: Int = 0,
    val membersOnline: Int = 0,
    val boosts: Int = 0,
    val boostLevel: Int = 0,
    val boostCollectEnabled: Boolean = false,
    val boostWidgetVisible: Boolean = false,
    val isPublic: Boolean = false,
    val community: Boolean = false,
    val tags: List<String> = emptyList(),
    val tag: GuildTag? = null,
    val badges: List<Badge> = emptyList()
) {
    val tagUnlocked: Boolean get() = boostCollectEnabled && boosts >= 1
}

data class UserSocial(
    val id: String,
    val badges: List<Badge> = emptyList(),
    val subscription: String? = null,
    val guildTag: GuildTag? = null,
    val bannerUrl: String? = null,
    val bio: String? = null,
    val links: Map<String, String> = emptyMap()
) {
    val hasPrime: Boolean get() = !subscription.isNullOrBlank()
}

/**
 * Социальный слой MC-Messenger: значки, теги гильдий, баннеры, бусты и каталог
 * «Путешествия». Данные кешируются в памяти и обновляются снимком.
 */
object Social {
    private var catalog: Map<String, Badge> = emptyMap()
    private val _users = MutableStateFlow<Map<String, UserSocial>>(emptyMap())
    private val _servers = MutableStateFlow<Map<String, ServerSocial>>(emptyMap())
    val users: StateFlow<Map<String, UserSocial>> = _users.asStateFlow()
    val servers: StateFlow<Map<String, ServerSocial>> = _servers.asStateFlow()

    fun init(context: Context) {
        if (catalog.isNotEmpty()) return
        catalog = runCatching {
            context.assets.open("mc/badges_catalog.json").bufferedReader().use { r ->
                JsonParser.parseReader(r).asJsonArray.mapNotNull { e ->
                    val o = e.asJsonObject
                    val id = o.str("id") ?: return@mapNotNull null
                    Badge(id, o.str("label") ?: id, o.str("asset").orEmpty(), o.str("kind") ?: "user")
                }.associateBy { it.id }
            }
        }.getOrDefault(emptyMap())
    }

    fun badge(id: String): Badge? = catalog[id]

    private fun badges(e: JsonElement?): List<Badge> = e.arr()?.mapNotNull { item ->
        when {
            item.isJsonPrimitive -> catalog[item.asString]
            item.isJsonObject -> {
                val o = item.asJsonObject
                val id = o.str("id") ?: return@mapNotNull null
                val known = catalog[id]
                Badge(id, o.str("label", "name") ?: known?.label ?: id, o.str("asset", "iconUrl", "url") ?: known?.asset.orEmpty(), o.str("kind") ?: known?.kind ?: "user")
            }
            else -> null
        }
    }?.filter { it.asset.isNotBlank() }.orEmpty()

    private fun tag(e: JsonElement?): GuildTag? {
        val o = e.obj() ?: return null
        val name = o.str("name") ?: return null
        return GuildTag(name, o.str("icon"), o.str("iconAsset"), o.str("color"), o.str("serverId"), o.str("serverName"))
    }

    private fun server(e: JsonElement?, fallbackId: String? = null): ServerSocial? {
        val o = unwrap(e, "server").obj() ?: return null
        val id = o.str("id", "conversationId") ?: fallbackId ?: return null
        return ServerSocial(
            id = id,
            name = o.str("name"),
            description = o.str("description"),
            avatarUrl = o.str("avatarUrl", "avatar_url"),
            bannerUrl = o.str("bannerUrl", "banner_url"),
            membersTotal = o.int("membersTotal") ?: 0,
            membersOnline = o.int("membersOnline") ?: 0,
            boosts = o.int("boosts") ?: 0,
            boostLevel = o.int("boostLevel") ?: 0,
            boostCollectEnabled = o.bool("boostCollectEnabled") ?: false,
            boostWidgetVisible = o.bool("boostWidgetVisible") ?: false,
            isPublic = o.bool("public") ?: false,
            community = o.bool("community") ?: false,
            tags = o.get("tags").arr()?.mapNotNull { t -> t.takeIf { it.isJsonPrimitive }?.asString } ?: emptyList(),
            tag = tag(o.get("tag")),
            badges = badges(o.get("badges"))
        )
    }

    private fun unwrap(e: JsonElement?, key: String): JsonElement? {
        val o = e.obj() ?: return e
        val d = o.get("data").obj() ?: o
        return d.get(key)?.takeIf { it.isJsonObject } ?: d
    }

    private fun user(e: JsonElement?, fallbackId: String? = null): UserSocial? {
        val o = unwrap(e, "user").obj() ?: return null
        val id = o.str("id", "userId") ?: fallbackId ?: return null
        val links = o.get("links").obj()?.entrySet()?.mapNotNull { (k, v) ->
            if (v.isJsonPrimitive && v.asString.isNotBlank()) k to v.asString else null
        }?.toMap().orEmpty()
        val sub = o.str("subscription")
        val subBadge = when {
            sub == null -> null
            Regex("creator", RegexOption.IGNORE_CASE).containsMatchIn(sub) -> catalog["uc_prime_creators"]
            Regex("prime", RegexOption.IGNORE_CASE).containsMatchIn(sub) -> catalog["uc_prime"]
            else -> null
        }
        val all = (badges(o.get("badges")) + listOfNotNull(subBadge)).filter { it.id != "uc_founder" }.distinctBy { it.id }
        return UserSocial(id, all, sub, tag(o.get("guildTag")),
            o.str("bannerUrl", "banner_url"), o.str("bio"), links)
    }

    private suspend fun get(route: String): JsonElement? = withContext(Dispatchers.IO) {
        val token = TokenVault.currentToken() ?: return@withContext null
        val request = Request.Builder().url(Edge.base + "api/messenger" + route)
            .header("Authorization", "Bearer $token").build()
        runCatching {
            Edge.client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.string()?.let { JsonParser.parseString(it) }
            }
        }.getOrNull()
    }

    private var remoteCatalog = false

    /** Каталог значков сайта (/social/catalog): свои значки серверов приходят только отсюда. */
    suspend fun loadCatalog() {
        if (remoteCatalog) return
        val root = get("/social/catalog").obj() ?: return
        val list = (root.get("data").obj() ?: root).get("badges").arr() ?: return
        val extra = list.mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            val asset = o.str("asset", "iconUrl", "url", "icon") ?: catalog[id]?.asset ?: return@mapNotNull null
            Badge(id, o.str("label", "name") ?: catalog[id]?.label ?: id, asset, o.str("kind") ?: catalog[id]?.kind ?: "user")
        }
        catalog = catalog + extra.associateBy { it.id }
        remoteCatalog = true
    }

    suspend fun refreshSnapshot() {
        runCatching { loadCatalog() }
        val root = get("/social/snapshot").obj() ?: return
        root.get("servers").arr()?.mapNotNull { server(it) }?.let { list ->
            _servers.value = _servers.value + list.associateBy { it.id }
        }
        root.get("users").arr()?.mapNotNull { user(it) }?.let { list ->
            _users.value = _users.value + list.associateBy { it.id }
        }
    }

    suspend fun loadUser(id: String): UserSocial? {
        val card = user(get("/users/" + java.net.URLEncoder.encode(id, "UTF-8") + "/social"), id) ?: return _users.value[id]
        _users.value = _users.value + (card.id to card) + (id to card)
        return card
    }

    suspend fun loadServer(id: String): ServerSocial? {
        val card = server(get("/conversations/" + java.net.URLEncoder.encode(id, "UTF-8") + "/social"), id) ?: return _servers.value[id]
        _servers.value = _servers.value + (id to card)
        return card
    }

    /** Каталог «Путешествия»: публичные сервера с бустами. */
    suspend fun discover(): List<ServerSocial> =
        Parse.list(get("/discover"), "servers").mapNotNull { server(it) }

    /** Тег показываем, только если у сервера открыт сбор бустов (как tagUnlocked). */
    fun visibleTag(userId: String?): GuildTag? {
        val card = userId?.let { _users.value[it] } ?: return null
        val tag = card.guildTag ?: return null
        val server = tag.serverId?.let { _servers.value[it] }
        return if (server == null || server.tagUnlocked || server.name == "Чат проекта") tag else null
    }

    fun clear() {
        _users.value = emptyMap()
        _servers.value = emptyMap()
    }

    /** Цвет тега: #rrggbb, иначе фирменный красный. */
    fun tagColor(raw: String?): Long {
        val hex = raw?.trim()?.removePrefix("#")
        return if (hex != null && hex.length == 6 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' })
            0xFF000000 or hex.toLong(16) else 0xFFFF3232
    }

    internal val jsonType = "application/json; charset=utf-8".toMediaType()

    /** POST/PATCH с JSON-телом в /api/messenger; возвращает разобранный ответ или ошибку. */
    suspend fun send(method: String, route: String, body: String?): Result<JsonElement?> = withContext(Dispatchers.IO) {
        runCatching {
            val token = TokenVault.currentToken() ?: error("Нет сессии мессенджера")
            val request = Request.Builder().url(Edge.base + "api/messenger" + route)
                .header("Authorization", "Bearer $token")
                .method(method, body?.toRequestBody(jsonType) ?: if (method == "GET") null else "".toRequestBody(jsonType)).build()
            Edge.client.newCall(request).execute().use { r ->
                val text = r.body?.string().orEmpty()
                check(r.isSuccessful) { errorText(text) ?: ("HTTP " + r.code) }
                text.takeIf { it.isNotBlank() }?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            }
        }
    }
}
