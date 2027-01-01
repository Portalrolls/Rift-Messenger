package app.rift.messenger.agent

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.rift.messenger.RiftUiState
import app.rift.messenger.data.Channel
import app.rift.messenger.data.Conversation
import app.rift.messenger.data.MessengerMessage
import app.rift.messenger.data.MessengerUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Инструменты Pixi на телефоне: как ai-tools.ts в ПК-клиенте, но под мессенджер.
 * Веб-поиск и чтение страниц, GitHub, друзья, чаты, группы, каналы серверов и отправка сообщений.
 */

/** Мост к мессенджеру: даёт агенту данные и действия без прямой зависимости от экрана. */
internal interface PixiBridge {
    fun state(): RiftUiState
    suspend fun openDm(userId: String): Result<Conversation>
    suspend fun channels(conversationId: String): Result<List<Channel>>
    suspend fun send(conversationId: String, channelId: String?, text: String): Result<Unit>
    suspend fun read(conversationId: String, channelId: String?): Result<List<MessengerMessage>>
    suspend fun searchUsers(query: String): Result<List<MessengerUser>>
    fun open(conversation: Conversation, channelId: String?)
}

internal data class ToolCall(val id: String, val name: String, val args: String)

/** Шаг агента под сообщением: «Веб-поиск · запрос», «Отправил 90 сообщений · Timur». */
internal data class AgentStep(val name: String, val label: String, val detail: String = "", val ok: Boolean = true, val running: Boolean = false)

internal object PixiTools {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true).build()
    }
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Mobile Safari/537.36 RiftMessenger"

    /** Короткие схемы, как listAiToolSchemas({ compact: true }). */
    val schemas: JSONArray by lazy {
        fun fn(name: String, desc: String, props: JSONObject, required: List<String>) = JSONObject()
            .put("type", "function")
            .put("function", JSONObject().put("name", name).put("description", desc)
                .put("parameters", JSONObject().put("type", "object").put("properties", props)
                    .put("required", JSONArray(required)).put("additionalProperties", false)))
        fun s() = JSONObject().put("type", "string")
        fun n() = JSONObject().put("type", "number")
        JSONArray()
            .put(fn("web_search", "Поиск в интернете. URL бери из results, потом читай через fetch_url.", JSONObject().put("query", s()).put("limit", n()), listOf("query")))
            .put(fn("fetch_url", "Прочитать страницу http(s). query — слова, вокруг которых вернуть текст; offset листает дальше.", JSONObject().put("url", s()).put("query", s()).put("offset", n()), listOf("url")))
            .put(fn("github_repo", "GitHub: список файлов папки или текст файла. repo — owner/name, path — путь, ref — ветка.", JSONObject().put("repo", s()).put("path", s()).put("ref", s()), listOf("repo")))
            .put(fn("github_download", "Скачать весь репозиторий GitHub архивом ZIP в «Загрузки» телефона.", JSONObject().put("repo", s()).put("ref", s()), listOf("repo")))
            .put(fn("list_friends", "Друзья пользователя: ники, id, статус.", JSONObject(), emptyList()))
            .put(fn("list_chats", "Личные чаты, группы и серверы пользователя с id.", JSONObject(), emptyList()))
            .put(fn("list_channels", "Каналы сервера. server — название или id.", JSONObject().put("server", s()), listOf("server")))
            .put(fn("find_target", "Найти друга, группу или сервер по неполному имени. Запись :ник: — это друг.", JSONObject().put("query", s()), listOf("query")))
            .put(fn("read_messages", "Последние сообщения чата. to — ник, группа, сервер или id; channel — канал сервера.", JSONObject().put("to", s()).put("channel", s()).put("limit", n()), listOf("to")))
            .put(fn("send_message", "Отправить сообщение от имени пользователя. to — ник друга (можно неполный), группа, сервер или id; channel — канал сервера; count — сколько раз (1–100).",
                JSONObject().put("to", s()).put("text", s()).put("channel", s()).put("count", n()), listOf("to", "text")))
            .put(fn("open_chat", "Открыть чат в интерфейсе Rift.", JSONObject().put("to", s()).put("channel", s()), listOf("to")))
    }

    fun label(name: String): String = when (name) {
        "web_search" -> "Веб-поиск"
        "fetch_url" -> "Прочитал страницу"
        "github_repo" -> "Посмотрел GitHub"
        "github_download" -> "Скачал репозиторий"
        "list_friends" -> "Посмотрел друзей"
        "list_chats" -> "Посмотрел чаты"
        "list_channels" -> "Посмотрел каналы"
        "find_target" -> "Нашёл собеседника"
        "read_messages" -> "Прочитал сообщения"
        "send_message" -> "Отправил сообщение"
        "open_chat" -> "Открыл чат"
        "view_image" -> "Посмотрел изображение"
        "read_file" -> "Прочитал файл"
        else -> name.replace('_', ' ')
    }

    /** Подпись детали шага по аргументам вызова. */
    fun detail(name: String, args: JSONObject): String = when (name) {
        "web_search" -> args.optString("query")
        "fetch_url" -> args.optString("url").removePrefix("https://").removePrefix("http://").take(60)
        "github_repo" -> listOf(args.optString("repo"), args.optString("path")).filter { it.isNotBlank() }.joinToString("/")
        "github_download" -> args.optString("repo")
        "list_channels" -> args.optString("server")
        "find_target" -> args.optString("query")
        "read_messages", "open_chat" -> args.optString("to") + args.optString("channel").takeIf { it.isNotBlank() }?.let { " · #$it" }.orEmpty()
        "send_message" -> {
            val c = args.optInt("count", 1).coerceIn(1, 100)
            (if (c > 1) "$c × " else "") + args.optString("to") + args.optString("channel").takeIf { it.isNotBlank() }?.let { " · #$it" }.orEmpty()
        }
        else -> ""
    }

    /** Вызовы, которые действуют от имени пользователя: спрашиваем разрешение. */
    fun needsConfirm(name: String) = name == "send_message"

    suspend fun run(context: Context, bridge: PixiBridge?, call: ToolCall, onProgress: (String) -> Unit = {}): JSONObject {
        val args = runCatching { JSONObject(call.args.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        return runCatching {
            when (call.name) {
                "web_search" -> webSearch(args.optString("query"), args.optInt("limit", 5).coerceIn(1, 8))
                "fetch_url" -> fetchPage(args.optString("url"), args.optString("query"), args.optInt("offset", 0))
                "github_repo" -> githubRepo(args.optString("repo"), args.optString("path"), args.optString("ref"))
                "github_download" -> githubDownload(context, args.optString("repo"), args.optString("ref"))
                else -> {
                    val b = bridge ?: return JSONObject().put("error", "Мессенджер недоступен")
                    when (call.name) {
                        "list_friends" -> listFriends(b.state())
                        "list_chats" -> listChats(b.state())
                        "list_channels" -> listChannels(b, args.optString("server"))
                        "find_target" -> findTarget(b, args.optString("query"))
                        "read_messages" -> readMessages(b, args.optString("to"), args.optString("channel"), args.optInt("limit", 20))
                        "send_message" -> sendMessage(b, args.optString("to"), args.optString("channel"), args.optString("text"), args.optInt("count", 1), onProgress)
                        "open_chat" -> openChat(b, args.optString("to"), args.optString("channel"))
                        else -> JSONObject().put("error", "Нет такого инструмента: ${call.name}")
                    }
                }
            }
        }.getOrElse { JSONObject().put("error", it.message ?: "Ошибка инструмента") }
    }

    /* ----------------------------- Веб ----------------------------- */

    private suspend fun get(url: String, accept: String = "text/html,application/json;q=0.9,*/*;q=0.8"): Triple<Int, String, String> = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Accept", accept).header("Accept-Language", "ru,en;q=0.8").build()).execute().use { r ->
            val body = r.body
            val type = r.header("Content-Type").orEmpty()
            val text = body?.source()?.let { src -> src.request(2_000_000); src.buffer.clone().readUtf8().take(2_000_000) }.orEmpty()
            Triple(r.code, type, text)
        }
    }

    private suspend fun webSearch(query: String, limit: Int): JSONObject {
        if (query.isBlank()) return JSONObject().put("error", "query_required")
        val results = JSONArray()
        val seen = HashSet<String>()
        fun add(title: String, url: String, snippet: String) {
            if (results.length() >= limit || url.isBlank() || !seen.add(url)) return
            results.put(JSONObject().put("title", title.take(180)).put("url", url).put("snippet", snippet.take(300)))
        }
        // DuckDuckGo HTML, как duckDuckGoHtmlSearch в ПК-клиенте.
        runCatching {
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url("https://html.duckduckgo.com/html/").header("User-Agent", UA)
                    .post(FormBody.Builder().add("q", query).add("kl", "ru-ru").build()).build()
                http.newCall(req).execute().use { it.body?.string().orEmpty() }
            }
        }.getOrNull()?.let { html ->
            val blocks = html.split("class=\"result__body").drop(1)
            for (b in blocks) {
                val a = Regex("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(b) ?: continue
                var href = a.groupValues[1].replace("&amp;", "&")
                Regex("uddg=([^&]+)").find(href)?.let { href = URLDecoder.decode(it.groupValues[1], "UTF-8") }
                if (href.startsWith("//")) href = "https:$href"
                if (href.contains("duckduckgo.com/y.js")) continue
                val snip = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(b)?.groupValues?.get(1).orEmpty()
                add(htmlText(a.groupValues[2]), href, htmlText(snip))
            }
        }
        // Bing — если DuckDuckGo попросил капчу или вернул мало.
        if (results.length() < limit) runCatching {
            val (_, _, html) = get("https://www.bing.com/search?setlang=ru&q=" + URLEncoder.encode(query, "UTF-8"))
            val re = Regex("(?s)<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>\\s*<h2[^>]*>(.*?)</h2>|<h2[^>]*>\\s*<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>(.*?)</a>")
            for (m in re.findAll(html)) {
                var href = (m.groupValues[1].ifBlank { m.groupValues[3] }).replace("&amp;", "&")
                val title = htmlText(m.groupValues[2].ifBlank { m.groupValues[4] })
                if (href.contains("bing.com/ck/")) {
                    val u = Regex("[?&]u=a1([^&]+)").find(href)?.groupValues?.get(1)
                    href = u?.let { runCatching { String(android.util.Base64.decode(it, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING)) }.getOrNull() } ?: continue
                }
                if (href.contains("bing.com") || href.contains("microsoft.com/bing")) continue
                val tail = html.substring(m.range.last + 1, minOf(html.length, m.range.last + 1500))
                val snip = Regex("(?s)<p[^>]*>(.*?)</p>").find(tail)?.groupValues?.get(1).orEmpty()
                add(title, href, htmlText(snip))
            }
        }
        // Википедия и мгновенный ответ DuckDuckGo — запасные источники.
        if (results.length() < limit) runCatching {
            val lang = if (Regex("[А-Яа-яЁё]").containsMatchIn(query)) "ru" else "en"
            val (_, _, body) = get("https://$lang.wikipedia.org/w/api.php?action=opensearch&limit=3&format=json&search=" + URLEncoder.encode(query, "UTF-8"), "application/json")
            val arr = JSONArray(body)
            val titles = arr.getJSONArray(1); val urls = arr.getJSONArray(3)
            for (i in 0 until titles.length()) add(titles.getString(i) + " — Википедия", urls.getString(i), "")
        }
        var abstract = ""
        var answer = ""
        runCatching {
            val (_, _, body) = get("https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=" + URLEncoder.encode(query, "UTF-8"), "application/json")
            val o = JSONObject(body)
            abstract = o.optString("AbstractText").take(800)
            answer = o.optString("Answer").take(400)
            val au = o.optString("AbstractURL")
            if (abstract.isNotBlank() && au.isNotBlank()) add(abstract.take(100), au, abstract)
        }
        if (results.length() == 0 && abstract.isBlank()) return JSONObject().put("error", "Поиск ничего не вернул. Переформулируй запрос.").put("query", query)
        return JSONObject().put("query", query).put("answer", answer.ifBlank { null }).put("abstract", abstract.ifBlank { null })
            .put("results", results).put("count", results.length())
    }

    private fun htmlText(raw: String): String = raw
        .replace(Regex("(?is)<(script|style|noscript|svg|nav|footer|header|aside)[\\s>].*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>|</tr>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n\n")
        .trim()

    /** GitHub-страницы читаем через raw, как readableUrls в ПК-клиенте. */
    private fun readableUrls(url: String): List<String> {
        val blob = Regex("https?://github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)").find(url)
        return if (blob != null) {
            val (o, r, ref, path) = blob.destructured
            listOf("https://raw.githubusercontent.com/$o/$r/$ref/$path", url)
        } else listOf(url)
    }

    private suspend fun fetchPage(url: String, query: String, offset: Int): JSONObject {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return JSONObject().put("error", "only_http_https")
        for (candidate in readableUrls(url)) {
            val (code, type, raw) = runCatching { get(candidate) }.getOrNull() ?: continue
            if (code !in 200..299) continue
            if (Regex("octet-stream|image/|audio/|video/|zip|pdf", RegexOption.IGNORE_CASE).containsMatchIn(type)) {
                return JSONObject().put("error", "Это не текстовая страница").put("contentType", type)
            }
            val text = when {
                type.contains("json") -> runCatching { JSONObject(raw).toString(2) }.getOrElse { raw }
                type.contains("html") || raw.contains("<html", true) -> htmlText(raw)
                else -> raw
            }
            if (text.trim().length < 20) continue
            val limit = if (query.isNotBlank()) 7000 else 4500
            val start = if (query.isNotBlank()) {
                val at = text.indexOf(query, ignoreCase = true)
                if (at >= 0) (at - 1500).coerceAtLeast(0) else 0
            } else offset.coerceIn(0, text.length)
            val end = (start + limit).coerceAtMost(text.length)
            return JSONObject().put("url", candidate).put("title", Regex("(?is)<title[^>]*>(.*?)</title>").find(raw)?.groupValues?.get(1)?.trim().orEmpty())
                .put("text", text.substring(start, end)).put("total", text.length)
                .put("nextOffset", if (end < text.length) end else JSONObject.NULL)
        }
        return JSONObject().put("error", "Страница не открылась").put("url", url)
    }

    private fun repoOf(raw: String): String = raw.trim().removePrefix("https://").removePrefix("http://").removePrefix("github.com/")
        .removeSuffix(".git").trim('/').split('/').take(2).joinToString("/")

    private suspend fun defaultBranch(repo: String): String = runCatching {
        JSONObject(get("https://api.github.com/repos/$repo", "application/vnd.github+json").third).optString("default_branch")
    }.getOrNull().orEmpty().ifBlank { "main" }

    private suspend fun githubRepo(repoRaw: String, path: String, refRaw: String): JSONObject {
        val repo = repoOf(repoRaw)
        if (!repo.contains('/')) return JSONObject().put("error", "Нужен repo вида owner/name")
        val ref = refRaw.ifBlank { defaultBranch(repo) }
        val clean = path.trim('/')
        val (code, _, body) = get("https://api.github.com/repos/$repo/contents/${clean}?ref=" + URLEncoder.encode(ref, "UTF-8"), "application/vnd.github+json")
        if (code == 404) return JSONObject().put("error", "Не найдено: $repo/$clean")
        if (code !in 200..299) return JSONObject().put("error", "GitHub ответил HTTP $code")
        if (body.trimStart().startsWith("[")) {
            val arr = JSONArray(body)
            val items = JSONArray()
            for (i in 0 until minOf(arr.length(), 300)) {
                val o = arr.getJSONObject(i)
                items.put(JSONObject().put("name", o.optString("name")).put("type", o.optString("type")).put("size", o.optLong("size")))
            }
            return JSONObject().put("repo", repo).put("ref", ref).put("path", clean.ifBlank { "/" }).put("items", items)
        }
        val raw = get("https://raw.githubusercontent.com/$repo/$ref/$clean", "*/*").third
        return JSONObject().put("repo", repo).put("ref", ref).put("path", clean).put("text", raw.take(14000)).put("truncated", raw.length > 14000)
    }

    private suspend fun githubDownload(context: Context, repoRaw: String, refRaw: String): JSONObject = withContext(Dispatchers.IO) {
        val repo = repoOf(repoRaw)
        if (!repo.contains('/')) return@withContext JSONObject().put("error", "Нужен repo вида owner/name")
        val ref = refRaw.ifBlank { defaultBranch(repo) }
        val name = repo.replace('/', '-') + "-" + ref.replace('/', '-') + ".zip"
        val req = Request.Builder().url("https://codeload.github.com/$repo/zip/refs/heads/$ref").header("User-Agent", UA).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext JSONObject().put("error", "GitHub ответил HTTP ${res.code}")
            val body = res.body ?: return@withContext JSONObject().put("error", "Пустой ответ")
            var size = 0L
            val where: String
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Rift")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext JSONObject().put("error", "Не удалось создать файл")
                context.contentResolver.openOutputStream(uri)?.use { out -> size = body.byteStream().copyTo(out) }
                where = "Загрузки/Rift/$name"
            } else {
                val dir = java.io.File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Rift").apply { mkdirs() }
                val file = java.io.File(dir, name)
                file.outputStream().use { out -> size = body.byteStream().copyTo(out) }
                where = file.absolutePath
            }
            JSONObject().put("ok", true).put("repo", repo).put("ref", ref).put("saved", where).put("bytes", size)
        }
    }

    /* --------------------------- Мессенджер --------------------------- */

    private fun userRow(u: MessengerUser) = JSONObject().put("id", u.id).put("nick", u.shownName).put("username", u.username).put("status", u.presenceStatus)

    private fun listFriends(st: RiftUiState): JSONObject {
        val arr = JSONArray()
        st.friends.take(200).forEach { arr.put(userRow(it)) }
        return JSONObject().put("me", st.me?.shownName).put("friends", arr).put("count", st.friends.size)
    }

    private fun kindOf(c: Conversation) = when { c.isDirect -> "dm"; c.isServer -> "server"; else -> "group" }
    private fun titleOf(c: Conversation) = c.peer?.shownName ?: c.title ?: "Беседа"

    private fun listChats(st: RiftUiState): JSONObject {
        val arr = JSONArray()
        st.conversations.take(200).forEach { c ->
            arr.put(JSONObject().put("id", c.id).put("kind", kindOf(c)).put("title", titleOf(c)).put("unread", c.unreadCount))
        }
        return JSONObject().put("chats", arr)
    }

    private sealed class Target {
        data class Friend(val user: MessengerUser) : Target()
        data class Chat(val conversation: Conversation) : Target()
    }

    private fun score(name: String?, q: String): Int {
        val n = name?.lowercase()?.trim().orEmpty()
        if (n.isBlank() || q.isBlank()) return 0
        return when {
            n == q -> 100
            n.startsWith(q) -> 85
            n.contains(q) -> 70
            q.length >= 3 && subsequence(q, n) -> 45
            else -> 0
        }
    }

    private fun subsequence(q: String, n: String): Boolean {
        var i = 0
        for (ch in n) if (i < q.length && ch == q[i]) i++
        return i == q.length
    }

    /** :Timur: — неполный ник друга. Остальное — группы, серверы и id. */
    private fun resolve(st: RiftUiState, raw: String): List<Pair<Target, Int>> {
        val friendOnly = raw.trim().startsWith(":") && raw.trim().endsWith(":") && raw.trim().length > 2
        val q = raw.trim().trim(':').removePrefix("@").removePrefix("#").lowercase()
        if (q.isBlank()) return emptyList()
        st.conversations.firstOrNull { it.id == raw.trim() }?.let { return listOf(Target.Chat(it) to 100) }
        val out = ArrayList<Pair<Target, Int>>()
        st.friends.forEach { u ->
            val s = maxOf(score(u.nickname, q), score(u.username, q), score(u.shownName, q))
            if (s > 0) out += Target.Friend(u) to s + 5
        }
        if (!friendOnly) st.conversations.forEach { c ->
            val s = if (c.isDirect) maxOf(score(c.peer?.nickname, q), score(c.peer?.username, q)) else score(c.title, q)
            if (s > 0 && out.none { (t, _) -> t is Target.Friend && c.isDirect && t.user.id == c.peer?.id }) out += Target.Chat(c) to s
        }
        return out.sortedByDescending { it.second }
    }

    private fun describe(t: Target): JSONObject = when (t) {
        is Target.Friend -> JSONObject().put("kind", "friend").put("id", t.user.id).put("nick", t.user.shownName).put("username", t.user.username)
        is Target.Chat -> JSONObject().put("kind", kindOf(t.conversation)).put("id", t.conversation.id).put("title", titleOf(t.conversation))
    }

    private fun findTarget(b: PixiBridge, query: String): JSONObject {
        val found = resolve(b.state(), query)
        if (found.isEmpty()) return JSONObject().put("error", "Никого не нашёл по «$query». Посмотри list_friends или list_chats.")
        val arr = JSONArray()
        found.take(6).forEach { (t, s) -> arr.put(describe(t).put("score", s)) }
        return JSONObject().put("query", query).put("matches", arr)
    }

    /** Беседа + канал для цели. Ошибка — если цель неоднозначна или не найдена. */
    private suspend fun conversationFor(b: PixiBridge, to: String, channel: String): Triple<Conversation, String?, String> {
        val found = resolve(b.state(), to)
        val best = found.firstOrNull() ?: error("Никого не нашёл по «$to». Уточни ник или название.")
        val second = found.getOrNull(1)
        if (second != null && second.second == best.second && best.second < 100) {
            error("Несколько совпадений по «$to»: " + found.take(4).joinToString { describe(it.first).let { o -> o.optString("nick").ifBlank { o.optString("title") } } } + ". Уточни.")
        }
        val conversation = when (val t = best.first) {
            is Target.Friend -> b.state().conversations.firstOrNull { it.isDirect && it.peer?.id == t.user.id }
                ?: b.openDm(t.user.id ?: error("У друга нет id")).getOrThrow()
            is Target.Chat -> t.conversation
        }
        var channelId: String? = null
        var channelName = ""
        if (!conversation.isDirect) {
            val list = b.channels(conversation.id).getOrNull().orEmpty().filter { !it.isVoice }
            if (list.isNotEmpty()) {
                val q = channel.trim().removePrefix("#").lowercase()
                val pick = if (q.isBlank()) list.first() else list.maxByOrNull { maxOf(score(it.name, q), score(it.slug, q), if (it.id == channel) 100 else 0) }
                    ?.takeIf { maxOf(score(it.name, q), score(it.slug, q), if (it.id == channel) 100 else 0) > 0 }
                    ?: error("В «${titleOf(conversation)}» нет канала «$channel». Каналы: " + list.take(12).joinToString { it.name })
                channelId = pick.id; channelName = pick.name
            }
        }
        val title = titleOf(conversation) + if (channelName.isNotBlank()) " · #$channelName" else ""
        return Triple(conversation, channelId, title)
    }

    private suspend fun listChannels(b: PixiBridge, server: String): JSONObject {
        val found = resolve(b.state(), server).firstOrNull { (t, _) -> t is Target.Chat && !t.conversation.isDirect }
            ?: return JSONObject().put("error", "Не нашёл сервер или группу «$server»")
        val conv = (found.first as Target.Chat).conversation
        val arr = JSONArray()
        b.channels(conv.id).getOrThrow().forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind)) }
        return JSONObject().put("server", titleOf(conv)).put("id", conv.id).put("channels", arr)
    }

    private suspend fun readMessages(b: PixiBridge, to: String, channel: String, limit: Int): JSONObject {
        val (conv, ch, title) = conversationFor(b, to, channel)
        val st = b.state()
        val arr = JSONArray()
        b.read(conv.id, ch).getOrThrow().takeLast(limit.coerceIn(1, 50)).forEach { m ->
            arr.put(JSONObject().put("from", st.nameOf(m.senderId, m.senderUsername)).put("text", m.body.orEmpty().take(600))
                .put("at", m.createdAt ?: 0L))
        }
        return JSONObject().put("chat", title).put("messages", arr)
    }

    private suspend fun sendMessage(b: PixiBridge, to: String, channel: String, text: String, countRaw: Int, onProgress: (String) -> Unit): JSONObject {
        if (text.isBlank()) return JSONObject().put("error", "Пустой текст")
        val count = countRaw.coerceIn(1, 100)
        val (conv, ch, title) = conversationFor(b, to, channel)
        var sent = 0
        var failure: String? = null
        while (sent < count) {
            val r = b.send(conv.id, ch, text.take(4000))
            if (r.isFailure) {
                val msg = r.exceptionOrNull()?.message.orEmpty()
                // Лимит частоты: подождать и повторить один раз.
                if (msg.contains("429") || msg.contains("rate", true) || msg.contains("часто", true)) {
                    delay(2500)
                    if (b.send(conv.id, ch, text.take(4000)).isSuccess) { sent++; onProgress("$sent/$count · $title"); continue }
                }
                failure = msg.ifBlank { "Сервер не принял сообщение" }
                break
            }
            sent++
            if (count > 1) onProgress("$sent/$count · $title")
            if (sent < count) delay(if (count > 20) 450 else 300)
        }
        return JSONObject().put("ok", failure == null).put("chat", title).put("sent", sent).put("requested", count)
            .apply { failure?.let { put("error", it) } }
    }

    private suspend fun openChat(b: PixiBridge, to: String, channel: String): JSONObject {
        val (conv, ch, title) = conversationFor(b, to, channel)
        withContext(Dispatchers.Main) { b.open(conv, ch) }
        return JSONObject().put("ok", true).put("opened", title)
    }

    /**
     * Подсказка к запросу: «:Timur:» и «@ник» сразу сопоставляем с друзьями,
     * чтобы модель знала точный ник и не гадала.
     */
    fun mentionHints(st: RiftUiState?, text: String): String {
        st ?: return ""
        val tokens = Regex(":([^:\\s][^:\\n]{0,39}):").findAll(text).map { ":" + it.groupValues[1] + ":" }.toList().distinct()
        if (tokens.isEmpty()) return ""
        val lines = tokens.mapNotNull { tok ->
            val best = resolve(st, tok).firstOrNull() ?: return@mapNotNull null
            val t = best.first as? Target.Friend ?: return@mapNotNull null
            "$tok = друг ${t.user.shownName} (username ${t.user.username ?: t.user.shownName}, id ${t.user.id})"
        }
        return if (lines.isEmpty()) "" else "\n\n[Rift: " + lines.joinToString("; ") + "]"
    }
}
