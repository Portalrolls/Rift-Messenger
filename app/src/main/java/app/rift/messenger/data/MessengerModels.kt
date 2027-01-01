package app.rift.messenger.data

import com.google.gson.annotations.SerializedName

data class SessionRequest(
    val provider: String = "msa",
    val accessToken: String,
    val skinUrl: String? = null
)

data class MessengerUser(
    val id: String? = null,
    val uuid: String? = null,
    @SerializedName(value = "username", alternate = ["name", "displayName", "display_name"])
    val username: String? = null,
    val provider: String? = null,
    @SerializedName(value = "skinUrl", alternate = ["skin_url", "skin"])
    val skinUrl: String? = null,
    @SerializedName(value = "avatarUrl", alternate = ["avatar_url", "avatar", "iconUrl", "icon_url", "image", "imageUrl", "image_url"])
    val avatarUrl: String? = null,
    @SerializedName(value = "bannerUrl", alternate = ["banner_url", "banner", "coverUrl", "cover_url"])
    val bannerUrl: String? = null,
    val bio: String? = null,
    @SerializedName(value = "presenceStatus", alternate = ["presence_status"])
    val presenceStatus: String? = null,
    val verified: Boolean = false,
    val staff: Boolean = false,
    val badges: List<String> = emptyList(),
    val subscription: String? = null,
    val links: Map<String, String?>? = null,
    val activity: PlayerActivity? = null,
    /** Ник на сервере (PATCH members/{id}/nickname). */
    val nickname: String? = null,
    val roleIds: List<String> = emptyList(),
    /** owner | admin | member */
    val role: String? = null,
    val lastSeenAt: Long = 0L,
    val createdAt: Long = 0L,
    val statusText: String? = null,
    val marker: String? = null
) {
    val isBot: Boolean get() = provider == "bot" || id?.startsWith("bot:") == true
    /** Имя для показа: серверный ник, иначе ник аккаунта. */
    val shownName: String get() = nickname?.takeIf { it.isNotBlank() } ?: username?.takeIf { it.isNotBlank() } ?: "Игрок"
    /** В сети, как в MC-Messenger: статус не offline и lastSeen за последние 2 минуты; боты всегда в сети. */
    val isOnline: Boolean get() {
        if (isBot) return true
        val st = presenceStatus?.lowercase()
        if (st == "offline") return false
        if (lastSeenAt > 0L) return System.currentTimeMillis() - lastSeenAt < 2 * 60 * 1000
        return st == "online" || st == "busy" || st == "dnd"
    }
}

data class PlayerActivity(
    val hosting: Boolean = false,
    val worldShare: Boolean? = null,
    val server: String? = null,
    val build: String? = null,
    val version: String? = null,
    val loader: String? = null,
    val status: String? = null
)

data class SessionResponse(
    val token: String,
    val user: MessengerUser
)

data class Conversation(
    val id: String,
    val type: String,
    @SerializedName(value = "title", alternate = ["name", "displayName", "display_name"])
    val title: String? = null,
    val description: String? = null,
    val peer: MessengerUser? = null,
    val members: List<MessengerUser> = emptyList(),
    @SerializedName(value = "unreadCount", alternate = ["unread_count"])
    val unreadCount: Int = 0,
    @SerializedName(value = "lastMessage", alternate = ["last_message"])
    val lastMessage: MessengerMessage? = null,
    @SerializedName(value = "avatarUrl", alternate = ["avatar_url", "icon", "iconUrl", "icon_url", "imageUrl", "image_url"])
    val avatarUrl: String? = null,
    @SerializedName(value = "coverUrl", alternate = ["cover_url", "bannerUrl", "banner_url"])
    val coverUrl: String? = null,
    val spaceKind: String? = null,
    val isProject: Boolean = false,
    val createdBy: String? = null,
    val myRole: String? = null,
    val roles: List<ServerRole> = emptyList(),
    val membersTotal: Int = 0,
    val mentionCount: Int = 0
) {
    val isDirect: Boolean get() = type == "dm" || peer != null
    /** server | group — как roomKind() в MC-Messenger. */
    val isServer: Boolean get() {
        if (isDirect) return false
        if (isProject) return true
        if (spaceKind == "group") return false
        if (spaceKind == "server") return true
        if (!description.isNullOrBlank() || !avatarUrl.isNullOrBlank() || !coverUrl.isNullOrBlank()) return true
        if (members.size > 10) return true
        val parts = title.orEmpty().split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return true
        val names = members.mapNotNull { it.username?.trim()?.lowercase() }
        val looksLikeDmGroup = parts.all { it in names }
        return !looksLikeDmGroup
    }
}

data class MessageListResponse(val messages: List<MessengerMessage> = emptyList())

data class MessageReply(
    val id: String,
    val senderId: String? = null,
    val senderUsername: String? = null,
    val body: String? = null,
    val deleted: Boolean = false,
    val attachmentName: String? = null
)

data class MessengerMessage(
    @SerializedName(value = "id", alternate = ["messageId", "message_id"])
    val id: String,
    @SerializedName(value = "senderId", alternate = ["sender_id", "userId", "user_id"])
    val senderId: String? = null,
    @SerializedName(value = "senderUsername", alternate = ["sender_username", "username", "authorName", "author_name"])
    val senderUsername: String? = null,
    val body: String? = null,
    @SerializedName(value = "createdAt", alternate = ["created_at", "timestamp"])
    val createdAt: Long? = null,
    @SerializedName(value = "editedAt", alternate = ["edited_at"])
    val editedAt: Long? = null,
    val deleted: Boolean = false,
    val kind: String? = null,
    @SerializedName(value = "replyToId", alternate = ["reply_to_id"])
    val replyToId: String? = null,
    val attachment: MessageAttachment? = null,
    val reactions: List<MessageReaction> = emptyList(),
    val pinned: Boolean = false,
    val channelId: String? = null,
    val replyTo: MessageReply? = null,
    val conversationId: String? = null,
    val pending: Boolean = false
)

data class MessageAttachment(
    val id: String? = null,
    @SerializedName(value = "name", alternate = ["fileName", "file_name", "filename"])
    val name: String? = null,
    @SerializedName(value = "mime", alternate = ["contentType", "content_type", "mimeType", "mime_type"])
    val mime: String? = null,
    val size: Long? = null,
    @SerializedName(value = "url", alternate = ["downloadUrl", "download_url", "path", "src"])
    val url: String? = null
) {
    val isImage: Boolean get() = mime?.startsWith("image/") == true ||
        name?.lowercase()?.let { n -> listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp").any { n.endsWith(it) } } == true
    val isVideo: Boolean get() = mime?.startsWith("video/") == true
    val isAudio: Boolean get() = mime?.startsWith("audio/") == true ||
        name?.lowercase()?.let { it.endsWith(".m4a") || it.endsWith(".ogg") || it.endsWith(".webm") || it.endsWith(".mp3") } == true
}

data class MessageReaction(
    val emoji: String,
    val count: Int = 0,
    val me: Boolean = false
)

data class AttachmentUpload(
    val name: String,
    val mime: String,
    val dataBase64: String
)

data class SendMessageRequest(
    val body: String,
    val channelId: String? = null,
    val replyToId: String? = null,
    val attachment: AttachmentUpload? = null
)

data class Channel(
    val id: String,
    val name: String,
    val kind: String = "text",
    val slug: String? = null,
    val topic: String? = null,
    val categoryId: String? = null,
    val position: Int = 0,
    val userLimit: Int? = null,
    val members: List<MessengerUser> = emptyList(),
    /** text | news | rules — вид текстового канала. */
    val channelKind: String? = null,
    val slowmodeSeconds: Int = 0,
    val isNsfw: Boolean = false,
    val bannerUrl: String? = null,
    val unreadCount: Int = 0,
    val mentionCount: Int = 0,
    /** Переопределения прав канала: без них закрытый канал выглядит открытым. */
    val overwrites: List<ChannelOverwrite> = emptyList()
) {
    val isVoice: Boolean get() = kind == "voice"
}

/** Переопределение права канала для роли или участника (channelPerms.ts MC-Messenger). */
data class ChannelOverwrite(
    val targetId: String,
    val targetType: String,
    val allow: Map<String, Boolean> = emptyMap(),
    val deny: Map<String, Boolean> = emptyMap()
)

data class ChannelCategory(
    val id: String,
    val name: String,
    val position: Int = 0
)

data class ServerChannels(
    val channels: List<Channel> = emptyList(),
    val categories: List<ChannelCategory> = emptyList()
)

data class ServerDetails(
    val conversation: Conversation,
    val channels: ServerChannels
)

data class FriendList(
    val friends: List<MessengerUser> = emptyList(),
    val incoming: List<MessengerUser> = emptyList(),
    val outgoing: List<MessengerUser> = emptyList()
)


data class MessengerSticker(
    val id: Int,
    val pack: String = "",
    val emoji: String = "",
    val url: String = "",
    val kind: String = "image"
)

data class MessengerStickerPack(
    val pack: String,
    val name: String = "",
    val count: Int = 0,
    val owned: Boolean = false,
    val cover: MessengerSticker? = null
)

data class MessengerStickerInventory(
    val all: List<MessengerSticker> = emptyList(),
    val mine: List<MessengerSticker> = emptyList(),
    val catalog: List<MessengerStickerPack> = emptyList()
)

data class ServerRole(
    val id: String,
    val name: String,
    val color: String = "#99AAB5",
    val position: Int = 0,
    val permissions: Map<String, Boolean> = emptyMap(),
    val hoist: Boolean = true
)

data class ServerInvite(
    val token: String,
    val createdBy: String? = null,
    val uses: Int = 0,
    val maxUses: Int? = null,
    val expiresAt: String? = null,
    val url: String? = null
)

data class InvitePreview(
    val token: String,
    val conversation: Conversation? = null,
    val inviter: MessengerUser? = null,
    val expired: Boolean = false,
    val uses: Int = 0,
    val maxUses: Int? = null
)


data class IceServerConfig(
    val urls: List<String> = emptyList(),
    val username: String? = null,
    val credential: String? = null
)

data class VoiceParticipant(
    val userId: String,
    val username: String = "",
    val muted: Boolean = false,
    val deafened: Boolean = false,
    val serverMuted: Boolean = false
)

data class MessengerVoiceUiState(
    val phase: String = "idle",
    val conversationId: String? = null,
    val peerId: String? = null,
    val peerName: String = "",
    val channelId: String? = null,
    val muted: Boolean = false,
    val deafened: Boolean = false,
    val speakerphone: Boolean = true,
    val connectedPeers: Int = 0,
    val participants: List<VoiceParticipant> = emptyList(),
    /** Кто сейчас говорит (vc_speaking), включая меня. */
    val speaking: Set<String> = emptySet(),
    /** Я показываю экран в голосовой комнате. */
    val sharingScreen: Boolean = false,
    /** Кто показывает экран (vc_screen_start / vc_screen_stop). */
    val screenSharers: Set<String> = emptySet(),
    val error: String? = null
)
