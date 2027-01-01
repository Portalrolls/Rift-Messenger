package app.rift.messenger.data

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
    val skinUrl: String? = null
)

data class SessionResponse(val token: String, val user: MessengerUser)

data class ConversationListResponse(val conversations: List<Conversation> = emptyList())

data class Conversation(
    val id: String,
    val type: String,
    val title: String? = null,
    val peer: MessengerUser? = null,
    val members: List<MessengerUser> = emptyList(),
    val unreadCount: Int = 0,
    val lastMessage: MessengerMessage? = null
)

data class MessageListResponse(val messages: List<MessengerMessage> = emptyList())

data class MessengerMessage(
    val id: String,
    val conversationId: String? = null,
    val senderId: String? = null,
    val senderUsername: String? = null,
    val body: String? = null,
    val createdAt: Long? = null,
    val editedAt: Long? = null,
    val deleted: Boolean = false,
    val kind: String? = null,
    val replyToId: String? = null
)

data class SendMessageRequest(
    val body: String,
    val channelId: String? = null,
    val replyToId: String? = null
)
