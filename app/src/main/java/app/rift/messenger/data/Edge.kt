package app.rift.messenger.data

import android.content.Context
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.rift.messenger.security.TokenVault
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Вход на сайт MC-Messenger, как в десктопном клиенте:
 *  - «ru»: https://uprojects.site/client, DNS закреплён за московским origin 46.149.68.113
 *    (имя хоста остаётся прежним, поэтому TLS/SNI не ломается);
 *  - «eu»: https://eu.uprojects.site/client (Германия).
 * Режим «auto» выбирает вход по стране устройства, GET-запросы при сетевой
 * ошибке или 502/503/504 один раз повторяются через второй вход.
 */
object Edge {
    const val MOSCOW_ORIGIN = "46.149.68.113"
    const val HOST_RU = "uprojects.site"
    const val HOST_EU = "eu.uprojects.site"
    private val PIN_HOSTS = setOf("uprojects.site", "www.uprojects.site")
    private val EDGE_HOSTS = setOf(HOST_RU, "www.uprojects.site", HOST_EU)
    private val RU_COUNTRIES = setOf("ru", "by", "kz", "am", "kg", "uz", "tj", "az", "md")

    enum class Route(val title: String) { AUTO("Автоматически"), RU("Москва"), EU("Европа") }

    private var prefs: android.content.SharedPreferences? = null
    private var vault: TokenVault? = null

    /** Выбранный пользователем режим. */
    var route by mutableStateOf(Route.AUTO)
        private set

    /** Фактический вход, через который сейчас идут запросы: "ru" или "eu". */
    var active by mutableStateOf("ru")
        private set

    var detectedCountry: String = ""
        private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("rift_connection", Context.MODE_PRIVATE)
        prefs = p
        vault = TokenVault(context)
        detectedCountry = detectCountry(context)
        route = runCatching { Route.valueOf(p.getString("route", Route.AUTO.name)!!) }.getOrDefault(Route.AUTO)
        active = when (route) {
            Route.RU -> "ru"
            Route.EU -> "eu"
            Route.AUTO -> p.getString("auto_active", null) ?: if (detectedCountry in RU_COUNTRIES || detectedCountry.isBlank()) "ru" else "eu"
        }
    }

    fun choose(next: Route) {
        route = next
        prefs?.edit()?.putString("route", next.name)?.apply()
        active = when (next) {
            Route.RU -> "ru"
            Route.EU -> "eu"
            Route.AUTO -> if (detectedCountry in RU_COUNTRIES || detectedCountry.isBlank()) "ru" else "eu"
        }
        prefs?.edit()?.putString("auto_active", active)?.apply()
    }

    val host: String get() = if (active == "eu") HOST_EU else HOST_RU

    /** Базовый адрес API с завершающим слэшем, например https://uprojects.site/client/ */
    val base: String get() = "https://$host/client/"

    val label: String get() = if (active == "eu") "Европа · $HOST_EU" else "Москва · $HOST_RU"

    fun isEdgeHost(host: String): Boolean = host.lowercase(Locale.ROOT).trimEnd('.') in EDGE_HOSTS

    private fun failover(): Boolean {
        if (route != Route.AUTO) return false
        active = if (active == "eu") "ru" else "eu"
        prefs?.edit()?.putString("auto_active", active)?.apply()
        return true
    }

    private fun detectCountry(context: Context): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val fromNetwork = runCatching { tm?.networkCountryIso }.getOrNull().orEmpty()
        val fromSim = runCatching { tm?.simCountryIso }.getOrNull().orEmpty()
        val zone = TimeZone.getDefault().id.orEmpty()
        val fromZone = when {
            zone.startsWith("Europe/Moscow") || zone.startsWith("Europe/Samara") ||
                zone.startsWith("Europe/Volgograd") || zone.startsWith("Europe/Kaliningrad") ||
                zone.startsWith("Asia/Yekaterinburg") || zone.startsWith("Asia/Novosibirsk") ||
                zone.startsWith("Asia/Krasnoyarsk") || zone.startsWith("Asia/Irkutsk") ||
                zone.startsWith("Asia/Vladivostok") || zone.startsWith("Asia/Omsk") ||
                zone.startsWith("Asia/Yakutsk") || zone.startsWith("Asia/Magadan") ||
                zone.startsWith("Asia/Kamchatka") -> "ru"
            zone == "Europe/Minsk" -> "by"
            else -> ""
        }
        return listOf(fromNetwork, fromSim, fromZone, Locale.getDefault().country)
            .map { it.lowercase(Locale.ROOT) }
            .firstOrNull { it.length == 2 }
            .orEmpty()
    }

    /** DNS: на московском входе uprojects.site всегда ведёт на origin, системный DNS — запасной. */
    val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val name = hostname.lowercase(Locale.ROOT).trimEnd('.')
            if (name in PIN_HOSTS) {
                val pinned = InetAddress.getByAddress(hostname, byteArrayOf(46, 149.toByte(), 68, 113))
                if (active == "ru") {
                    val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
                    return (listOf(pinned) + system).distinctBy { it.hostAddress }
                }
                return runCatching { Dns.SYSTEM.lookup(hostname) }.getOrNull()?.takeIf { it.isNotEmpty() }
                    ?: listOf(pinned)
            }
            return try {
                Dns.SYSTEM.lookup(hostname)
            } catch (e: UnknownHostException) {
                if (name == HOST_EU) throw UnknownHostException("Не удалось найти адрес $HOST_EU. Переключите вход на «Москва» в настройках.")
                throw e
            }
        }
    }

    private fun rewrite(url: HttpUrl, direct: Boolean = false): HttpUrl =
        if (!direct && isEdgeHost(url.host) && url.host != host) url.newBuilder().host(host).build() else url

    /** Переписывает хост на активный вход, ставит заголовки клиента и делает GET-failover. */
    private val edgeInterceptor = Interceptor { chain ->
        val original = chain.request()
        val onEdge = isEdgeHost(original.url.host)
        // x-uc-direct: запрос обязан уйти именно на указанный вход (Pixi Pro/Ultra/Flash — только EU).
        val direct = original.header("x-uc-direct") != null
        val builder = original.newBuilder().url(rewrite(original.url, direct)).removeHeader("x-uc-direct")
        if (onEdge) {
            builder.header("User-Agent", "Undefined-Client")
            if (original.header("Accept") == null) builder.header("Accept", "application/json")
            if (original.header("Authorization") == null) {
                vault?.readToken()?.takeIf(String::isNotBlank)?.let { builder.header("Authorization", "Bearer $it") }
            }
        }
        val request = builder.build()
        val canFailover = onEdge && !direct && request.method == "GET" && request.header("x-uc-no-failover") == null
        try {
            val response = chain.proceed(request)
            if (canFailover && response.code in setOf(502, 503, 504) && failover()) {
                response.close()
                chain.proceed(request.newBuilder().url(rewrite(request.url)).build())
            } else response
        } catch (e: IOException) {
            if (canFailover && failover()) chain.proceed(request.newBuilder().url(rewrite(request.url)).build())
            else throw e
        }
    }

    /** Общий клиент: API, SSE, новости, картинки, голос. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(dns)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(edgeInterceptor)
            .build()
    }

    /** SSE: тот же клиент без таймаута чтения. */
    val streamClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    /** Проверка входа: GET /api/news без failover, как в десктопе. */
    fun probe(which: String): Long? = runCatching {
        val h = if (which == "eu") HOST_EU else HOST_RU
        val started = System.nanoTime()
        val req = okhttp3.Request.Builder().url("https://$h/client/api/news?lang=ru&limit=1")
            .header("x-uc-no-failover", "1").build()
        val probeClient = OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (which == "ru" && hostname in PIN_HOSTS)
                    listOf(InetAddress.getByAddress(hostname, byteArrayOf(46, 149.toByte(), 68, 113)))
                else Dns.SYSTEM.lookup(hostname)
        }).callTimeout(4, TimeUnit.SECONDS).build()
        probeClient.newCall(req).execute().use { r: Response -> if (r.isSuccessful) (System.nanoTime() - started) / 1_000_000 else null }
    }.getOrNull()
}
