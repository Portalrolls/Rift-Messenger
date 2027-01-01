package app.rift.messenger.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Зашифрованное хранилище сессии MC-Messenger. Хранилище открывается один раз
 * на процесс, токен держится в памяти: сетевой слой читает его на каждом запросе.
 */
class TokenVault(context: Context) {
    private val preferences: SharedPreferences = open(context.applicationContext)

    fun readToken(): String? {
        cached?.let { return it.ifBlank { null } }
        val value = runCatching { preferences.getString(KEY_TOKEN, null) }.getOrNull()
        cached = value.orEmpty()
        return value
    }

    fun saveToken(token: String) {
        cached = token
        preferences.edit().putString(KEY_TOKEN, token).apply()
    }

    fun clear() {
        cached = ""
        preferences.edit().remove(KEY_TOKEN).remove(KEY_PROVIDER).remove(KEY_ELY_REFRESH).remove(KEY_GAME).apply()
    }

    var provider: String?
        get() = preferences.getString(KEY_PROVIDER, null)
        set(value) { preferences.edit().putString(KEY_PROVIDER, value).apply() }

    var elyRefreshToken: String?
        get() = preferences.getString(KEY_ELY_REFRESH, null)
        set(value) { preferences.edit().putString(KEY_ELY_REFRESH, value).apply() }

    /** Токен игры для смены скина: Minecraft (MSA) или Ely.by. */
    var gameAccessToken: String?
        get() = preferences.getString(KEY_GAME, null)
        set(value) { preferences.edit().putString(KEY_GAME, value).apply() }

    /** Сохранённый аккаунт: полный снимок сессии, чтобы переключаться без повторного входа. */
    data class SavedAccount(val id: String, val name: String, val provider: String, val token: String, val game: String?, val elyRefresh: String?)

    fun accounts(): List<SavedAccount> = runCatching {
        val arr = org.json.JSONArray(preferences.getString(KEY_ACCOUNTS, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SavedAccount(o.getString("id"), o.optString("name"), o.optString("provider", "microsoft"), o.getString("token"),
                o.optString("game").ifBlank { null }, o.optString("ely").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    private fun writeAccounts(list: List<SavedAccount>) {
        val arr = org.json.JSONArray()
        list.forEach { a ->
            arr.put(org.json.JSONObject().put("id", a.id).put("name", a.name).put("provider", a.provider).put("token", a.token)
                .put("game", a.game.orEmpty()).put("ely", a.elyRefresh.orEmpty()))
        }
        preferences.edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    /** Запомнить текущую сессию под игроком [id]. */
    fun rememberCurrent(id: String, name: String) {
        val token = readToken() ?: return
        val entry = SavedAccount(id, name, provider ?: "microsoft", token, gameAccessToken, elyRefreshToken)
        writeAccounts(listOf(entry) + accounts().filter { it.id != id })
    }

    fun forget(id: String) = writeAccounts(accounts().filter { it.id != id })

    /** Сделать сохранённый аккаунт текущим. */
    fun restore(id: String): Boolean {
        val a = accounts().firstOrNull { it.id == id } ?: return false
        clear()
        saveToken(a.token)
        provider = a.provider
        a.game?.let { gameAccessToken = it }
        a.elyRefresh?.let { elyRefreshToken = it }
        return true
    }

    companion object {
        private const val KEY_ACCOUNTS = "saved_accounts"
        private const val KEY_GAME = "game_access_token"
        private const val KEY_TOKEN = "messenger_session_token"
        private const val KEY_PROVIDER = "messenger_provider"
        private const val KEY_ELY_REFRESH = "ely_refresh_token"
        @Volatile private var cached: String? = null
        @Volatile private var shared: SharedPreferences? = null

        private fun open(context: Context): SharedPreferences = shared ?: synchronized(this) {
            shared ?: runCatching {
                EncryptedSharedPreferences.create(
                    context,
                    "rift_secure_session",
                    MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.getOrElse {
                // Повреждённый keystore после переустановки: начинаем с чистого хранилища.
                context.deleteSharedPreferences("rift_secure_session")
                EncryptedSharedPreferences.create(
                    context,
                    "rift_secure_session",
                    MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.also { shared = it }
        }

        /** Токен без Context — для ссылок на вложения. */
        fun currentToken(): String? = cached?.ifBlank { null }
    }
}
