package app.rift.messenger.data

import app.rift.messenger.BuildConfig
import app.rift.messenger.security.TokenVault
import app.rift.messenger.data.resolveMessengerAssetUrl
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

class MessengerRepository(
    private val api: MessengerApi,
    private val tokenVault: TokenVault
) {
    private val gson = Gson()

    suspend fun createMessengerSession(
        minecraftAccessToken: String,
        skinUrl: String? = null
    ): Result<SessionResponse> = runCatching {
        require(minecraftAccessToken.isNotBlank()) { "Пустой токен Minecraft Services" }
        tokenVault.clear()
        val response = api.createSession(
            SessionRequest(provider = "msa", accessToken = minecraftAccessToken, skinUrl = skinUrl)
        )
        check(response.isSuccessful) { "MC-Messenger отклонил авторизацию: HTTP " + response.code() }
        val root = response.body()?.asJsonObjectOrNull()
            ?: error("Сервер вернул пустой ответ авторизации")
        val token = root.get("token")?.asString.orEmpty()
        require(token.isNotBlank()) { "Сервер MC-Messenger не вернул токен сессии" }
        val userJson = root.get("user") ?: error("В ответе нет профиля пользователя")
        val user = gson.fromJson(userJson, MessengerUser::class.java)
        tokenVault.saveToken(token)
        SessionResponse(token, user)
    }

    suspend fun loadMe(): Result<MessengerUser> = apiCall {
        val root = requireJsonObject(api.getMe())
        val userJson = root.get("user") ?: root
        gson.fromJson(userJson, MessengerUser::class.java)
    }

    suspend fun loadConversations(): Result<List<Conversation>> = apiCall {
        val body = requireJson(api.getConversations())
        val array = body.arrayAt("conversations") ?: body.asJsonArrayOrNull()
            ?: error("Ответ списка переписок имеет неизвестный формат")
        array.mapNotNull { runCatching { gson.fromJson(it, Conversation::class.java) }.getOrNull() }
    }

    suspend fun openDm(userId: String): Result<Conversation> = apiCall {
        val root = requireJsonObject(api.openDirectMessage(mapOf("userId" to userId)))
        val data = root.get("conversation") ?: root
        gson.fromJson(data, Conversation::class.java)
    }

    suspend fun markConversationRead(conversationId: String): Result<Unit> = apiCall {
        requireJson(api.markConversationRead(conversationId))
        Unit
    }

    suspend fun loadMessages(
        conversationId: String,
        channelId: String? = null,
        before: Long? = null
    ): Result<List<MessengerMessage>> = apiCall {
        val body = requireJson(api.getMessages(conversationId, before = before, channelId = channelId))
        val root = body.asJsonObjectOrNull()
        val nestedData = root?.get("data")
        val nestedObject = nestedData?.asJsonObjectOrNull()
        val array = body.arrayAt("messages")
            ?: nestedObject?.get("messages")?.asJsonArrayOrNull()
            ?: nestedData?.asJsonArrayOrNull()
            ?: root?.get("items")?.asJsonArrayOrNull()
            ?: body.asJsonArrayOrNull()
            ?: error("Ответ истории сообщений имеет неизвестный формат")
        array.mapNotNull { item ->
            runCatching {
                if (!item.isJsonObject) return@runCatching null
                gson.fromJson(item, MessengerMessage::class.java)
                    ?.takeIf { message -> message.id?.isNotBlank() == true }
            }.getOrNull()
        }.distinctBy { it.id }
    }

    suspend fun send(
        conversationId: String,
        text: String,
        channelId: String? = null,
        replyToId: String? = null,
        attachment: AttachmentUpload? = null
    ): Result<MessengerMessage?> = apiCall {
        require(text.isNotBlank() || attachment != null) { "Нельзя отправить пустое сообщение" }
        val response = requireJsonObject(
            api.sendMessage(
                conversationId,
                SendMessageRequest(text, channelId, replyToId, attachment)
            )
        )
        val node = response.get("message") ?: response
        if (node.isJsonObject && node.asJsonObject.has("id")) {
            gson.fromJson(node, MessengerMessage::class.java)
        } else null
    }

    suspend fun edit(
        conversationId: String,
        messageId: String,
        newText: String
    ): Result<Unit> = apiCall {
        require(newText.isNotBlank()) { "Сообщение не может быть пустым" }
        requireJson(api.editMessage(conversationId, messageId, mapOf("body" to newText)))
        Unit
    }

    suspend fun deleteForEveryone(conversationId: String, messageId: String): Result<Unit> = apiCall {
        requireJson(api.deleteMessage(conversationId, messageId))
        Unit
    }

    suspend fun react(conversationId: String, messageId: String, emoji: String): Result<Unit> = apiCall {
        requireJson(api.reactToMessage(conversationId, messageId, mapOf("emoji" to emoji)))
        Unit
    }

    suspend fun pin(conversationId: String, messageId: String, pinned: Boolean): Result<Unit> = apiCall {
        requireJson(api.pinMessage(conversationId, messageId, mapOf("pinned" to pinned)))
        Unit
    }

    suspend fun loadFriends(): Result<FriendList> = apiCall {
        val root = requireJsonObject(api.getFriends())
        fun parse(name: String): List<MessengerUser> =
            root.get(name)?.asJsonArrayOrNull()?.mapNotNull {
                runCatching { gson.fromJson(it, MessengerUser::class.java) }.getOrNull()
            }.orEmpty()
        FriendList(parse("friends"), parse("incoming"), parse("outgoing"))
    }

    suspend fun searchUsers(query: String): Result<List<MessengerUser>> = apiCall {
        val body = requireJson(api.searchUsers(query.trim(), 5))
        val array = body.arrayAt("users") ?: body.asJsonArrayOrNull() ?: JsonArray()
        array.mapNotNull { runCatching { gson.fromJson(it, MessengerUser::class.java) }.getOrNull() }
    }

    suspend fun sendFriendRequest(username: String): Result<Unit> = apiCall {
        val query = username.trim()
        require(query.isNotBlank()) { "Укажите никнейм пользователя." }
        val results = searchUsers(query).getOrThrow()
        val target = results.firstOrNull { it.username.equals(query, ignoreCase = true) }
            ?: results.firstOrNull()
            ?: error("Пользователь не найден.")
        val id = target.id?.takeIf { it.isNotBlank() } ?: error("У пользователя отсутствует ID.")
        requireJson(api.sendFriendRequest(id))
        Unit
    }

    suspend fun acceptFriendRequest(userId: String): Result<Unit> = apiCall {
        requireJson(api.acceptFriendRequest(userId))
        Unit
    }

    suspend fun declineFriendRequest(userId: String): Result<Unit> = apiCall {
        requireJson(api.declineFriendRequest(userId))
        Unit
    }

    suspend fun loadStickerInventory(): Result<MessengerStickerInventory> = apiCall {
        val allRoot = requireJsonObject(api.getStickers())
        val allItems = allRoot.get("stickers")?.asJsonArrayOrNull() ?: JsonArray()
        val mineRoot = requireJsonObject(api.getMyStickers())
        val stickerItems = mineRoot.get("stickers")?.asJsonArrayOrNull() ?: JsonArray()
        val catalogRoot = requireJsonObject(api.getStickerCatalog())
        val packItems = catalogRoot.get("packs")?.asJsonArrayOrNull() ?: JsonArray()

        fun absoluteAssetUrl(raw: String): String = resolveMessengerAssetUrl(raw)

        val all = allItems.mapNotNull { item ->
            runCatching {
                val sticker = gson.fromJson(item, MessengerSticker::class.java)
                sticker.copy(url = absoluteAssetUrl(sticker.url))
            }.getOrNull()
        }

        val mine = stickerItems.mapNotNull { item ->
            runCatching {
                val sticker = gson.fromJson(item, MessengerSticker::class.java)
                sticker.copy(url = absoluteAssetUrl(sticker.url))
            }.getOrNull()
        }

        val catalog = packItems.mapNotNull { item ->
            runCatching {
                val pack = gson.fromJson(item, MessengerStickerPack::class.java)
                val cover = pack.cover?.let { it.copy(url = absoluteAssetUrl(it.url)) }
                pack.copy(cover = cover)
            }.getOrNull()
        }

        MessengerStickerInventory(all = all, mine = mine, catalog = catalog)
    }

    suspend fun setStickerPack(pack: String, add: Boolean): Result<Unit> = apiCall {
        require(pack.isNotBlank()) { "Не указан набор стикеров." }
        requireJson(api.setStickerPack(mapOf("pack" to pack, "add" to add)))
        Unit
    }

    suspend fun searchMessages(
        conversationId: String,
        query: String,
        channelId: String? = null
    ): Result<List<MessengerMessage>> = apiCall {
        require(query.isNotBlank()) { "Укажи поисковый запрос." }
        val root = requireJsonObject(api.searchMessages(conversationId, query.trim(), channelId))
        root.get("messages")?.asJsonArrayOrNull()?.mapNotNull {
            runCatching { gson.fromJson(it, MessengerMessage::class.java) }.getOrNull()
        }.orEmpty()
    }

    suspend fun pinnedMessages(
        conversationId: String,
        channelId: String? = null
    ): Result<List<MessengerMessage>> = apiCall {
        val root = requireJsonObject(api.getPinnedMessages(conversationId, channelId))
        root.get("messages")?.asJsonArrayOrNull()?.mapNotNull {
            runCatching { gson.fromJson(it, MessengerMessage::class.java) }.getOrNull()
        }.orEmpty()
    }

    suspend fun createGroup(memberIds: List<String>, title: String): Result<Conversation> = apiCall {
        require(memberIds.isNotEmpty()) { "Выбери хотя бы одного участника." }
        val response = requireJsonObject(
            api.createGroup(mapOf("title" to title.trim().take(64), "memberIds" to memberIds, "kind" to "group"))
        )
        val conversation = response.get("conversation") ?: error("Сервер не вернул группу.")
        gson.fromJson(conversation, Conversation::class.java)
    }

    suspend fun createInvite(
        conversationId: String,
        maxUses: Int? = null,
        expiresAt: String? = null
    ): Result<ServerInvite> = apiCall {
        val response = requireJsonObject(
            api.createInvite(conversationId, mapOf("maxUses" to maxUses, "expiresAt" to expiresAt))
        )
        val invite = response.get("invite") ?: response
        gson.fromJson(invite, ServerInvite::class.java)
    }

    suspend fun joinInvite(token: String): Result<Conversation> = apiCall {
        val root = requireJsonObject(api.joinInvite(token))
        val conversation = root.get("conversation") ?: error("Приглашение не вернуло сервер.")
        gson.fromJson(conversation, Conversation::class.java)
    }

    suspend fun joinPublicConversation(conversationId: String): Result<Conversation> = apiCall {
        val root = requireJsonObject(api.joinPublicConversation(conversationId))
        val conversation = root.get("conversation") ?: error("Сервер не вернул сообщество.")
        gson.fromJson(conversation, Conversation::class.java)
    }

    suspend fun loadRoles(conversationId: String): Result<List<ServerRole>> = apiCall {
        val root = requireJsonObject(api.getRoles(conversationId))
        root.get("roles")?.asJsonArrayOrNull()?.mapNotNull {
            runCatching { gson.fromJson(it, ServerRole::class.java) }.getOrNull()
        }.orEmpty()
    }

    suspend fun createRole(conversationId: String, body: Map<String, Any?>): Result<ServerRole> = apiCall {
        val root = requireJsonObject(api.createRole(conversationId, body))
        gson.fromJson(root.get("role") ?: root, ServerRole::class.java)
    }

    suspend fun updateRole(
        conversationId: String,
        roleId: String,
        body: Map<String, Any?>
    ): Result<ServerRole> = apiCall {
        val root = requireJsonObject(api.updateRole(conversationId, roleId, body))
        gson.fromJson(root.get("role") ?: root, ServerRole::class.java)
    }

    suspend fun deleteRole(conversationId: String, roleId: String): Result<Unit> = apiCall {
        requireJson(api.deleteRole(conversationId, roleId))
        Unit
    }

    suspend fun assignRole(conversationId: String, userId: String, roleId: String): Result<Unit> = apiCall {
        requireJson(api.assignRole(conversationId, userId, mapOf("roleId" to roleId)))
        Unit
    }

    suspend fun removeRole(conversationId: String, userId: String, roleId: String): Result<Unit> = apiCall {
        requireJson(api.removeRole(conversationId, userId, roleId))
        Unit
    }

    suspend fun loadBlockedUsers(): Result<List<MessengerUser>> = apiCall {
        val root = requireJsonObject(api.getBlockedUsers())
        (root.get("users") ?: root.get("blocked"))?.asJsonArrayOrNull()?.mapNotNull {
            runCatching { gson.fromJson(it, MessengerUser::class.java) }.getOrNull()
        }.orEmpty()
    }

    suspend fun removeFriend(userId: String): Result<Unit> = apiCall {
        requireJson(api.removeFriend(userId))
        Unit
    }

    suspend fun setPresence(status: String): Result<Unit> = apiCall {
        require(status in setOf("online", "busy", "dnd", "offline")) { "Неизвестный статус." }
        requireJson(api.setPresence(mapOf("status" to status)))
        Unit
    }

    suspend fun sendReport(
        reason: String,
        targetType: String,
        targetId: String?,
        conversationId: String?
    ): Result<Unit> = apiCall {
        require(reason.isNotBlank()) { "Укажи причину жалобы." }
        requireJson(
            api.sendReport(
                mapOf(
                    "reason" to reason.trim(),
                    "target_type" to targetType,
                    "target_id" to targetId,
                    "room_id" to conversationId
                )
            )
        )
        Unit
    }

    suspend fun loadRtcIceServers(): Result<List<IceServerConfig>> = apiCall {
        val root = requireJsonObject(api.getRtcConfig())
        val array = root.get("iceServers")?.asJsonArrayOrNull() ?: JsonArray()
        val parsed = array.mapNotNull { element ->
            runCatching {
                val obj = element.asJsonObject
                val urlElement = obj.get("urls")
                val urls = when {
                    urlElement == null || urlElement.isJsonNull -> emptyList()
                    urlElement.isJsonArray -> urlElement.asJsonArray.mapNotNull {
                        runCatching { it.asString }.getOrNull()?.takeIf(String::isNotBlank)
                    }
                    else -> listOf(urlElement.asString).filter(String::isNotBlank)
                }
                IceServerConfig(
                    urls = urls,
                    username = obj.get("username")?.takeUnless { it.isJsonNull }?.asString,
                    credential = obj.get("credential")?.takeUnless { it.isJsonNull }?.asString
                )
            }.getOrNull()?.takeIf { it.urls.isNotEmpty() }
        }
        parsed.ifEmpty { listOf(IceServerConfig(listOf("stun:stun.l.google.com:19302"))) }
    }

    suspend fun sendVoiceSignal(
        conversationId: String,
        body: Map<String, Any?>
    ): Result<Unit> = apiCall {
        requireJson(api.sendSignal(conversationId, body))
        Unit
    }

    suspend fun joinVoiceChannel(
        conversationId: String,
        channelId: String,
        muted: Boolean
    ): Result<List<VoiceParticipant>> = apiCall {
        val root = requireJsonObject(api.joinVoice(conversationId, channelId, mapOf("muted" to muted)))
        root.get("members")?.asJsonArrayOrNull()?.mapNotNull { item ->
            runCatching {
                val obj = item.asJsonObject
                val id = obj.get("userId")?.takeUnless { it.isJsonNull }?.asString
                    ?: obj.get("user_id")?.takeUnless { it.isJsonNull }?.asString
                    ?: obj.get("id")?.takeUnless { it.isJsonNull }?.asString
                    ?: return@runCatching null
                VoiceParticipant(
                    userId = id,
                    username = obj.get("username")?.takeUnless { it.isJsonNull }?.asString.orEmpty(),
                    muted = obj.get("muted")?.takeUnless { it.isJsonNull }?.asBoolean ?: false,
                    deafened = obj.get("deafened")?.takeUnless { it.isJsonNull }?.asBoolean ?: false,
                    serverMuted = obj.get("serverMuted")?.takeUnless { it.isJsonNull }?.asBoolean ?: false
                )
            }.getOrNull()
        }.orEmpty()
    }

    suspend fun leaveVoiceChannel(conversationId: String, channelId: String): Result<Unit> = apiCall {
        requireJson(api.leaveVoice(conversationId, channelId))
        Unit
    }

    suspend fun updateVoiceState(
        conversationId: String,
        channelId: String,
        muted: Boolean,
        deafened: Boolean
    ): Result<Unit> = apiCall {
        requireJson(api.setVoiceState(conversationId, channelId, mapOf("muted" to muted, "deafened" to deafened)))
        Unit
    }

    suspend fun createChannel(
        conversationId: String,
        name: String,
        kind: String,
        categoryId: String? = null
    ): Result<Channel> = apiCall {
        require(name.isNotBlank()) { "Укажи название канала." }
        require(kind == "text" || kind == "voice") { "Неизвестный тип канала." }
        val body = mutableMapOf<String, Any?>(
            "name" to name.trim().take(64),
            "kind" to kind,
            "categoryId" to categoryId
        )
        if (kind == "text") {
            body["channel_kind"] = "text"
            body["topic"] = ""
            body["slowmode_seconds"] = 0
        } else {
            body["user_limit"] = 0
        }
        val root = requireJsonObject(api.createChannel(conversationId, body))
        gson.fromJson(root.get("channel") ?: root, Channel::class.java)
    }

    suspend fun createCategory(conversationId: String, name: String): Result<ChannelCategory> = apiCall {
        require(name.isNotBlank()) { "Укажи название категории." }
        val root = requireJsonObject(api.createCategory(conversationId, mapOf("name" to name.trim().take(64))))
        gson.fromJson(root.get("category") ?: root, ChannelCategory::class.java)
    }

    suspend fun kickMember(conversationId: String, userId: String): Result<Unit> = apiCall {
        requireJson(api.kickMember(conversationId, userId))
        Unit
    }

    suspend fun banMember(
        conversationId: String,
        userId: String,
        reason: String,
        permanent: Boolean = true
    ): Result<Unit> = apiCall {
        requireJson(
            api.banUser(
                conversationId,
                mapOf("userId" to userId, "reason" to reason.trim().take(300), "permanent" to permanent)
            )
        )
        Unit
    }

    suspend fun muteMember(
        conversationId: String,
        userId: String,
        reason: String,
        minutes: Int = 60
    ): Result<Unit> = apiCall {
        require(minutes in 1..10080) { "Длительность мута должна быть от 1 до 10080 минут." }
        requireJson(
            api.muteMember(
                conversationId,
                userId,
                mapOf("minutes" to minutes, "reason" to reason.trim().take(300))
            )
        )
        Unit
    }

    suspend fun setMemberNickname(
        conversationId: String,
        userId: String,
        nickname: String?
    ): Result<Unit> = apiCall {
        requireJson(api.setMemberNickname(conversationId, userId, mapOf("nickname" to nickname?.trim()?.take(32))))
        Unit
    }

    suspend fun loadProfile(userId: String): Result<MessengerUser> = apiCall {
        val root = requireJsonObject(api.getUserProfile(userId))
        val user = root.get("user") ?: root
        gson.fromJson(user, MessengerUser::class.java)
    }

    suspend fun loadServerDetails(conversationId: String): Result<ServerDetails> = apiCall {
        val conversationRoot = requireJsonObject(api.getConversation(conversationId))
        val rawConversation = conversationRoot.get("conversation") ?: conversationRoot
        val conversation = gson.fromJson(rawConversation, Conversation::class.java)
        val channelsRoot = requireJsonObject(api.getChannels(conversationId))
        val rawChannels = channelsRoot.get("channels")?.asJsonArrayOrNull() ?: JsonArray()
        val rawCategories = channelsRoot.get("categories")?.asJsonArrayOrNull() ?: JsonArray()
        val channels = rawChannels.mapNotNull {
            runCatching { gson.fromJson(it, Channel::class.java) }.getOrNull()
        }
        val categories = rawCategories.mapNotNull {
            runCatching { gson.fromJson(it, ChannelCategory::class.java) }.getOrNull()
        }
        ServerDetails(conversation, ServerChannels(channels, categories))
    }

    fun signOut() = tokenVault.clear()

    private suspend fun <T> apiCall(block: suspend () -> T): Result<T> = runCatching { block() }

    private fun requireJson(response: retrofit2.Response<JsonElement>): JsonElement {
        check(response.isSuccessful) {
            if (response.code() == 401) {
                tokenVault.clear()
                "Сессия MC-Messenger истекла. Войдите снова."
            } else "Ошибка MC-Messenger: HTTP " + response.code()
        }
        return response.body() ?: error("Пустой ответ MC-Messenger")
    }

    private fun requireJsonObject(response: retrofit2.Response<JsonElement>): JsonObject {
        return requireJson(response).asJsonObjectOrNull()
            ?: error("Ответ MC-Messenger имеет неизвестный формат")
    }
}

private fun JsonElement.asJsonObjectOrNull(): JsonObject? =
    if (isJsonObject) asJsonObject else null

private fun JsonElement.asJsonArrayOrNull(): JsonArray? =
    if (isJsonArray) asJsonArray else null

private fun JsonElement.arrayAt(key: String): JsonArray? =
    asJsonObjectOrNull()?.get(key)?.asJsonArrayOrNull()
