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

// Без этой аннотации Kotlin превращает Map<String, Any> в Map<String, ?>, и Retrofit отклоняет метод.
@JvmSuppressWildcards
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

    @POST("api/messenger/conversations/{conversationId}/channels")
    suspend fun createChannel(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/categories")
    suspend fun createCategory(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, String>
    ): Response<JsonElement>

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

    @GET("api/messenger/conversations/{conversationId}/messages/search")
    suspend fun searchMessages(
        @Path("conversationId") conversationId: String,
        @Query("q") query: String,
        @Query("channelId") channelId: String? = null
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/pins")
    suspend fun getPinnedMessages(
        @Path("conversationId") conversationId: String,
        @Query("channelId") channelId: String? = null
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

    @DELETE("api/messenger/friends/{userId}")
    suspend fun removeFriend(@Path("userId") userId: String): Response<JsonElement>

    @POST("api/messenger/users/{userId}/block")
    suspend fun blockUser(@Path("userId") userId: String, @Body body: Map<String, String> = emptyMap()): Response<JsonElement>

    @GET("api/messenger/users/blocked")
    suspend fun getBlockedUsers(): Response<JsonElement>

    @POST("api/messenger/presence")
    suspend fun setPresence(@Body body: Map<String, String>): Response<JsonElement>

    @POST("api/messenger/reports")
    suspend fun sendReport(@Body body: Map<String, String?>): Response<JsonElement>

    @POST("api/messenger/conversations/group")
    suspend fun createGroup(@Body body: Map<String, Any>): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/join")
    suspend fun joinPublicConversation(@Path("conversationId") conversationId: String): Response<JsonElement>

    @GET("api/messenger/invites/{token}")
    suspend fun getInvite(@Path("token") token: String): Response<JsonElement>

    @POST("api/messenger/invites/{token}/join")
    suspend fun joinInvite(@Path("token") token: String): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/invites")
    suspend fun createInvite(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/invites")
    suspend fun getInvites(@Path("conversationId") conversationId: String): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/invites/{token}")
    suspend fun deleteInvite(
        @Path("conversationId") conversationId: String,
        @Path("token") token: String
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/roles")
    suspend fun getRoles(@Path("conversationId") conversationId: String): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/roles")
    suspend fun createRole(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @PATCH("api/messenger/conversations/{conversationId}/roles/{roleId}")
    suspend fun updateRole(
        @Path("conversationId") conversationId: String,
        @Path("roleId") roleId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/roles/{roleId}")
    suspend fun deleteRole(
        @Path("conversationId") conversationId: String,
        @Path("roleId") roleId: String
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/members/{userId}/roles")
    suspend fun assignRole(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String,
        @Body body: Map<String, String>
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/members/{userId}/roles/{roleId}")
    suspend fun removeRole(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String,
        @Path("roleId") roleId: String
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/members/{userId}")
    suspend fun kickMember(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/audit")
    suspend fun getAuditLog(@Path("conversationId") conversationId: String): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/bans")
    suspend fun getBans(@Path("conversationId") conversationId: String): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/bans")
    suspend fun banUser(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/bans/{userId}")
    suspend fun unbanUser(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/mutes")
    suspend fun getMutes(@Path("conversationId") conversationId: String): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/members/{userId}/mute")
    suspend fun muteMember(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @DELETE("api/messenger/conversations/{conversationId}/members/{userId}/mute")
    suspend fun unmuteMember(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String
    ): Response<JsonElement>

    @PATCH("api/messenger/conversations/{conversationId}/members/{userId}/nickname")
    suspend fun setMemberNickname(
        @Path("conversationId") conversationId: String,
        @Path("userId") userId: String,
        @Body body: Map<String, String?>
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/settings")
    suspend fun getConversationSettings(@Path("conversationId") conversationId: String): Response<JsonElement>

    @PATCH("api/messenger/conversations/{conversationId}/settings")
    suspend fun updateConversationSettings(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @GET("api/messenger/conversations/{conversationId}/invites")
    suspend fun listConversationInvites(@Path("conversationId") conversationId: String): Response<JsonElement>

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

    @POST("api/messenger/conversations/{conversationId}/typing")
    suspend fun sendTyping(
        @Path("conversationId") conversationId: String,
        @Body body: Map<String, String> = emptyMap()
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/signals")
    suspend fun sendSignal(
        @Path("conversationId") conversationId: String,
        @Body body: okhttp3.RequestBody
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/voice/{channelId}/join")
    suspend fun joinVoice(
        @Path("conversationId") conversationId: String,
        @Path("channelId") channelId: String,
        @Body body: Map<String, Any?>
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/voice/{channelId}/leave")
    suspend fun leaveVoice(
        @Path("conversationId") conversationId: String,
        @Path("channelId") channelId: String
    ): Response<JsonElement>

    @POST("api/messenger/conversations/{conversationId}/voice/{channelId}/state")
    suspend fun setVoiceState(
        @Path("conversationId") conversationId: String,
        @Path("channelId") channelId: String,
        @Body body: Map<String, Boolean>
    ): Response<JsonElement>
}
