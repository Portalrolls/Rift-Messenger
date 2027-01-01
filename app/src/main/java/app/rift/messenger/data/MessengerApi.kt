package app.rift.messenger.data

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface MessengerApi {
    @POST("api/messenger/session")
    suspend fun createSession(@Body request: SessionRequest): Response<SessionResponse>

    @GET("api/messenger/conversations")
    suspend fun getConversations(@Query("limit") limit: Int = 100): Response<ConversationListResponse>

    @GET("api/messenger/conversations/{conversationId}/messages")
    suspend fun getMessages(
        @Path("conversationId") conversationId: String,
        @Query("limit") limit: Int = 50,
        @Query("before") before: Long? = null,
        @Query("channelId") channelId: String? = null
    ): Response<MessageListResponse>

    @POST("api/messenger/conversations/{conversationId}/messages")
    suspend fun sendMessage(
        @Path("conversationId") conversationId: String,
        @Body request: SendMessageRequest
    ): Response<Map<String, Any>>
}
