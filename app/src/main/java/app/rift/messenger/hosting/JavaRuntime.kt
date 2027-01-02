package app.rift.messenger.hosting

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/*
 * Java-среда для сервера на телефоне, как ensureJava() в ПК-клиенте, но под Android:
 * официальные сборки OpenJDK для aarch64 — пакеты Termux (bionic, .deb внутри ar-архива,
 * внутри tar.xz) и релизы PojavLauncher (.tar.xz). Android запрещает exec из данных
 * приложения на targetSdk >= 29, поэтому приложение собрано с targetSdk 28 — так же,
 * как Termux и Pojav. Путь к java хранится в настройках, распаковка идёт в tools/javaNN.
 */

object JavaRuntime {
    private const val TERMUX_DIST = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-%s/Packages"

    /** Поиск уже установленных сред: tools/javaNN/bin/java, как managedJavas(). */
    fun managedJavas(context: Context): List<Pair<Int, File>> {
        val tools = File(HostingStore.root, "tools")
        val found = ArrayList<Pair<Int, File>>()
        tools.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val major = Regex("^java(\\d+)$").find(dir.name)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            val exe = File(dir, "bin/java")
            if (exe.isFile) found.add(major to exe)
        }
        return found.sortedByDescending { it.first }
    }

    /** Прямой путь из настроек (пользователь может указать свою распакованную среду). */
    fun customJava(): File? {
        val p = HostingPrefs.customJavaPath
        if (p.isBlank()) return null
        val f = File(p)
        return if (f.isFile && f.canExecute()) f else null
    }

    /** Подходящая java под версию игры: пользовательская, потом управляемые. */
    fun resolveJava(context: Context, gameVersion: String): File? {
        customJava()?.let { return it }
        val need = HostingStore.javaMajorFor(gameVersion)
        val candidates = managedJavas(context)
        candidates.firstOrNull { it.first >= need }?.let { return it.second }
        return candidates.firstOrNull()?.second
    }

    /** Окружение для запуска скачанной java: JAVA_HOME и LD_LIBRARY_PATH на lib jvm. */
    fun javaEnv(javaExe: File): MutableMap<String, String> {
        val home = javaExe.parentFile?.parentFile ?: javaExe
        val env = System.getenv().toMutableMap()
        env["JAVA_HOME"] = home.absolutePath
        val lib = File(home, "lib")
        env["LD_LIBRARY_PATH"] = listOf(
            lib.absolutePath,
            File(lib, "jli").absolutePath,
            File(lib, "server").absolutePath,
            File(home, "lib/jvm").absolutePath
        ).joinToString(":") + ":" + (env["LD_LIBRARY_PATH"] ?: "")
        env["PATH"] = File(home, "bin").absolutePath + ":" + (env["PATH"] ?: "")
        env["HOME"] = home.absolutePath
        return env
    }

    /**
     * Скачать и распаковать OpenJDK под архитектуру устройства.
     * Источники: пакеты Termux (main, openjdk-21/openjdk-17) и релизы PojavLauncher.
     * onProgress получает долю 0..1 и человеческий статус.
     */
    suspend fun installRuntime(
        context: Context,
        major: Int,
        onLog: (String) -> Unit = {},
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "aarch64"
        val arch = when {
            abi.contains("arm64") || abi.contains("aarch64") -> "aarch64"
            abi.contains("armv7") || abi.contains("armeabi") -> "arm"
            abi.contains("x86_64") -> "x86_64"
            else -> "x86_64"
        }
        val termuxArch = when (arch) {
            "aarch64" -> "aarch64"
            "arm" -> "arm"
            "x86_64" -> "x86_64"
            else -> "i686"
        }
        val tools = File(HostingStore.root, "tools").apply { mkdirs() }
        val dest = File(tools, "java$major")
        dest.mkdirs()

        // 1) Termux: у стабильного репозитория есть индекс Packages с точным именем пакета.
        val errors = ArrayList<String>()
        val candidates = ArrayList<Pair<String, String>>() // url to kind
        runCatching {
            onLog("Ищу OpenJDK $major в репозитории Termux ($termuxArch)…")
            val index = downloadText(String.format(TERMUX_DIST, termuxArch))
            if (index.isNotBlank()) {
                val block = index.split("\n\n").firstOrNull { chunk ->
                    chunk.contains("Package: openjdk-$major")
                }
                val filename = block?.split("\n")?.firstOrNull { it.startsWith("Filename: ") }?.removePrefix("Filename: ")?.trim()
                if (!filename.isNullOrBlank()) {
                    candidates.add("https://packages.termux.dev/apt/termux-main/$filename" to "deb")
                }
            }
        }.onFailure { errors.add("Termux index: ${it.message}") }

        // 2) PojavLauncher релизы: tar.xz со сборкой под ARM.
        if (arch == "aarch64" || arch == "arm") {
            when (major) {
                17 -> candidates.add("https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch/releases/download/jre17-ca01427/jre17-arm64-20220817-release.tar.xz" to "tarxz")
            }
        }

        var lastError = errors.joinToString("; ").ifBlank { "Источник недоступен" }
        for ((url, kind) in candidates) {
            try {
                onLog("Скачиваю OpenJDK $major ($kind)…")
                val archive = downloadFile(url, File(context.cacheDir, "rift-java-$major.bin"), onProgress)
                onLog("Распаковываю…")
                when (kind) {
                    "deb" -> extractDeb(archive, dest)
                    "tarxz" -> extractTarXz(archive, dest)
                    else -> extractZip(archive, dest)
                }
                archive.delete()
                val exe = findJavaExecutable(dest)
                require(exe != null) { "В архиве не нашёлся bin/java" }
                exe.setExecutable(true, false)
                // Часть сборок кладёт java в lib/jvm/bin — выравниваем каталог, чтобы bin/java был на месте.
                if (!File(dest, "bin/java").isFile) {
                    findJavaExecutable(dest)?.let { found ->
                        val bin = File(dest, "bin").apply { mkdirs() }
                        found.copyTo(File(bin, "java"), overwrite = true)
                        File(bin, "java").setExecutable(true, false)
                    }
                }
                onLog("Java $major установлена: ${exe.absolutePath}")
                HostingPrefs.customJavaPath = ""
                return@withContext File(dest, "bin/java").takeIf { it.isFile } ?: exe
            } catch (e: Exception) {
                lastError = e.message ?: e.toString()
                onLog("Не вышло: $lastError")
                dest.deleteRecursively()
            }
        }
        dest.deleteRecursively()
        error("Не удалось установить Java $major. $lastError. Можно указать путь к своей среде в настройках сервера.")
    }

    private fun findJavaExecutable(root: File): File? =
        root.walkTopDown().filter { it.isFile && it.name == "java" && it.parentFile?.name == "bin" }.firstOrNull()

    private fun downloadText(url: String): String {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        client.newCall(Request.Builder().url(url)
            .header("User-Agent", "Undefined-Client").build()).execute().use { res ->
            if (!res.isSuccessful) error("HTTP ${res.code}")
            return res.body?.string().orEmpty()
        }
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Float) -> Unit): File {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url).header("User-Agent", "Undefined-Client").build()
        client.newCall(req).execute().use { res ->
            require(res.isSuccessful) { "HTTP ${res.code}" }
            val body = res.body ?: error("Пустой ответ")
            val total = body.contentLength()
            var done = 0L
            body.byteStream().use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toDouble() / total).toFloat().coerceIn(0f, 1f))
                    }
                }
            }
            return dest
        }
    }

    /** .deb = ar-архив: вынимаем data.tar.* и распаковываем (xz или gzip). */
    private fun extractDeb(archive: File, dest: File) {
        FileInputStream(archive).use { input ->
            val magic = ByteArray(8)
            require(input.read(magic) == 8 && String(magic, 0, 7) == "!<arch>") { "Это не .deb архив" }
            while (true) {
                val header = ByteArray(60)
                if (input.read(header) != 60) break
                val name = String(header, 0, 16).trim().removeSuffix("/")
                val size = String(header, 48, 10).trim().toLongOrNull() ?: break
                if (name.startsWith("data.tar")) {
                    val data = File(archive.parentFile, "data.tar.bin")
                    FileOutputStream(data).use { out ->
                        val buf = ByteArray(128 * 1024)
                        var left = size
                        while (left > 0) {
                            val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            left -= read
                        }
                    }
                    when {
                        name.endsWith(".xz") -> extractTarXz(data, dest)
                        name.endsWith(".gz") -> extractTarGz(data, dest)
                        else -> FileInputStream(data).use { extractTar(it, dest) }
                    }
                    data.delete()
                    return
                }
                // прочие члены ar пропускаем, выравнивание до чётного байта
                if (size % 2 == 1L) input.skip(1)
                input.skip(size)
            }
        }
        error("В deb нет data.tar")
    }

    private fun extractTarXz(archive: File, dest: File) {
        XZInputStream(FileInputStream(archive)).use { extractTar(it, dest) }
    }

    private fun extractTarGz(archive: File, dest: File) {
        java.util.zip.GZIPInputStream(FileInputStream(archive)).use { extractTar(it, dest) }
    }

    /** Простое чтение ustar: файлы, каталоги; жёсткие и символьные ссылки пропускаем. */
    private fun extractTar(input: java.io.InputStream, dest: File) {
        val header = ByteArray(512)
        var pendingName: String? = null
        var pendingSize = 0L
        var pendingType = '0'
        val buf = ByteArray(256 * 1024)
        while (true) {
            var off = 0
            while (off < 512) {
                val read = input.read(header, off, 512 - off)
                if (read < 0) return
                off += read
            }
            if (header[0] == 0.toByte()) return
            var nameEnd = 100
            for (i in 0 until 100) if (header[i] == 0.toByte()) { nameEnd = i; break }
            var name = String(header, 0, nameEnd, Charsets.UTF_8)
            val prefix = run {
                var pEnd = 155
                for (i in 345 until 500) if (header[i] == 0.toByte()) { pEnd = i; break }
                val raw = String(header, 345, pEnd - 345, Charsets.UTF_8)
                raw.trimEnd('\u0000')
            }
            if (prefix.isNotBlank()) name = "$prefix/$name"
            val sizeStr = String(header, 124, 12, Charsets.UTF_8).trim('\u0000', ' ')
            val size = if (sizeStr.isBlank()) 0L else (sizeStr.toLongOrNull(8) ?: 0L)
            val type = String(header, 156, 1, Charsets.UTF_8).trim().ifBlank { "0" }.first()

            if (pendingName != null && type == '\u0000') { /* no-op */ }
            pendingName = name; pendingSize = size; pendingType = type

            val clean = name.removePrefix("./").trimStart('/')
            val target = File(dest, clean)
            if (clean.isBlank()) { skipFully(input, size); continue }
            when (type) {
                '5' -> target.mkdirs()
                '0', '\u0000', '7' -> {
                    if (!target.canonicalPath.startsWith(dest.canonicalPath)) { skipFully(input, size); continue }
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { out ->
                        var left = size
                        while (left > 0) {
                            val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            left -= read
                        }
                    }
                    // исполняемые биты из режима: chmod по маске 0700/0755 на тип 0 нельзя из Java,
                    // поэтому выставляем exec всем файлам bin/*
                }
                '2', '1' -> skipFully(input, size) // ссылки: java сама найдёт lib по JAVA_HOME
                else -> skipFully(input, size)
            }
            // выравнивание до 512
            val aligned = (size + 511) / 512 * 512
            skipFully(input, aligned - size)
        }
    }

    private fun skipFully(input: java.io.InputStream, count: Long) {
        var left = count
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (read <= 0) break
            left -= read
        }
    }

    private fun extractZip(archive: File, dest: File) {
        ZipInputStream(FileInputStream(archive)).use { zip ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                val clean = entry.name.removePrefix("./").trimStart('/')
                if (clean.isBlank()) continue
                val target = File(dest, clean)
                if (!target.canonicalPath.startsWith(dest.canonicalPath)) continue
                if (entry.isDirectory) target.mkdirs()
                else {
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { out -> zip.copyTo(out) }
                }
                zip.closeEntry()
            }
        }
    }
}

/** Настройки хостинга: путь к java. */
object HostingPrefs {
    private const val STORE = "rift_hosting"
    private var store: android.content.SharedPreferences? = null

    fun init(context: Context) {
        store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    }

    var customJavaPath: String
        get() = store?.getString("custom_java", "").orEmpty()
        set(v) { store?.edit()?.putString("custom_java", v)?.apply() }
}
