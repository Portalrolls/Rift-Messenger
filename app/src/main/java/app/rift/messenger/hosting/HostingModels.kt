package app.rift.messenger.hosting

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * Свои серверы — как «Свои серверы» ПК-клиента (src/main/hostedServers.ts):
 * хранилище серверов в JSON, папка под каждый сервер, генерация server.properties,
 * whitelist с offline-UUID и EULA.
 */

enum class RunStatus { STOPPED, INSTALLING, STARTING, RUNNING, STOPPING, ERROR }

const val RESERVED_PORT = 25565

val CORE_IDS = listOf(
    "vanilla", "paper", "purpur", "folia", "leaves", "leaf", "pufferfish", "fabric", "quilt",
    "spigot", "bukkit", "mohist", "sponge", "velocity", "waterfall", "bungeecord",
    "canvas", "arclight", "youer", "banner", "divinemc"
)

/** Ядра с плагинами Bukkit/Spigot — каталог плагинов показывается только для них. */
fun supportsPlugins(software: String): Boolean = software in setOf(
    "paper", "purpur", "folia", "leaves", "leaf", "pufferfish", "spigot", "bukkit",
    "canvas", "arclight", "youer", "banner", "divinemc"
)

/** Ядра с модами — папка mods и моды из каталога. */
fun supportsMods(software: String): Boolean = software in setOf(
    "fabric", "quilt", "mohist", "sponge", "arclight", "youer", "banner", "divinemc", "canvas"
)

val GAMEMODES = listOf("survival", "creative", "adventure", "spectator")
val DIFFICULTIES = listOf("peaceful", "easy", "normal", "hard")

/** Рантайм-состояние сервера: адреса, нагрузка, ошибки — как Runtime в ПК-клиенте. */
data class HostedRuntime(
    val status: RunStatus = RunStatus.STOPPED,
    val error: String = "",
    val publicHost: String = "",
    val publicPort: Int = 0,
    val relayError: String = "",
    val directHost: String = "",
    val directPort: Int = 0,
    val directError: String = "",
    val cpuPercent: Int = 0,
    val ramUsedMb: Int = 0
) {
    val addressText: String get() = if (publicHost.isNotBlank() && publicPort > 0) "$publicHost:$publicPort" else ""
}

/** Итоговый список игроков: кто в сети по логу + белый список. */
data class HostedPlayer(
    val name: String,
    val uuid: String,
    val online: Boolean,
    val op: Boolean,
    val banned: Boolean,
    val whitelisted: Boolean
)

/** Активные плагины и моды из папок сервера. */
data class HostedAddon(
    val name: String,
    val file: String,
    val enabled: Boolean,
    val size: Long,
    val kind: String // plugin | mod
)

data class HostedServer(
    val id: String,
    val name: String,
    val software: String,
    val gameVersion: String,
    val port: Int,
    val memoryMb: Int,
    val memoryMin: Int,
    val jvmArgs: String,
    val motd: String,
    val maxPlayers: Int,
    val gamemode: String,
    val difficulty: String,
    val viewDistance: Int,
    val simulationDistance: Int,
    val levelName: String,
    val onlineMode: Boolean,
    val pvp: Boolean,
    val whiteList: Boolean,
    val allowFlight: Boolean,
    val spawnMonsters: Boolean,
    val forceGamemode: Boolean,
    val commandBlocks: Boolean,
    val spawnProtection: Int,
    val publicRelay: Boolean,
    val eulaAccepted: Boolean,
    val whitelistNames: String,
    val hardcore: Boolean,
    val allowNether: Boolean,
    val generateStructures: Boolean,
    val levelSeed: String,
    val levelType: String,
    val spawnAnimals: Boolean,
    val spawnNpcs: Boolean,
    val enforceWhitelist: Boolean,
    val playerIdleTimeout: Int,
    val hideOnlinePlayers: Boolean,
    val enableStatus: Boolean,
    val createdAt: Long,
    val publicHost: String,
    val publicPort: Int,
    val publicSlug: String,
    val listingDesc: String,
    val listingVisible: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("software", software)
        .put("gameVersion", gameVersion)
        .put("port", port)
        .put("memoryMb", memoryMb)
        .put("memoryMin", memoryMin)
        .put("jvmArgs", jvmArgs)
        .put("motd", motd)
        .put("maxPlayers", maxPlayers)
        .put("gamemode", gamemode)
        .put("difficulty", difficulty)
        .put("viewDistance", viewDistance)
        .put("simulationDistance", simulationDistance)
        .put("levelName", levelName)
        .put("onlineMode", onlineMode)
        .put("pvp", pvp)
        .put("whiteList", whiteList)
        .put("allowFlight", allowFlight)
        .put("spawnMonsters", spawnMonsters)
        .put("forceGamemode", forceGamemode)
        .put("commandBlocks", commandBlocks)
        .put("spawnProtection", spawnProtection)
        .put("publicRelay", publicRelay)
        .put("eulaAccepted", eulaAccepted)
        .put("whitelistNames", whitelistNames)
        .put("hardcore", hardcore)
        .put("allowNether", allowNether)
        .put("generateStructures", generateStructures)
        .put("levelSeed", levelSeed)
        .put("levelType", levelType)
        .put("spawnAnimals", spawnAnimals)
        .put("spawnNpcs", spawnNpcs)
        .put("enforceWhitelist", enforceWhitelist)
        .put("playerIdleTimeout", playerIdleTimeout)
        .put("hideOnlinePlayers", hideOnlinePlayers)
        .put("enableStatus", enableStatus)
        .put("createdAt", createdAt)
        .put("publicHost", publicHost)
        .put("publicPort", publicPort)
        .put("publicSlug", publicSlug)
        .put("listingDesc", listingDesc)
        .put("listingVisible", listingVisible)

    companion object {
        private fun clamp(n: Long?, min: Int, max: Int, fallback: Int): Int {
            if (n == null) return fallback
            return n.toInt().coerceIn(min, max)
        }

        /** Приведение к допустимым значениям — дословный порт normalize() из ПК-клиента. */
        fun normalize(raw: JSONObject?, prev: HostedServer? = null): HostedServer {
            val base = prev ?: HostedServer(
                id = "", name = "Мой сервер", software = "paper", gameVersion = "1.21.4",
                port = 25566, memoryMb = 2048, memoryMin = 512, jvmArgs = "",
                motd = "Сервер Undefined Client", maxPlayers = 20, gamemode = "survival",
                difficulty = "normal", viewDistance = 10, simulationDistance = 10,
                levelName = "world", onlineMode = false, pvp = true, whiteList = false,
                allowFlight = false, spawnMonsters = true, forceGamemode = false,
                commandBlocks = false, spawnProtection = 16, publicRelay = true,
                eulaAccepted = false, whitelistNames = "", hardcore = false,
                allowNether = true, generateStructures = true, levelSeed = "",
                levelType = "minecraft:normal", spawnAnimals = true, spawnNpcs = true,
                enforceWhitelist = false, playerIdleTimeout = 0, hideOnlinePlayers = false,
                enableStatus = true, createdAt = System.currentTimeMillis(),
                publicHost = "", publicPort = 0, publicSlug = "",
                listingDesc = "", listingVisible = false
            )
            fun str(key: String, fallback: String, limit: Int = 500): String =
                raw?.optString(key, fallback)?.take(limit)?.trim().orEmpty().ifBlank { fallback }
            fun bool(key: String, fallback: Boolean): Boolean = raw?.optBoolean(key, fallback) ?: fallback
            val gamemode = str("gamemode", base.gamemode).let { if (it in GAMEMODES) it else "survival" }
            val difficulty = str("difficulty", base.difficulty).let { if (it in DIFFICULTIES) it else "normal" }
            val level = str("levelName", base.levelName).replace(Regex("[^\\w.-]+"), "").take(32)
            val software = str("software", base.software).let { if (it in CORE_IDS) it else "paper" }
            val port = clamp(raw?.optLong("port", base.port.toLong()), 1, 65535, base.port)
                .let { if (it == RESERVED_PORT) 25566 else it }
            return HostedServer(
                id = prev?.id ?: str("id", "", 64).ifBlank { "hs_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16) },
                name = str("name", base.name, 48).ifBlank { "Мой сервер" },
                software = software,
                gameVersion = str("gameVersion", base.gameVersion, 32),
                port = port,
                memoryMb = clamp(raw?.optLong("memoryMb", base.memoryMb.toLong()), 512, 32768, base.memoryMb),
                memoryMin = clamp(raw?.optLong("memoryMin", base.memoryMin.toLong()), 256, 32768, base.memoryMin),
                jvmArgs = str("jvmArgs", base.jvmArgs).replace(Regex("[\r\n]"), " "),
                motd = str("motd", base.motd, 59).replace(Regex("[\r\n=]"), " "),
                maxPlayers = clamp(raw?.optLong("maxPlayers", base.maxPlayers.toLong()), 1, 1000, base.maxPlayers),
                gamemode = gamemode,
                difficulty = difficulty,
                viewDistance = clamp(raw?.optLong("viewDistance", base.viewDistance.toLong()), 3, 32, base.viewDistance),
                simulationDistance = clamp(raw?.optLong("simulationDistance", base.simulationDistance.toLong()), 3, 32, base.simulationDistance),
                levelName = level.ifBlank { "world" },
                onlineMode = bool("onlineMode", base.onlineMode),
                pvp = bool("pvp", base.pvp),
                whiteList = bool("whiteList", base.whiteList),
                allowFlight = bool("allowFlight", base.allowFlight),
                spawnMonsters = bool("spawnMonsters", base.spawnMonsters),
                forceGamemode = bool("forceGamemode", base.forceGamemode),
                commandBlocks = bool("commandBlocks", base.commandBlocks),
                spawnProtection = clamp(raw?.optLong("spawnProtection", base.spawnProtection.toLong()), 0, 64, base.spawnProtection),
                publicRelay = bool("publicRelay", base.publicRelay),
                eulaAccepted = bool("eulaAccepted", base.eulaAccepted),
                whitelistNames = str("whitelistNames", base.whitelistNames, 4000),
                hardcore = bool("hardcore", base.hardcore),
                allowNether = bool("allowNether", base.allowNether),
                generateStructures = bool("generateStructures", base.generateStructures),
                levelSeed = str("levelSeed", base.levelSeed, 64).replace(Regex("[\r\n=]"), ""),
                levelType = str("levelType", base.levelType, 64).ifBlank { "minecraft:normal" },
                spawnAnimals = bool("spawnAnimals", base.spawnAnimals),
                spawnNpcs = bool("spawnNpcs", base.spawnNpcs),
                enforceWhitelist = bool("enforceWhitelist", base.enforceWhitelist),
                playerIdleTimeout = clamp(raw?.optLong("playerIdleTimeout", base.playerIdleTimeout.toLong()), 0, 1440, base.playerIdleTimeout),
                hideOnlinePlayers = bool("hideOnlinePlayers", base.hideOnlinePlayers),
                enableStatus = bool("enableStatus", base.enableStatus),
                createdAt = (prev?.createdAt ?: raw?.optLong("createdAt", System.currentTimeMillis())) ?: System.currentTimeMillis(),
                publicHost = str("publicHost", base.publicHost, 253).lowercase(),
                publicPort = clamp(raw?.optLong("publicPort", base.publicPort.toLong()), 0, 65535, base.publicPort),
                publicSlug = str("publicSlug", base.publicSlug, 63).lowercase(),
                listingDesc = str("listingDesc", base.listingDesc, 2000),
                listingVisible = bool("listingVisible", base.listingVisible)
            )
        }
    }
}

/** Хранилище servers.json + папки серверов, как rootDir()/storeFile() в ПК-клиенте. */
object HostingStore {
    lateinit var root: File
        private set

    fun init(context: Context) {
        root = File(context.filesDir, "hosted-servers").apply { mkdirs() }
    }

    fun storeFile(): File = File(root, "servers.json")

    fun serverDir(id: String): File = File(root, id).apply { mkdirs() }

    fun loadAll(): MutableList<HostedServer> {
        val raw = runCatching { JSONObject(storeFile().readText()) }.getOrNull()
        val list = raw?.optJSONArray("servers") ?: JSONArray()
        val out = ArrayList<HostedServer>()
        val used = HashSet<Int>(setOf(RESERVED_PORT))
        for (i in 0 until list.length()) {
            val row = HostedServer.normalize(list.optJSONObject(i))
            if (row.id.isBlank()) continue
            var port = row.port
            if (port != RESERVED_PORT && port !in used) {
                used.add(port)
            } else {
                port = 25566
                while (port in used) port += 1
                used.add(port)
            }
            out.add(row.copy(port = port))
        }
        return out
    }

    fun saveAll(list: List<HostedServer>) {
        root.mkdirs()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        storeFile().writeText(JSONObject().put("servers", arr).toString(2))
    }

    /** server.jar больше 500 КБ — ядро скачано, как coreReady() в ПК-клиенте. */
    fun coreReady(id: String): Boolean {
        val jar = File(serverDir(id), "server.jar")
        return try { jar.length() > 500_000 } catch (_: Exception) { false }
    }

    /** Java под версию игры, как javaMajorFor(). */
    fun javaMajorFor(version: String): Int {
        val parts = version.split(".").map { it.toIntOrNull() ?: return 21 }
        if (parts.firstOrNull() ?: 1 > 1) return 25
        val minor = parts.getOrNull(1) ?: 0
        val patch = parts.getOrNull(2) ?: 0
        return when {
            minor >= 21 || (minor == 20 && patch >= 5) -> 21
            minor >= 18 -> 17
            minor >= 17 -> 16
            else -> 8
        }
    }

    /** offline-UUID для whitelist.json, как offlineUuid() (MD5 от OfflinePlayer:ник). */
    fun offlineUuid(name: String): String {
        val md5 = java.security.MessageDigest.getInstance("MD5")
            .digest("OfflinePlayer:$name".toByteArray(Charsets.UTF_8))
        md5[6] = ((md5[6].toInt() and 0x0f) or 0x30).toByte()
        md5[8] = ((md5[8].toInt() and 0x3f) or 0x80).toByte()
        val hex = md5.joinToString("") { "%02x".format(it) }
        return "${hex.slice(0..7)}-${hex.slice(8..11)}-${hex.slice(12..15)}-${hex.slice(16..19)}-${hex.slice(20..31)}"
    }

    /** Полный server.properties с сохранением пользовательских строк — как writeProperties(). */
    fun writeProperties(server: HostedServer) {
        val patch = linkedMapOf(
            "server-port" to server.port.toString(),
            "motd" to server.motd,
            "max-players" to server.maxPlayers.toString(),
            "gamemode" to server.gamemode,
            "difficulty" to server.difficulty,
            "view-distance" to server.viewDistance.toString(),
            "simulation-distance" to server.simulationDistance.toString(),
            "level-name" to server.levelName,
            "online-mode" to server.onlineMode.toString(),
            "pvp" to server.pvp.toString(),
            "white-list" to server.whiteList.toString(),
            "allow-flight" to server.allowFlight.toString(),
            "spawn-monsters" to server.spawnMonsters.toString(),
            "force-gamemode" to server.forceGamemode.toString(),
            "enable-command-block" to server.commandBlocks.toString(),
            "spawn-protection" to server.spawnProtection.toString(),
            "hardcore" to server.hardcore.toString(),
            "allow-nether" to server.allowNether.toString(),
            "generate-structures" to server.generateStructures.toString(),
            "level-seed" to server.levelSeed,
            "level-type" to server.levelType,
            "spawn-animals" to server.spawnAnimals.toString(),
            "spawn-npcs" to server.spawnNpcs.toString(),
            "enforce-whitelist" to server.enforceWhitelist.toString(),
            "player-idle-timeout" to server.playerIdleTimeout.toString(),
            "hide-online-players" to server.hideOnlinePlayers.toString(),
            "enable-status" to server.enableStatus.toString(),
            "enable-query" to "false"
        )
        val file = File(serverDir(server.id), "server.properties")
        val text = runCatching { file.readText() }.getOrDefault("")
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        text.lines().forEach { line ->
            val m = Regex("^([^#=\\s][^=]*)=(.*)$").find(line) ?: run { out += line; return@forEach }
            val key = m.groupValues[1].trim()
            val value = patch[key] ?: run { out += line; return@forEach }
            seen.add(key)
            out.add("$key=$value")
        }
        patch.forEach { (key, value) -> if (key !in seen) out.add("$key=$value") }
        file.writeText(out.joinToString("\n") + "\n")
    }

    /** whitelist.json с offline-UUID — как writeWhitelist(). */
    fun writeWhitelist(server: HostedServer) {
        val names = server.whitelistNames.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.take(200)
        val rows = JSONArray()
        names.forEach { rows.put(JSONObject().put("uuid", offlineUuid(it)).put("name", it)) }
        File(serverDir(server.id), "whitelist.json").writeText(rows.toString(2))
    }
}
