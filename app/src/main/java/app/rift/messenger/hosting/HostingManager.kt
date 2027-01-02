package app.rift.messenger.hosting

import android.content.Context
import android.net.Uri
import android.os.Build
import app.rift.messenger.security.TokenVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/*
 * Фасад «Своих серверов» на телефоне — порт src/main/hostedServers.ts:
 * жизненный цикл (установка ядра, старт, стоп, перезапуск), консоль, игроки
 * (парсинг лога + команды), плагины и моды (папки plugins/mods), файлы,
 * публичный адрес через реле и замер нагрузки java-процесса.
 */

class HostingManager private constructor(private val context: Context) {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)

    private val _servers = MutableStateFlow<List<HostedServer>>(emptyList())
    val servers: StateFlow<List<HostedServer>> = _servers.asStateFlow()

    private val _runtimes = MutableStateFlow<Map<String, HostedRuntime>>(emptyMap())
    val runtimes: StateFlow<Map<String, HostedRuntime>> = _runtimes.asStateFlow()

    private val _logs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val logs: StateFlow<Map<String, List<String>>> = _logs.asStateFlow()

    private val _players = MutableStateFlow<Map<String, List<HostedPlayer>>>(emptyMap())
    val players: StateFlow<Map<String, List<HostedPlayer>>> = _players.asStateFlow()

    private val processes = HashMap<String, Process>()
    private val controls = HashMap<String, RelayTunnel.Control>()
    private val readers = HashMap<String, Thread>()
    private val cpuPrev = HashMap<Int, Pair<Long, Long>>() // pid -> (at, cpuTicks)
    private val onlineNow = HashMap<String, MutableSet<String>>()
    private val knownUuids = HashMap<String, MutableMap<String, String>>()

    var lastError: String? = null
        private set

    /** Ник текущего аккаунта: в списке сохранённых он идёт первым. */
    private fun currentNickname(): String? = runCatching {
        TokenVault(context).accounts().firstOrNull()?.name?.takeIf { it.isNotBlank() }
    }.getOrNull()

    companion object {
        @Volatile private var instance: HostingManager? = null
        fun get(context: Context): HostingManager =
            instance ?: synchronized(this) {
                instance ?: HostingManager(context.applicationContext).also {
                    instance = it
                    HostingStore.init(it.context)
                    HostingPrefs.init(it.context)
                    it.reload()
                }
            }
    }

    /** Опрос /proc/<pid>/stat — на Android так же живо, как sampleUsageLinux() в ПК-клиенте. */
    private val usageScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    fun reload() {
        _servers.value = HostingStore.loadAll()
        val kept = _servers.value.map { it.id }.toSet()
        _runtimes.value = _runtimes.value.filterKeys { it in kept }
        _logs.value = _logs.value.filterKeys { it in kept }
    }

    fun runtime(id: String): HostedRuntime = _runtimes.value[id] ?: HostedRuntime()

    private fun patchRuntime(id: String, patch: HostedRuntime.() -> HostedRuntime) {
        val next = _runtimes.value.toMutableMap()
        next[id] = patch(next[id] ?: HostedRuntime())
        _runtimes.value = next
    }

    fun pushLog(id: String, line: String) {
        val list = _logs.value.toMutableMap()
        val rows = (list[id] ?: emptyList()).toMutableList()
        rows.add(line)
        if (rows.size > 800) rows.removeAll(rows.subList(0, rows.size - 800))
        list[id] = rows
        _logs.value = list
    }

    fun serverLog(id: String): List<String> = _logs.value[id].orEmpty()

    // ===== CRUD =====

    fun create(name: String, software: String, gameVersion: String): HostedServer {
        val list = HostingStore.loadAll()
        val used = list.map { it.port }.toSet() + RESERVED_PORT
        var port = 25566
        while (port in used) port += 1
        val fresh = HostedServer.normalize(
            JSONObject()
                .put("id", "hs_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16))
                .put("name", name.ifBlank { "Мой сервер" })
                .put("software", software)
                .put("gameVersion", gameVersion)
                .put("port", port)
                .put("memoryMb", 1024)
                .put("memoryMin", 512)
        )
        list.add(fresh)
        HostingStore.saveAll(list)
        reload()
        File(HostingStore.serverDir(fresh.id), "plugins").mkdirs()
        File(HostingStore.serverDir(fresh.id), "mods").mkdirs()
        return fresh
    }

    fun update(server: HostedServer) {
        val list = HostingStore.loadAll()
        val index = list.indexOfFirst { it.id == server.id }
        if (index < 0) return
        list[index] = server
        HostingStore.saveAll(list)
        reload()
    }

    fun delete(id: String) {
        if (processes.containsKey(id)) stop(id)
        scope.launch {
            RelayTunnel.releaseAddress(id)
            RelayTunnel.deleteSession(id)
        }
        val list = HostingStore.loadAll().filterNot { it.id == id }
        HostingStore.saveAll(list)
        reload()
        File(HostingStore.root, id).deleteRecursively()
    }

    // ===== Ядро =====

    fun coreFile(id: String): File = File(HostingStore.serverDir(id), "server.jar")

    /** Установка или переустановка ядра — как installCore(). */
    suspend fun installCore(server: HostedServer) = withContext(Dispatchers.IO) {
        patchRuntime(server.id) { copy(status = RunStatus.INSTALLING, error = "") }
        pushLog(server.id, "Скачиваю ${server.software} ${server.gameVersion}…")
        try {
            val url = ServerSources.resolveJarUrl(server)
            val part = File(HostingStore.serverDir(server.id), "server.jar.part")
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Undefined-Client").build()
            client.newCall(req).execute().use { res ->
                require(res.isSuccessful) { "HTTP ${res.code}" }
                val body = res.body ?: error("Пустой ответ")
                val total = body.contentLength()
                var done = 0L
                var lastLog = 0L
                fun mb(v: Long) = "%.1f МБ".format(v / 1048576.0)
                body.byteStream().use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            out.write(buf, 0, read)
                            done += read
                            val now = System.currentTimeMillis()
                            if (total > 0 && now - lastLog > 1500) {
                                lastLog = now
                                pushLog(server.id, "Скачано ${mb(done)} из ${mb(total)}")
                            }
                        }
                    }
                }
            }
            require(part.length() > 500_000) { "Файл ядра скачался неполностью" }
            val dest = coreFile(server.id)
            dest.delete()
            part.renameTo(dest)
            pushLog(server.id, "Ядро готово.")
            patchRuntime(server.id) { copy(status = RunStatus.STOPPED, error = "") }
        } catch (e: Exception) {
            File(HostingStore.serverDir(server.id), "server.jar.part").delete()
            pushLog(server.id, e.message ?: "Ошибка скачивания")
            patchRuntime(server.id) { copy(status = RunStatus.ERROR, error = e.message ?: "Ошибка скачивания") }
            throw e
        }
    }

    // ===== Старт / стоп =====

    fun start(id: String) {
        if (processes.containsKey(id)) return
        val other = processes.keys.firstOrNull()
        if (other != null && other != id) {
            patchRuntime(id) { copy(error = "Уже запущен другой свой сервер. Остановите его.") }
            return
        }
        val server = _servers.value.firstOrNull { it.id == id } ?: return
        if (server.port == RESERVED_PORT) {
            patchRuntime(id) { copy(error = "Порт 25565 зарезервирован и недоступен") }
            return
        }
        if (!server.eulaAccepted) {
            patchRuntime(id) { copy(error = "Примите EULA Mojang в настройках сервера") }
            return
        }
        scope.launch {
            patchRuntime(id) { copy(status = RunStatus.STARTING, error = "", relayError = "") }
            try {
                HostingStore.serverDir(id).let {
                    File(it, "plugins").mkdirs()
                    File(it, "mods").mkdirs()
                }
                if (!HostingStore.coreReady(id)) installCore(server)
                HostingStore.writeProperties(server)
                HostingStore.writeWhitelist(server)
                File(HostingStore.serverDir(id), "eula.txt").writeText("eula=true\n")

                val java = JavaRuntime.resolveJava(context, server.gameVersion)
                    ?: JavaRuntime.installRuntime(context, HostingStore.javaMajorFor(server.gameVersion),
                        onLog = { pushLog(id, it) })
                if (!java.canExecute()) java.setExecutable(true, false)
                pushLog(id, "Запуск: ${java.absolutePath}")

                val userArgs = server.jvmArgs.split(Regex("\\s+")).filter { it.isNotBlank() && !it.startsWith("-Xms") && !it.startsWith("-Xmx") }
                val args = mutableListOf(
                    java.absolutePath,
                    "-Xms${minOf(server.memoryMin, server.memoryMb)}M",
                    "-Xmx${server.memoryMb}M"
                )
                args.addAll(userArgs)
                args.add("-Dfile.encoding=UTF-8")
                args.add("-Djava.awt.headless=true")
                args.add("-jar")
                args.add("server.jar")
                args.add("--nogui")

                val builder = ProcessBuilder(args).directory(HostingStore.serverDir(id)).redirectErrorStream(true)
                builder.environment().putAll(JavaRuntime.javaEnv(java))
                val process = builder.start()
                processes[id] = process
                startUsageWatch()
                readProcessOutput(id, process)
                openRelay(server)
                onlineNow[id] = mutableSetOf()
                startPlayersWatch(id)
            } catch (e: Exception) {
                val message = e.message ?: e.toString()
                pushLog(id, message)
                patchRuntime(id) { copy(status = RunStatus.ERROR, error = message) }
            }
        }
    }

    fun stop(id: String) {
        val process = processes[id] ?: run {
            patchRuntime(id) { copy(status = RunStatus.STOPPED, publicHost = "", publicPort = 0) }
            controls.remove(id)?.close()
            return
        }
        patchRuntime(id) { copy(status = RunStatus.STOPPING) }
        pushLog(id, "Остановка…")
        runCatching { process.outputStream.write("stop\n".toByteArray()); process.outputStream.flush() }
        scope.launch {
            val exited = withContext(Dispatchers.IO) {
                var waited = 0
                while (waited < 12_000 && process.isAlive) {
                    delay(300)
                    waited += 300
                }
                !process.isAlive
            }
            if (!exited) runCatching { process.destroy() }
            finishStop(id)
        }
    }

    fun restart(id: String) {
        if (processes.containsKey(id)) {
            stop(id)
            scope.launch {
                var waited = 0
                while (waited < 15_000 && processes.containsKey(id)) { delay(300); waited += 300 }
                if (!processes.containsKey(id)) start(id)
            }
        } else start(id)
    }

    private fun finishStop(id: String) {
        processes.remove(id)
        readers.remove(id)
        controls.remove(id)?.close()
        patchRuntime(id) { copy(status = RunStatus.STOPPED, publicHost = "", publicPort = 0, cpuPercent = 0, ramUsedMb = 0) }
        onlineNow.remove(id)
        _players.value = _players.value - id
        startUsageWatch()
    }

    private fun readProcessOutput(id: String, process: Process) {
        val thread = Thread {
            try {
                val reader = process.inputStream.bufferedReader()
                while (process.isAlive || reader.ready()) {
                    val line = reader.readLine() ?: break
                    pushLog(id, line)
                    parsePlayerLines(id, line)
                }
            } catch (ignored: Exception) {
            }
            if (processes[id] === process) {
                val code = runCatching { process.exitValue() }.getOrDefault(-1)
                pushLog(id, "Процесс завершился (код $code)")
                finishStop(id)
            }
        }
        readers[id] = thread
        thread.isDaemon = true
        thread.start()
    }

    /** Команда в консоль — как hosted-servers:command. */
    fun sendCommand(id: String, command: String) {
        val process = processes[id] ?: return
        runCatching {
            process.outputStream.write((command.trim() + "\n").toByteArray())
            process.outputStream.flush()
            pushLog(id, "> ${command.trim()}")
        }.onFailure {
            pushLog(id, "Консоль недоступна: ${it.message}")
        }
    }

    // ===== Игроки =====

    private fun parsePlayerLines(id: String, line: String) {
        val trimmed = line.trim()
        Regex("^UUID of player ([A-Za-z0-9_]{1,16}) is ([0-9a-fA-F-]{32,36})\\b").find(trimmed)?.let { m ->
            knownUuids.getOrPut(id) { mutableMapOf() }[m.groupValues[1]] = m.groupValues[2]
            return
        }
        Regex("^([A-Za-z0-9_]{1,16}) (?:joined the game|присоединился к игре|зашёл в игру|зашел в игру)\\b").find(trimmed)?.let { m ->
            onlineNow.getOrPut(id) { mutableSetOf() }.add(m.groupValues[1])
            rebuildPlayers(id)
            return
        }
        Regex("^([A-Za-z0-9_]{1,16}) (?:left the game|lost connection|вышел из игры|покинул игру|потерял соединение)\\b").find(trimmed)?.let { m ->
            onlineNow.getOrPut(id) { mutableSetOf() }.remove(m.groupValues[1])
            rebuildPlayers(id)
            return
        }
    }

    private fun startPlayersWatch(id: String) {
        scope.launch {
            while (processes.containsKey(id) && isActive) {
                rebuildPlayers(id)
                delay(15_000)
            }
        }
    }

    /** Список игроков: онлайн по логу, банов/опов — по файлам сервера. */
    private fun rebuildPlayers(id: String) {
        val server = _servers.value.firstOrNull { it.id == id } ?: return
        val dir = HostingStore.serverDir(id)
        val ops = runCatching {
            File(dir, "ops.json").let { f -> if (f.isFile) org.json.JSONArray(f.readText()) else org.json.JSONArray() }
        }.getOrDefault(org.json.JSONArray())
        val bans = runCatching {
            File(dir, "banned-players.json").let { f -> if (f.isFile) org.json.JSONArray(f.readText()) else org.json.JSONArray() }
        }.getOrDefault(org.json.JSONArray())
        val whitelist = runCatching {
            File(dir, "whitelist.json").let { f -> if (f.isFile) org.json.JSONArray(f.readText()) else org.json.JSONArray() }
        }.getOrDefault(org.json.JSONArray())

        fun names(arr: org.json.JSONArray): Set<String> {
            val out = HashSet<String>()
            for (i in 0 until arr.length()) out.add(arr.optJSONObject(i)?.optString("name").orEmpty())
            return out.filter { it.isNotBlank() }.toSet()
        }
        val opNames = names(ops)
        val banNames = names(bans)
        val wlNames = names(whitelist)
        val uuids = knownUuids[id].orEmpty()

        val online = onlineNow[id].orEmpty().toSet()
        val all = LinkedHashSet<String>()
        all.addAll(online)
        all.addAll(wlNames)
        all.addAll(opNames)

        val rows = all.map { name ->
            HostedPlayer(
                name = name,
                uuid = uuids[name] ?: HostingStore.offlineUuid(name),
                online = name in online,
                op = name in opNames,
                banned = name in banNames,
                whitelisted = wlNames.isEmpty() || name in wlNames
            )
        }.sortedWith(compareByDescending<HostedPlayer> { it.online }.thenBy { it.name.lowercase() })
        _players.value = _players.value + (id to rows)
    }

    fun whitelistCommand(server: HostedServer, player: HostedPlayer, add: Boolean) {
        val cmd = (if (add) "whitelist add " else "whitelist remove ") + player.name
        sendCommand(server.id, cmd)
        val names = server.whitelistNames.split(Regex("[\\s,;]+")).filter { it.isNotBlank() }.toMutableSet()
        if (add) names.add(player.name) else names.remove(player.name)
        update(server.copy(whitelistNames = names.joinToString(" ")))
        val fresh = _servers.value.firstOrNull { it.id == server.id } ?: return
        HostingStore.writeWhitelist(fresh)
    }

    // ===== Плагины и моды =====

    fun listAddons(server: HostedServer): List<HostedAddon> {
        val rows = ArrayList<HostedAddon>()
        fun collect(folder: String, kind: String) {
            val dir = File(HostingStore.serverDir(server.id), folder)
            dir.listFiles()?.filter { it.isFile }?.forEach { f ->
                if (!f.name.endsWith(".jar") && !f.name.endsWith(".jar.disabled")) return@forEach
                rows.add(HostedAddon(f.name.removeSuffix(".disabled"), f.name, !f.name.endsWith(".disabled"), f.length(), kind))
            }
        }
        if (supportsPlugins(server.software)) collect("plugins", "plugin")
        if (supportsMods(server.software)) collect("mods", "mod")
        return rows.sortedBy { it.name.lowercase() }
    }

    fun toggleAddon(server: HostedServer, file: String, enabled: Boolean): Boolean {
        val f = File(HostingStore.serverDir(server.id), file)
        if (!f.isFile) return false
        val target = if (enabled) {
            val to = File(f.parentFile, f.name.removeSuffix(".disabled"))
            if (to.exists()) false else { f.renameTo(to); true }
        } else {
            val to = File(f.parentFile, f.name + ".disabled")
            if (to.exists()) false else { f.renameTo(to); true }
        }
        return target
    }

    fun removeAddon(server: HostedServer, file: String): Boolean =
        File(HostingStore.serverDir(server.id), file).delete()

    /** Установка из каталога или по ссылке: jar кладётся в plugins/mods — как install-url(). */
    suspend fun installAddon(server: HostedServer, kind: String, url: String, filename: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(url.startsWith("http")) { "Некорректная ссылка" }
                var name = filename.substringAfterLast('/').substringBefore('?')
                    .replace(Regex("[^\\w.-]+"), "_").trim('_')
                if (!name.endsWith(".jar")) name += ".jar"
                val dir = File(HostingStore.serverDir(server.id), if (kind == "mod") "mods" else "plugins").apply { mkdirs() }
                val dest = File(dir, name)
                require(!dest.exists()) { "Такой файл уже есть в папке" }
                val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Undefined-Client").build()
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                client.newCall(req).execute().use { res ->
                    require(res.isSuccessful) { "HTTP ${res.code}" }
                    val body = res.body ?: error("Пустой ответ")
                    FileOutputStream(dest).use { out -> body.byteStream().copyTo(out) }
                }
                require(dest.length() > 10_000) { "Файл скачался неполностью" }
                dest.name
            }
        }

    /** Импорт jar из файла на устройстве. */
    suspend fun importAddon(server: HostedServer, kind: String, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            var name = "addon.jar"
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val col = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (col >= 0 && c.moveToFirst()) name = c.getString(col) ?: name
            }
            name = name.substringAfterLast('/').replace(Regex("[^\\w.-]+"), "_").ifBlank { "addon.jar" }
            val dir = File(HostingStore.serverDir(server.id), if (kind == "mod") "mods" else "plugins").apply { mkdirs() }
            val dest = File(dir, name)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: error("Не удалось прочитать файл")
            dest.name
        }
    }

    // ===== Файлы =====

    /** Просмотр папок сервера — port listEntries + searchFiles. */
    data class FileEntry(val name: String, val dir: Boolean, val size: Long, val modified: Long)

    fun listFiles(server: HostedServer, rel: String): Result<List<FileEntry>> {
        val dir = HostingStore.serverDir(server.id)
        val target = File(dir, rel.trim('/')).canonicalFile
        if (!target.path.startsWith(dir.canonicalPath)) return Result.failure(IllegalStateException("Путь вне папки сервера"))
        if (!target.exists() || !target.isDirectory) return Result.failure(IllegalStateException("Папка не найдена"))
        val rows = target.listFiles()?.map {
            FileEntry(it.name, it.isDirectory, it.length(), it.lastModified())
        }.orEmpty()
        return Result.success(rows.sortedWith(compareByDescending<FileEntry> { it.dir }.thenBy { it.name.lowercase() }))
    }

    fun resolveFile(server: HostedServer, rel: String): File? {
        val dir = HostingStore.serverDir(server.id)
        val target = File(dir, rel.trim('/')).canonicalFile
        return if (target.path.startsWith(dir.canonicalPath)) target else null
    }

    fun readFile(server: HostedServer, rel: String): Result<String> {
        val file = resolveFile(server, rel) ?: return Result.failure(IllegalStateException("Путь вне папки сервера"))
        if (!file.isFile) return Result.failure(IllegalStateException("Это не файл"))
        if (file.length() > 2_000_000) return Result.failure(IllegalStateException("Файл больше 2 МБ — открывайте на ПК"))
        return runCatching { file.readText() }
    }

    fun writeFile(server: HostedServer, rel: String, text: String): Result<Unit> {
        val file = resolveFile(server, rel) ?: return Result.failure(IllegalStateException("Путь вне папки сервера"))
        return runCatching { file.writeText(text) }
    }

    fun deleteFile(server: HostedServer, rel: String): Result<Unit> {
        val file = resolveFile(server, rel) ?: return Result.failure(IllegalStateException("Путь вне папки сервера"))
        return runCatching {
            require(file.delete() || file.isDirectory && file.deleteRecursively()) { "Не удалось удалить" }
        }
    }

    suspend fun importFile(server: HostedServer, relDir: String, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = resolveFile(server, relDir) ?: error("Папка не найдена")
            var name = "file.bin"
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val col = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (col >= 0 && c.moveToFirst()) name = c.getString(col) ?: name
            }
            val dest = File(dir, name.substringAfterLast('/'))
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: error("Не удалось прочитать файл")
            dest.name
        }
    }

    // ===== Публичный адрес =====

    private suspend fun ensurePublicAddress(server: HostedServer): HostedServer {
        val host = server.publicHost.trim().lowercase()
        val onEu = host == "eu.uprojects.site" || host.endsWith(".eu.uprojects.site")
        if (server.publicHost.isNotBlank() && server.publicPort > 0 && !onEu) return server
        val nickname = currentNickname() ?: server.name
        val reserved = RelayTunnel.reserveAddress(server.id, nickname).getOrNull() ?: run {
            pushLog(server.id, "Постоянный адрес не выдан: войдите в аккаунт MC-Messenger.")
            patchRuntime(server.id) { copy(relayError = "Постоянный адрес не выдан: войдите в аккаунт") }
            return server
        }
        if (onEu) RelayTunnel.releaseAddress(server.id)
        val fresh = server.copy(publicHost = reserved.publicHost, publicPort = reserved.publicPort, publicSlug = reserved.publicSlug)
        update(fresh)
        return fresh
    }

    private fun openRelay(server: HostedServer) {
        if (!server.publicRelay) return
        scope.launch {
            try {
                val ready = ensurePublicAddress(server)
                if (ready.publicHost.isBlank() || ready.publicPort <= 0) return@launch
                val created = RelayTunnel.createSession(ready.port, ready.id).getOrElse { e ->
                    val message = if (e.message == "no_messenger_session") "Публичный адрес не выдан: войдите в аккаунт MC-Messenger."
                    else "Реле не поднялось: ${e.message ?: "ошибка"}"
                    pushLog(ready.id, message)
                    patchRuntime(ready.id) { copy(relayError = message) }
                    return@launch
                }
                controls.remove(ready.id)?.close()
                val control = RelayTunnel.Control(
                    created,
                    onLog = { pushLog(ready.id, it) },
                    onDropped = {
                        if (processes.containsKey(ready.id)) openRelay(_servers.value.firstOrNull { it.id == ready.id } ?: ready)
                    }
                )
                controls[ready.id] = control
                control.start()
                patchRuntime(ready.id) { copy(publicHost = created.publicHost, publicPort = created.publicPort, relayError = "") }
                pushLog(ready.id, "Адрес для захода: ${created.publicHost}:${created.publicPort}")
            } catch (e: Exception) {
                pushLog(server.id, "Реле не поднялось: ${e.message ?: "ошибка"}")
            }
        }
    }

    // ===== Нагрузка =====

    private fun startUsageWatch() {
        usageScope.launch {
            while (isActive) {
                val live = processes.entries.toList()
                if (live.isEmpty()) return@launch
                for ((id, process) in live) {
                    val pid = pidOf(id, process) ?: continue
                    val ticks = readCpuTicks(pid)
                    val rssKb = readRssKb(pid)
                    if (ticks == null || rssKb == null) continue
                    val now = System.currentTimeMillis()
                    val prev = cpuPrev[pid]
                    var cpu = 0
                    if (prev != null && ticks >= prev.second) {
                        val dt = (now - prev.first) / 1000.0
                        if (dt > 0.2) {
                            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                            cpu = (((ticks - prev.second) / 100.0) / dt / cores * 100).coerceIn(0.0, 100.0).toInt()
                        }
                    }
                    cpuPrev[pid] = now to ticks
                    patchRuntime(id) { copy(cpuPercent = cpu, ramUsedMb = (rssKb / 1024).toInt()) }
                }
                delay(1000)
            }
        }
    }

    /**
     * PID java-процесса: ищем в /proc процесс, чей cmdline содержит server.jar, а cwd —
     * папка этого сервера. Надёжнее отражения на скрытые поля java.lang.ProcessImpl.
     */
    private val pidCache = HashMap<String, Int>()
    private fun pidOf(id: String, process: Process): Int? {
        pidCache[id]?.let { pid -> if (File("/proc/$pid").isDirectory) return pid else pidCache.remove(id) }
        val dir = HostingStore.serverDir(id).canonicalPath
        val procs = File("/proc").listFiles()?.filter { it.name.all { ch -> ch.isDigit() } } ?: return null
        for (p in procs) {
            val cmdline = runCatching { File(p, "cmdline").readText() }.getOrDefault("") ?: continue
            if (!cmdline.contains("server.jar")) continue
            val cwd = runCatching { File(p, "cwd").canonicalPath }.getOrDefault("") ?: continue
            if (cwd == dir) {
                val pid = p.name.toIntOrNull() ?: continue
                pidCache[id] = pid
                return pid
            }
        }
        return null
    }

    private fun readCpuTicks(pid: Int): Long? = runCatching {
        val stat = File("/proc/$pid/stat").readText()
        val end = stat.lastIndexOf(')')
        val parts = stat.substring(end + 2).trim().split(Regex("\\s+"))
        parts.getOrNull(11)?.toLong()?.plus(parts.getOrNull(12)?.toLong() ?: 0L)
    }.getOrNull()

    private fun readRssKb(pid: Int): Long? = runCatching {
        val status = File("/proc/$pid/status").readText()
        Regex("VmRSS:\\s+(\\d+)").find(status)?.groupValues?.get(1)?.toLongOrNull()
    }.getOrNull()

    // ===== Устройство =====

    data class DeviceStats(val totalRamMb: Long, val freeRamMb: Long, val cpuCount: Int, val abi: String)

    fun deviceStats(): DeviceStats {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mem = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        return DeviceStats(mem.totalMem / 1048576, mem.availMem / 1048576, Runtime.getRuntime().availableProcessors(), Build.SUPPORTED_ABIS.firstOrNull() ?: "")
    }
}
