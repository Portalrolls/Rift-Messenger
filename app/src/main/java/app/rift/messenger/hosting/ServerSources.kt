package app.rift.messenger.hosting

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/*
 * Источники версий и файлов ядер — дословный порт listVersions()/resolveJarUrl()
 * из ПК-клиента (src/main/hostedServers.ts): PaperMC fill API, Purpur, Leaves, Leaf,
 * Fabric/Quilt meta, Mojang manifest и релизы GitHub для остальных ядер.
 */

object ServerSources {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val versionCache = HashMap<String, Pair<Long, List<String>>>()
    private val jarUrlCache = HashMap<String, Pair<Long, String>>()

    private val FILL_PROJECTS = mapOf("paper" to "paper", "folia" to "folia", "velocity" to "velocity", "waterfall" to "waterfall")
    private const val LEAVES_API = "https://api.leavesmc.org/v2/projects/leaves"
    private const val LEAF_API = "https://api.leafmc.one/v2/projects/leaf"
    private const val FILL_API = "https://fill.papermc.io/v3/projects"

    private suspend fun getJson(url: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val res = http.newCall(Request.Builder().url(url)
                .header("User-Agent", "Undefined-Client")
                .header("Accept", "application/json").build()).execute()
            res.use { r ->
                if (!r.isSuccessful) return@runCatching null
                val body = r.body?.string().orEmpty().trim()
                when {
                    body.startsWith("{") -> JSONObject(body)
                    body.startsWith("[") -> JSONObject().put("__arr", JSONArray(body))
                    else -> null
                }
            }
        }.getOrNull()
    }

    private fun JSONObject?.array(key: String = "__arr"): JSONArray? = when {
        this == null -> null
        has(key) -> optJSONArray(key)
        else -> optJSONArray(key)
    }

    private suspend fun vanillaVersions(): List<String> {
        val data = getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
        val versions = data?.optJSONArray("versions") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until versions.length()) {
            val row = versions.optJSONObject(i) ?: continue
            if (row.optString("type") == "release") out.add(row.optString("id"))
        }
        return out
    }

    private fun flattenFillVersions(data: JSONObject?): List<String> {
        val versions = data?.opt("versions") ?: return emptyList()
        val out = ArrayList<String>()
        if (versions is JSONArray) {
            for (i in 0 until versions.length()) {
                val row = versions.opt(i)
                val name = if (row is JSONObject) row.optString("name", row.optString("version")) else row?.toString().orEmpty()
                if (name.isNotBlank() && name !in out) out.add(name)
            }
            return out
        }
        if (versions is JSONObject) {
            for (key in versions.keys()) {
                val list = versions.optJSONArray(key) ?: continue
                for (i in 0 until list.length()) {
                    val row = list.opt(i) as? JSONObject ?: continue
                    val name = row.optString("name", row.optString("version"))
                    if (name.isNotBlank() && name !in out) out.add(name)
                }
            }
        }
        return out
    }

    /** Список версий для ядра — как listVersions(). */
    suspend fun versions(software: String): List<String> {
        versionCache[software]?.let { (at, list) -> if (System.currentTimeMillis() - at < 10 * 60_000) return list }
        var list: List<String> = emptyList()
        when {
            FILL_PROJECTS.containsKey(software) -> list = flattenFillVersions(getJson("$FILL_API/${FILL_PROJECTS[software]}"))
            software == "leaves" -> list = getJson(LEAVES_API)?.optJSONArray("versions")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.reversed()
            }.orEmpty()
            software == "leaf" -> list = getJson(LEAF_API)?.optJSONArray("versions")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.reversed()
            }.orEmpty()
            software == "purpur" -> list = getJson("https://api.purpurmc.org/v2/purpur")?.optJSONArray("versions")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.reversed()
            }.orEmpty()
            software == "fabric" || software == "sponge" -> list = getJson("https://meta.fabricmc.net/v2/versions/game")?.array()?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    .filter { it.optBoolean("stable", true) }
                    .map { it.optString("version") }
            }.orEmpty()
            software == "quilt" -> list = getJson("https://meta.quiltmc.org/v3/versions/game")?.array()?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    .filter { it.optBoolean("stable", true) }
                    .map { it.optString("version") }
            }.orEmpty()
            software == "bungeecord" -> list = listOf("latest")
            else -> list = vanillaVersions()
        }
        list = list.filter { it.isNotBlank() }.take(40)
        if (list.isNotEmpty()) versionCache[software] = System.currentTimeMillis() to list
        return list
    }

    private suspend fun fillJar(project: String, version: String): String {
        val data = getJson("$FILL_API/$project/versions/${java.net.URLEncoder.encode(version, "UTF-8")}/builds")
        val builds = data?.optJSONArray("builds") ?: error("Для этой версии нет сборки $project")
        val rows = (0 until builds.length()).mapNotNull { builds.optJSONObject(it) }
        val stable = rows.filter { it.optString("channel").uppercase() == "STABLE" }
        val pick = (stable.ifEmpty { rows }).firstOrNull() ?: error("Для этой версии нет сборки $project")
        return pick.optJSONObject("downloads")?.optJSONObject("server:default")?.optString("url")
            ?.takeIf { it.isNotBlank() } ?: error("Для этой версии нет сборки $project")
    }

    private suspend fun paperJar(api: String, version: String, label: String): String {
        val data = getJson("$api/versions/${java.net.URLEncoder.encode(version, "UTF-8")}/builds")
        val builds = data?.optJSONArray("builds") ?: error("Для этой версии нет сборки $label")
        val rows = (0 until builds.length()).mapNotNull { builds.optJSONObject(it) }
        val stable = rows.filter {
            val channel = it.optString("channel", "default").lowercase()
            channel == "default" || channel == "stable"
        }
        val pool = stable.ifEmpty { rows }
        val pick = pool.lastOrNull() ?: error("Для этой версии нет сборки $label")
        val file = pick.optJSONObject("downloads")?.let { it.optJSONObject("application") ?: it.optJSONObject("primary") }
        val name = file?.optString("name").orEmpty()
        val build = pick.optInt("build", -1)
        if (name.isBlank() || build <= 0) error("Для этой версии нет сборки $label")
        return "$api/versions/${java.net.URLEncoder.encode(version, "UTF-8")}/builds/$build/downloads/${java.net.URLEncoder.encode(name, "UTF-8")}"
    }

    private suspend fun leafJarUrls(version: String): List<String> {
        val apiUrl = paperJar(LEAF_API, version, "leaf")
        val file = Regex("/downloads/([^/?#]+)$").find(apiUrl)?.groupValues?.get(1) ?: return listOf(apiUrl)
        val github = "https://github.com/Winds-Studio/Leaf/releases/download/ver-${java.net.URLEncoder.encode(version, "UTF-8")}/$file"
        return listOf(github, apiUrl)
    }

    /** Прямая ссылка на server.jar — как resolveJarUrl(). Кешируется на 10 минут. */
    suspend fun resolveJarUrl(server: HostedServer): String {
        val key = server.software + "@" + server.gameVersion
        jarUrlCache[key]?.let { (at, url) -> if (System.currentTimeMillis() - at < 10 * 60_000) return url }
        val version = server.gameVersion
        val url: String = when (server.software) {
            in FILL_PROJECTS.keys -> fillJar(FILL_PROJECTS[server.software]!!, version)
            "leaves" -> paperJar(LEAVES_API, version, "leaves")
            "leaf" -> leafJarUrls(version).first()
            "purpur" -> "https://api.purpurmc.org/v2/purpur/${java.net.URLEncoder.encode(version, "UTF-8")}/latest/download"
            "vanilla", "sponge" -> {
                val manifest = getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
                val hit = manifest?.optJSONArray("versions")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("id") == version }
                } ?: error("Этой версии нет в манифесте Mojang")
                val meta = getJson(hit.optString("url")) ?: error("Этой версии нет в манифесте Mojang")
                meta.optJSONObject("downloads")?.optJSONObject("server")?.optString("url")
                    ?.takeIf { it.isNotBlank() } ?: error("У этой версии нет server.jar")
            }
            "fabric" -> {
                val loaders = getJson("https://meta.fabricmc.net/v2/versions/loader")?.array()
                val installer = getJson("https://meta.fabricmc.net/v2/versions/installer")?.array()
                val loader = loaders?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optBoolean("stable", true) }?.optString("version") }.orEmpty()
                val inst = installer?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull()?.optString("version") }.orEmpty()
                if (loader.isBlank() || inst.isBlank()) error("Не удалось получить версии Fabric")
                "https://meta.fabricmc.net/v2/versions/loader/${java.net.URLEncoder.encode(version, "UTF-8")}/$loader/$inst/server/jar"
            }
            "quilt" -> {
                val loaders = getJson("https://meta.quiltmc.org/v3/versions/loader")?.array()
                val loader = loaders?.let { arr ->
                    val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    (rows.firstOrNull { it.optBoolean("stable", true) } ?: rows.firstOrNull())?.optString("version")
                }.orEmpty()
                if (loader.isBlank()) error("Не удалось получить версии Quilt")
                "https://meta.quiltmc.org/v3/versions/loader/${java.net.URLEncoder.encode(version, "UTF-8")}/$loader/server/jar"
            }
            "spigot" -> "https://download.getbukkit.org/spigot/spigot-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "bukkit" -> "https://download.getbukkit.org/craftbukkit/craftbukkit-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "bungeecord" -> "https://ci.md-5.net/job/BungeeCord/lastSuccessfulBuild/artifact/bootstrap/target/BungeeCord.jar"
            "mohist" -> "https://mohistmc.com/api/${java.net.URLEncoder.encode(version, "UTF-8")}/latest/download"
            "pufferfish" -> {
                val branch = if (version.startsWith("1.")) version.split(".").take(2).joinToString(".") else version
                "https://ci.pufferfish.host/job/Pufferfish-${java.net.URLEncoder.encode(branch, "UTF-8")}/lastSuccessfulBuild/artifact/pufferfish-server/build/libs/pufferfish-paperclip.jar"
            }
            "canvas" -> "https://github.com/CraftCanvasMC/Canvas/releases/latest/download/canvas-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "arclight" -> "https://github.com/IzzelAliz/Arclight/releases/latest/download/arclight-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "youer" -> "https://github.com/MohistMC/Youer/releases/latest/download/youer-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "banner" -> "https://github.com/MohistMC/Banner/releases/latest/download/banner-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            "divinemc" -> "https://github.com/DivineMC/DivineMC/releases/latest/download/divinemc-${java.net.URLEncoder.encode(version, "UTF-8")}.jar"
            else -> error("Для этого ядра нет прямой ссылки")
        }
        jarUrlCache[key] = System.currentTimeMillis() to url
        return url
    }
}
