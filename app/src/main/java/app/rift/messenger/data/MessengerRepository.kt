package app.rift.messenger.data

import app.rift.messenger.security.TokenVault

class MessengerRepository(
    private val api: MessengerApi,
    private val tokenVault: TokenVault
) {
    suspend fun signInWithMinecraftCredential(
        minecraftAccessToken: String,
        skinUrl: String? = null
    ): Result<SessionResponse> = runCatching {
        require(minecraftAccessToken.isNotBlank()) { "Не найден токен Minecraft-аккаунта" }
        val response = api.createSession(SessionRequest("msa", minecraftAccessToken, skinUrl))
        check(response.isSuccessful) { "MC-Messenger отклонил вход: HTTP ${response.code()}" }
        val session = requireNotNull(response.body()) { "Пустой ответ сессии MC-Messenger" }
        require(session.token.isNotBlank()) { "Сервер не вернул токен сессии" }
        tokenVault.saveToken(session.token)
        session
    }

    suspend fun conversations(): Result<List<Conversation>> = runCatching {
        val response = api.getConversations()
        check(response.isSuccessful) { "Не удалось загрузить чаты: HTTP ${response.code()}" }
        response.body()?.conversations.orEmpty()
    }

    suspend fun messages(
        conversationId: String,
        channelId: String? = null,
        before: Long? = null
    ): Result<List<MessengerMessage>> = runCatching {
        val response = api.getMessages(conversationId, before = before, channelId = channelId)
        check(response.isSuccessful) { "Не удалось загрузить сообщения: HTTP ${response.code()}" }
        response.body()?.messages.orEmpty()
    }

    suspend fun send(
        conversationId: String,
        text: String,
        channelId: String? = null,
        replyToId: String? = null
    ): Result<Map<String, Any>> = runCatching {
        require(text.isNotBlank()) { "Сообщение не может быть пустым" }
        val response = api.sendMessage(conversationId, SendMessageRequest(text, channelId, replyToId))
        check(response.isSuccessful) { "Не удалось отправить сообщение: HTTP ${response.code()}" }
        response.body().orEmpty()
    }

    fun signOut() = tokenVault.clear()
}
