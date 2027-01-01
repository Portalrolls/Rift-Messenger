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

data class SessionResponse(
    val token: String,
    val user: MessengerUser
)

data class ApiError(
    val code: String? = null,
    val error: String? = null
)
