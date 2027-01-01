package app.rift.messenger.data

import com.google.gson.JsonElement
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface MessengerApi {
    @POST("api/messenger/session")
    suspend fun createSession(@Body request: SessionRequest): Response<JsonElement>

    @GET("api/messenger/me")
    suspend fun getMe(): Response<JsonElement>

    @GET("api/messenger/conversations")
    suspend fun getConversations(@Query("limit") limit: Int = 100): Response<JsonElement>

    @POST("api/messenger/conversations/dm")
    suspend fun openDirectMessage(@Body body: Map<String, String>): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}")
    suspend fun getConversation(@Path("conversationId") conversationId: String): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/channels")
    suspend fun getChannels(@Path("conversationId") conversationId: String): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/read")
    suspend fun markConversationRead(
        @Path("conversationId") conversationId: String
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/messages")
    suspend fun getMessages(
        @Path("conversationId") conversationId: String,
        @Query("limit") limit: Int = 50,
        @Query("before") before: Long? = null,
        @Query("channelId") channelId: String? = null
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/messages")
    suspend fun sendMessage(
        @Path("conversationId") conversationId: String,
        @Body request: SendMessageRequest
    ): Response<JsonElement>

    @PATCH("api/messenger/conversations/{conversationId}/messages/{messageId}")
    suspend fun editMessage(
        @Path("conversationId") conversationId: String,
        @Path("messageId") messageId: String,
        @Body body: Map<String, String>
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/messages/{messageId}")
    suspend fun deleteMessage(
        @Path("conversationId") conversationId: String,
        @Path("messageId") messageId: String
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/messages/{messageId}/reactions")
    suspend fun reactToMessage(
        @Path("conversationId") conversationId: String,
        @Path("messageId") messageId: String,
        @Body body: Map<String, String>
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/messages/{messageId}/pin")
    suspend fun pinMessage(
        @Path("conversationId") conversationId: String,
        @Path("messageId") messageId: String,
        @Body body: Map<String, Boolean>
    ): Response<JsonElement>

    @GET("api/messenger/friends")
    suspend fun getFriends(): Response<JsonElement>

    @GET("api/messenger/stickers")
    suspend fun getStickers(): Response<JsonElement>

    @GET("api/messenger/stickers/mine")
    suspend fun getMyStickers(): Response<JsonElement>

    @GET("api/messenger/stickers/catalog")
    suspend fun getStickerCatalog(): Response<JsonElement>

    @POST("api/messenger/stickers/packs")
    suspend fun setStickerPack(@Body body: Map<String, Any>): Response<JsonElement>

    @GET("api/messenger/users/{userId}/profile")
    suspend fun getUserProfile(@Path("userId") userId: String): Response<JsonElement>

    @GET("api/messenger/users/search")
    suspend fun searchUsers(
        @Query("q") query: String,
        @Query("limit") limit: Int = 5
    ): Response<JsonElement>

    @POST("api/messenger/friends/{userId}/request")
    suspend fun sendFriendRequest(@Path("userId") userId: String): Response<JsonElement>

    @POST("api/messenger/friends/{userId}/accept")
    suspend fun acceptFriendRequest(@Path("userId") userId: String): Response<JsonElement>

    @DELETE("api/messenger/friends/{userId}")
    suspend fun declineFriendRequest(@Path("userId") userId: String): Response<JsonElement>

    @GET("api/messenger/rtc-config")
    suspend fun getRtcConfig(): Response<JsonElement>
}
