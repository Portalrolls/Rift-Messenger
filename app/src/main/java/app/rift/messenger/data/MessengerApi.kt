package app.rift.messenger.data

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

interface MessengerApi {
    @POST("api/messenger/session")
    suspend fun createSession(@Body request: SessionRequest): Response<SessionResponse>
}
