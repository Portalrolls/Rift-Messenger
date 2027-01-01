package app.rift.messenger.data

import app.rift.messenger.BuildConfig
import app.rift.messenger.security.TokenVault
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

object ApiFactory {
    /**
     * Retrofit работает поверх общего клиента [Edge.client]: он сам подставляет
     * активный вход (Москва/Европа), Bearer-токен сессии и заголовки клиента.
     */
    @Suppress("UNUSED_PARAMETER")
    fun create(tokenVault: TokenVault): MessengerApi =
        Retrofit.Builder()
            .baseUrl(BuildConfig.MESSENGER_API_BASE)
            .client(Edge.client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MessengerApi::class.java)
}
