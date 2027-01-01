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
    val username: String? = null,
    val provider: String? = null,
    @SerializedName(value = "skinUrl", alternate = ["skin_url"])
    val skinUrl: String? = null,
    @SerializedName(value = "avatarUrl", alternate = ["avatar_url"])
    val avatarUrl: String? = null,
    @SerializedName(value = "bannerUrl", alternate = ["banner_url"])
    val bannerUrl: String? = null,
    val bio: String? = null,
    @SerializedName(value = "presenceStatus", alternate = ["presence_status"])
    val presenceStatus: String? = null,
    val verified: Boolean = false,
    val staff: Boolean = false,
    val badges: List<String> = emptyList(),
    val subscription: String? = null,
    val links: Map<String, String?>? = null,
    val activity: PlayerActivity? = null
)

data class PlayerActivity(
    val hosting: Boolean = false,
    val worldShare: Boolean? = null,
    val server: String? = null,
    val build: String? = null,
    val version: String? = null,
    val loader: String? = null
)

data class SessionResponse(
    val token: String,
    val user: MessengerUser
)

data class Conversation(
    val id: String,
    val type: String,
    val title: String? = null,
    val description: String? = null,
    val peer: MessengerUser? = null,
    val members: List<MessengerUser> = emptyList(),
    @SerializedName(value = "unreadCount", alternate = ["unread_count"])
    val unreadCount: Int = 0,
    @SerializedName(value = "lastMessage", alternate = ["last_message"])
    val lastMessage: MessengerMessage? = null,
    val avatarUrl: String? = null,
    val coverUrl: String? = null,
    val spaceKind: String? = null,
    val isProject: Boolean = false
)

data class MessageListResponse(val messages: List<MessengerMessage> = emptyList())

data class MessengerMessage(
    val id: String,
    @SerializedName(value = "senderId", alternate = ["sender_id"])
    val senderId: String? = null,
    @SerializedName(value = "senderUsername", alternate = ["sender_username"])
    val senderUsername: String? = null,
    val body: String? = null,
    @SerializedName(value = "createdAt", alternate = ["created_at"])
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
    val channelId: String? = null
)

data class MessageAttachment(
    val id: String? = null,
    val name: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    val url: String? = null
)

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
    val members: List<MessengerUser> = emptyList()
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
    val permissions: Map<String, Boolean> = emptyMap()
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
    val speakerphone: Boolean = true,
    val connectedPeers: Int = 0,
    val participants: List<VoiceParticipant> = emptyList(),
    val error: String? = null
)
