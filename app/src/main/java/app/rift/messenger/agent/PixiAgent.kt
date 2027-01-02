package app.rift.messenger.agent

import android.content.ClipData
import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import app.rift.messenger.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.*
import app.rift.messenger.data.Edge
import app.rift.messenger.security.TokenVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Pixi Agent — встроенный агент из MC-Messenger (src/renderer/uagent).
 * Запросы: GET  /api/ai/status  (доступ и список моделей по токену MC),
 *          POST /api/ai/apply   (заявка на доступ),
 *          POST /api/ai/chat/stream (SSE: delta / done / error).
 * Pro, Ultra и Flash идут напрямую через европейский вход, как в ПК-версии.
 */

private const val GREETING = "Привет! Расскажи, что ты хочешь сделать сегодня? Дай мне задачу, и я её сделаю!"
private const val CONTEXT_LIMIT = 65_000
private const val CLIENT_VERSION = "2.0.0-release"

internal data class PixiModel(val id: String, val tier: String, val family: String, val tone: Color)

internal val PIXI_MODELS = listOf(
    PixiModel("pixi-2.0-lite", "Lite", "Pixi 2.0", Color(0xFF747474)),
    PixiModel("pixi-2.0-pro", "Pro", "Pixi 2.0", Color(0xFFC4FF83)),
    PixiModel("pixi-2.0-ultra", "Ultra", "Pixi 2.0", Color(0xFF3292FF)),
    PixiModel("pixi-2.1-flash", "Flash", "Pixi 2.1", Color(0xFFC084FC)),
)

internal val PIXI_SHAPES = listOf("cercle", "galet", "squircle", "capsule", "triangle", "hexagone", "nuage", "goutte")
internal val PIXI_COLORS = listOf(
    "#0a0a0c", "#8b5e3c", "#e8483f", "#f08a24", "#f0b429", "#3ecf8e", "#2fbfa0",
    "#3b93f0", "#8b5cf6", "#e152b0", "#a3a3a3", "#f1efe9"
)

internal data class AgentMsg(val role: String, val text: String, val images: List<String> = emptyList(), val reasoning: String = "", val error: Boolean = false, val steps: List<AgentStep> = emptyList())

internal data class AgentSession(
    val id: String,
    val name: String,
    val shape: String,
    val color: String,
    val messages: List<AgentMsg> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
)

/** Локальное хранилище агентов: как localStorage в ПК-клиенте. */
internal object AgentStore {
    private const val PREFS = "rift_pixi_agents"

    fun load(context: Context): List<AgentSession> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sessions", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val msgs = o.optJSONArray("messages") ?: JSONArray()
                AgentSession(
                    id = o.optString("id"),
                    name = o.optString("name", "Агент"),
                    shape = o.optString("shape", PIXI_SHAPES[i % PIXI_SHAPES.size]).takeIf { it in PIXI_SHAPES } ?: PIXI_SHAPES[0],
                    color = o.optString("color", PIXI_COLORS[i % PIXI_COLORS.size]),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    messages = (0 until msgs.length()).map { j ->
                        val m = msgs.getJSONObject(j)
                        val st = m.optJSONArray("steps") ?: JSONArray()
                        AgentMsg(m.optString("role"), m.optString("text"), reasoning = m.optString("reasoning"), error = m.optBoolean("error"),
                            steps = (0 until st.length()).map { k ->
                                val x = st.getJSONObject(k)
                                AgentStep(x.optString("name"), x.optString("label"), x.optString("detail"), x.optBoolean("ok", true))
                            })
                    }
                )
            }.filter { it.id.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, sessions: List<AgentSession>) {
        val arr = JSONArray()
        sessions.forEach { s ->
            val msgs = JSONArray()
            s.messages.takeLast(120).forEach { m ->
                msgs.put(JSONObject().put("role", m.role).put("text", m.text).put("reasoning", m.reasoning).put("error", m.error)
                    .put("steps", JSONArray().apply { m.steps.forEach { x -> put(JSONObject().put("name", x.name).put("label", x.label).put("detail", x.detail).put("ok", x.ok)) } }))
            }
            arr.put(JSONObject().put("id", s.id).put("name", s.name).put("shape", s.shape).put("color", s.color)
                .put("createdAt", s.createdAt).put("messages", msgs))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("sessions", arr.toString()).apply()
    }

    fun model(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("model", PIXI_MODELS[0].id) ?: PIXI_MODELS[0].id

    fun setModel(context: Context, id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("model", id).apply()
    }

    fun fresh(index: Int): AgentSession = AgentSession(
        id = "agent_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16),
        name = if (index == 0) "Pixi" else "Агент ${index + 1}",
        shape = PIXI_SHAPES[index % PIXI_SHAPES.size],
        color = PIXI_COLORS[(index + 1) % PIXI_COLORS.size],
    )
}

internal data class AgentAccess(val ready: Boolean, val open: Boolean, val models: Set<String>, val application: String)

internal object PixiApi {
    private val json = "application/json; charset=utf-8".toMediaType()

    private fun url(path: String, eu: Boolean = false): String =
        (if (eu) "https://${Edge.HOST_EU}/client/" else Edge.base) + path.trimStart('/')

    private fun Request.Builder.auth(): Request.Builder {
        header("User-Agent", "Undefined-Client")
        header("X-Client-Version", CLIENT_VERSION)
        TokenVault.currentToken()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
        return this
    }

    suspend fun status(): AgentAccess = withContext(Dispatchers.IO) {
        val fallback = AgentAccess(false, true, setOf(PIXI_MODELS[0].id), "none")
        runCatching {
            Edge.client.newCall(Request.Builder().url(url("api/ai/status")).auth().header("Accept", "application/json").build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful && res.code != 403) return@use fallback
                val o = runCatching { JSONObject(body) }.getOrNull() ?: return@use fallback
                val reason = o.optString("reason")
                if (reason == "missing_auth" || reason == "auth_unavailable") return@use fallback
                val app = o.optJSONObject("application")?.optString("status").orEmpty().ifBlank { "none" }
                if (o.optBoolean("access")) {
                    val arr = o.optJSONArray("models")
                    val models = buildSet {
                        add(PIXI_MODELS[0].id)
                        if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
                    }
                    AgentAccess(true, true, models, app)
                } else if (reason == "access_denied" || o.has("application")) {
                    AgentAccess(true, false, setOf(PIXI_MODELS[0].id), app)
                } else fallback
            }
        }.getOrDefault(fallback)
    }

    suspend fun apply(reason: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("reason", reason.take(1000)).toString().toRequestBody(json)
            Edge.client.newCall(Request.Builder().url(url("api/ai/apply")).auth().post(body).build()).execute().use { res ->
                val text = res.body?.string().orEmpty()
                res.isSuccessful || text.contains("already_pending")
            }
        }.getOrDefault(false)
    }

    /** Результат одного круга: текст, рассуждения и вызовы инструментов. */
    internal class Round(val text: String, val reasoning: String, val calls: List<ToolCall>)

    /** Сообщения для API из истории. Картинки — на последнем сообщении пользователя. */
    fun wire(history: List<AgentMsg>, images: List<Pair<String, String>>, hint: String): JSONArray {
        val messages = JSONArray()
        val rows = history.filter { !it.error && it.text.isNotBlank() }.takeLast(24)
        rows.forEachIndexed { i, m ->
            val last = i == rows.lastIndex && m.role == "user"
            messages.put(JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", if (last) m.text + hint else m.text))
        }
        if (images.isNotEmpty() && messages.length() > 0) {
            val last = messages.getJSONObject(messages.length() - 1)
            val arr = JSONArray()
            images.forEach { (mime, data) -> arr.put(JSONObject().put("mime", mime).put("data", data)) }
            last.put("images", arr)
        }
        return messages
    }

    /**
     * Контекст не должен переполняться в середине цепочки инструментов — как fitContext +
     * shrinkToolPayloads в ПК-клиенте: старые tool-результаты сжимаем, раннюю историю урезаем.
     */
    private const val CONTEXT_LIMIT_CHARS = 200_000
    private const val TOOL_PAYLOAD_KEEP = 4_000

    fun fitContext(messages: JSONArray) {
        fun totalChars(): Int {
            var sum = 0
            for (i in 0 until messages.length()) sum += messages.optJSONObject(i)?.optString("content").orEmpty().length
            return sum
        }
        // 1) старые tool-результаты до TOOL_PAYLOAD_KEEP
        var first = 0
        while (first < messages.length() - 6) {
            val m = messages.optJSONObject(first) ?: break
            if (m.optString("role") == "tool" && m.optString("content").length > TOOL_PAYLOAD_KEEP) {
                m.put("content", m.optString("content").take(TOOL_PAYLOAD_KEEP) + "…[сжато]")
            }
            first += 1
        }
        // 2) если всё ещё много — убираем самые старые пары диалога, помечаем сжатие
        while (totalChars() > CONTEXT_LIMIT_CHARS && messages.length() > 8) {
            messages.remove(1)
        }
    }

    /**
     * Один круг потока. Сервер шлёт в delta накопленный текст целиком (как watchStream в ПК-клиенте),
     * поэтому заменяем, а не дописываем — отсюда раньше были задвоенные слова.
     */
    suspend fun round(
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        onDelta: (text: String, reasoning: String) -> Unit,
    ): Result<Round> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("messages", messages).put("clientVersion", CLIENT_VERSION).put("model", model)
            if (tools != null && tools.length() > 0) payload.put("tools", tools)
            val eu = model == "pixi-2.0-pro" || model == "pixi-2.0-ultra" || model == "pixi-2.1-flash"
            val req = Request.Builder().url(url("api/ai/chat/stream", eu)).auth()
                .header("Accept", "text/event-stream")
                .apply { if (eu) header("x-uc-direct", "1") }
                .post(payload.toString().toRequestBody(json)).build()
            Edge.streamClient.newCall(req).execute().use { res ->
                val type = res.header("Content-Type").orEmpty()
                val source = res.body ?: error("Пустой ответ")
                if (!res.isSuccessful || !type.contains("event-stream")) {
                    val raw = source.string()
                    val o = runCatching { JSONObject(raw) }.getOrNull()
                    if (!res.isSuccessful) {
                        val code = o?.optString("code").orEmpty()
                        error(when {
                            res.code == 403 || code == "access_denied" -> "Нет доступа к этой модели. Проверьте вход в аккаунт MC."
                            res.code == 401 -> "Сессия истекла. Войдите заново."
                            else -> o?.optString("error")?.ifBlank { null } ?: "Ошибка сервера: HTTP ${res.code}"
                        })
                    }
                    val reply = o?.optString("reply").orEmpty()
                    val (t, r) = presentAnswer(reply, o?.optString("reasoning").orEmpty())
                    return@use Round(t, r, parseCalls(o?.optJSONArray("toolCalls"), reply))
                }
                var text = ""
                var think = ""
                var done: JSONObject? = null
                var failed = ""
                val reader = source.charStream().buffered()
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val ev = runCatching { JSONObject(trimmed.removePrefix("data:").trim()) }.getOrNull() ?: continue
                    when (ev.optString("type")) {
                        "delta" -> {
                            text = merge(text, ev.optString("text"))
                            think = merge(think, ev.optString("reasoning"))
                            val (t, r) = presentAnswer(text, think)
                            onDelta(t, r)
                        }
                        "done" -> done = ev
                        "error" -> failed = ev.optString("error", "Ошибка агента")
                    }
                }
                if (failed.isNotBlank()) error(failed)
                val finalRaw = done?.optString("reply").orEmpty()
                val live = stripTags(text)
                val final = stripTags(finalRaw)
                // Итог из done — главный, живой текст — только если done пуст.
                val settled = if (final.isNotBlank()) final else live
                val reason = listOf(done?.optString("reasoning").orEmpty(), think).maxByOrNull { it.length }.orEmpty()
                val (t, r) = presentAnswer(settled, reason)
                Round(t, r.take(8000), parseCalls(done?.optJSONArray("toolCalls"), finalRaw.ifBlank { text }))
            }
        }
    }

    /** Накопленный поток: новый кусок либо продолжает старый (замена), либо это приращение. */
    private fun merge(old: String, piece: String): String = when {
        piece.isEmpty() -> old
        old.isEmpty() -> piece
        piece.startsWith(old) -> piece
        old.startsWith(piece) || old.endsWith(piece) && piece.length > 24 -> old
        else -> old + piece
    }

    private fun parseCalls(arr: JSONArray?, raw: String): List<ToolCall> {
        val out = ArrayList<ToolCall>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val f = o.optJSONObject("function") ?: o
            val name = f.optString("name")
            if (name.isBlank()) continue
            val args = f.opt("arguments").let { if (it is JSONObject) it.toString() else it?.toString().orEmpty() }
            out += ToolCall(o.optString("id").ifBlank { "call_${System.nanoTime()}_$i" }, name, args)
        }
        // Запасной путь: модель написала <tool_call>{json}</tool_call> прямо в тексте.
        if (out.isEmpty()) extractJsonObjects(raw).forEachIndexed { i, text ->
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return@forEachIndexed
            val name = o.optString("name")
            if (name.isBlank() || name.startsWith("<")) return@forEachIndexed
            val args = o.opt("arguments").let { if (it is JSONObject) it.toString() else it?.toString().orEmpty() }
            out += ToolCall("call_${System.nanoTime()}_$i", name, args)
        }
        return out
    }

    /** Вытаскивает сбалансированные {…} из текста: внутри тегов шага, блоков ```json или голого JSON. */
    private fun extractJsonObjects(raw: String): List<String> {
        val out = ArrayList<String>()
        val source = raw.replace("```json", "```").replace("```", "\n")
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in source.indices) {
            val c = source[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> if (depth++ == 0) start = i
                '}' -> if (depth > 0 && --depth == 0 && start >= 0) {
                    out += source.substring(start, i + 1)
                    start = -1
                }
            }
            if (out.size >= 8) break
        }
        return out
    }
}

/** Подсказка агенту про телефонный Rift: коротко, чтобы не тратить контекст. */
private const val TOOL_HINT = "\n\n[Rift Android. Инструменты: web_search, fetch_url, github_repo, github_download, list_friends, list_chats, list_channels, find_target, read_messages, send_message (count до 100), open_chat. :ник: — неполный ник друга. Для действий в мессенджере вызывай инструменты, а не описывай их. Отвечай на языке пользователя, можно Markdown и таблицы.]"

/** Открывающий и закрывающий тег шага инструментов в ответе модели — собраны по частям. */
private val STEP_OPEN = "<" + "tool" + "_call" + ">"
private val STEP_CLOSE = "</" + "tool" + "_call" + ">"

/** Убирает <think>…</think> и служебные теги шагов из текста модели. */
private fun stripTags(raw: String): String = raw
    .replace(Regex("(?s)<think>.*?(</think>|$)"), "")
    .replace(Regex("(?s)" + Regex.escape(STEP_OPEN) + ".*?(" + Regex.escape(STEP_CLOSE) + "|$)"), "")
    .replace(Regex("(?s)" + Regex.escape(STEP_OPEN) + ".{0,60}$"), "")
    .replace(Regex("(?s)<\\|tool[^>]*\\|>"), "")
    .trim()

/**
 * Как presentAnswer в MC-Messenger: MiniMax иногда кладёт русский ответ в рассуждения
 * после английского плана, а reply приходит пустым. Достаём ответ оттуда.
 */
internal fun presentAnswer(reply: String, reasoning: String): Pair<String, String> {
    val thinkInside = Regex("(?s)<think>(.*?)(</think>|$)").findAll(reply).joinToString("\n") { it.groupValues[1].trim() }
    var text = stripTags(reply)
    var thought = listOf(reasoning.trim(), thinkInside).filter { it.isNotBlank() }.joinToString("\n\n")
    val cyr = Regex("[А-Яа-яЁё]")
    if (text.isBlank() && thought.isNotBlank()) {
        val at = cyr.find(thought)?.range?.first ?: -1
        if (at > 0) {
            val lineAt = thought.lastIndexOf('\n', at)
            text = thought.substring(lineAt + 1).trim()
            thought = thought.substring(0, maxOf(0, lineAt)).trim()
        } else if (at == 0) { text = thought; thought = "" }
    } else if (text.isNotBlank() && !cyr.containsMatchIn(text.lineSequence().firstOrNull().orEmpty())) {
        // Английский план в начале ответа переносим в рассуждения.
        val lines = text.lines()
        val first = lines.indexOfFirst { cyr.containsMatchIn(it) }
        if (first > 0) {
            thought = (thought + "\n\n" + lines.take(first).joinToString("\n")).trim()
            text = lines.drop(first).joinToString("\n").trim()
        }
    }
    if (text.length > 40 && thought.contains(text)) thought = thought.replace(text, "").trim()
    return text to thought
}

/* ---------------------------- Голова агента ---------------------------- */

/** Контур и глаза из движка Bloub (uagent/bloub/skins.ts), кадр покоя. RAYON = 100. */
private class PixiShape(val radii: FloatArray, val eyes: List<FloatArray>)

private val BLOUB_SHAPES: Map<String, PixiShape> = mapOf(
    "cercle" to PixiShape(floatArrayOf(1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f,1f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-16.24f,-17.73f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,41.71f,-17.89f))),
    "galet" to PixiShape(floatArrayOf(0.9765f,0.9614f,0.9462f,0.9319f,0.919f,0.9083f,0.8998f,0.8937f,0.8899f,0.8881f,0.8879f,0.8889f,0.8906f,0.8927f,0.8948f,0.8967f,0.8985f,0.9002f,0.9021f,0.9044f,0.9076f,0.9118f,0.9175f,0.9248f,0.9336f,0.9439f,0.9553f,0.9672f,0.979f,0.99f,0.9992f,1.0059f,1.0095f,1.0092f,1.0048f,0.9963f,0.9837f,0.9675f,0.9486f,0.9278f,0.9064f,0.8856f,0.8666f,0.8506f,0.8386f,0.8315f,0.8297f,0.8333f,0.8422f,0.8559f,0.8736f,0.8942f,0.9164f,0.9391f,0.9608f,0.9804f,0.9967f,1.0091f,1.0169f,1.02f,1.0184f,1.0126f,1.0031f,0.9908f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-14.54f,-15.87f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,42.49f,-18.23f))),
    "squircle" to PixiShape(floatArrayOf(0.9591f,0.9637f,0.9776f,1.0007f,1.0321f,1.0696f,1.108f,1.1383f,1.15f,1.1383f,1.108f,1.0696f,1.0321f,1.0007f,0.9776f,0.9637f,0.9591f,0.9637f,0.9776f,1.0007f,1.0321f,1.0696f,1.108f,1.1383f,1.15f,1.1383f,1.108f,1.0696f,1.0321f,1.0007f,0.9776f,0.9637f,0.9591f,0.9637f,0.9776f,1.0007f,1.0321f,1.0696f,1.108f,1.1383f,1.15f,1.1383f,1.108f,1.0696f,1.0321f,1.0007f,0.9776f,0.9637f,0.9591f,0.9637f,0.9776f,1.0007f,1.0321f,1.0696f,1.108f,1.1383f,1.15f,1.1383f,1.108f,1.0696f,1.0321f,1.0007f,0.9776f,0.9637f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-18.61f,-20.33f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,43.35f,-18.61f))),
    "capsule" to PixiShape(floatArrayOf(1.04f,1.0363f,1.0265f,1.0095f,0.9868f,0.9576f,0.9235f,0.8842f,0.8409f,0.7945f,0.7457f,0.703f,0.6711f,0.6479f,0.6321f,0.623f,0.62f,0.623f,0.6321f,0.6479f,0.6711f,0.703f,0.7457f,0.7945f,0.8409f,0.8842f,0.9235f,0.9576f,0.9868f,1.0095f,1.0265f,1.0363f,1.04f,1.0363f,1.0265f,1.0095f,0.9868f,0.9576f,0.9235f,0.8842f,0.8409f,0.7945f,0.7457f,0.703f,0.6711f,0.6479f,0.6321f,0.623f,0.62f,0.623f,0.6321f,0.6479f,0.6711f,0.703f,0.7457f,0.7945f,0.8409f,0.8842f,0.9235f,0.9576f,0.9868f,1.0095f,1.0265f,1.0363f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-23.77f,3.72f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,30.42f,0.64f))),
    "triangle" to PixiShape(floatArrayOf(0.8429f,0.8981f,0.971f,1.0481f,1.0972f,1.1168f,1.1142f,1.0831f,1.025f,0.9444f,0.878f,0.8277f,0.7901f,0.7628f,0.7443f,0.7335f,0.73f,0.7335f,0.7443f,0.7628f,0.7901f,0.8277f,0.878f,0.9444f,1.025f,1.0831f,1.1142f,1.1168f,1.0972f,1.0481f,0.971f,0.8981f,0.8429f,0.8014f,0.7709f,0.7496f,0.7363f,0.7304f,0.7316f,0.7399f,0.7558f,0.78f,0.8139f,0.8596f,0.9201f,0.9991f,1.0679f,1.1057f,1.12f,1.1057f,1.0679f,0.9991f,0.9201f,0.8596f,0.8139f,0.78f,0.7558f,0.7399f,0.7316f,0.7304f,0.7363f,0.7496f,0.7709f,0.8014f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-12.42f,-13.54f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,30.71f,-13.08f))),
    "hexagone" to PixiShape(floatArrayOf(1.04f,1.0245f,0.9879f,0.9606f,0.9436f,0.936f,0.9375f,0.9482f,0.9685f,0.9996f,1.0329f,1.0381f,1.0126f,0.9776f,0.9538f,0.94f,0.9355f,0.94f,0.9538f,0.9776f,1.0126f,1.0381f,1.0329f,0.9996f,0.9685f,0.9482f,0.9375f,0.936f,0.9436f,0.9606f,0.9879f,1.0245f,1.04f,1.0245f,0.9879f,0.9606f,0.9436f,0.936f,0.9375f,0.9482f,0.9685f,0.9996f,1.0329f,1.0381f,1.0126f,0.9776f,0.9538f,0.94f,0.9355f,0.94f,0.9538f,0.9776f,1.0126f,1.0381f,1.0329f,0.9996f,0.9685f,0.9482f,0.9375f,0.936f,0.9436f,0.9606f,0.9879f,1.0245f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-15.96f,-17.43f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,39.3f,-16.84f))),
    "nuage" to PixiShape(floatArrayOf(0.9157f,0.9505f,0.976f,0.9922f,0.9987f,0.9956f,0.9829f,0.9606f,0.9291f,0.8886f,0.8395f,0.8587f,0.8746f,0.8866f,0.8944f,0.898f,0.8972f,0.8921f,0.8828f,0.8694f,0.8522f,0.8346f,0.8845f,0.9273f,0.9626f,0.9897f,1.0085f,1.0186f,1.02f,1.0126f,0.9964f,0.9718f,0.939f,0.8985f,0.8507f,0.7964f,0.7772f,0.8064f,0.8297f,0.8469f,0.8576f,0.8618f,0.8593f,0.8502f,0.8347f,0.8129f,0.7851f,0.7519f,0.7137f,0.6712f,0.656f,0.6974f,0.7336f,0.7641f,0.7885f,0.8064f,0.8175f,0.8219f,0.8193f,0.8098f,0.7936f,0.7709f,0.8201f,0.8721f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-13.93f,-15.2f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,33.27f,-14.2f))),
    "goutte" to PixiShape(floatArrayOf(0.6151f,0.6442f,0.6737f,0.7041f,0.7351f,0.7658f,0.7954f,0.8249f,0.8515f,0.8773f,0.8995f,0.9201f,0.9363f,0.9499f,0.9596f,0.9653f,0.9679f,0.9653f,0.9596f,0.9499f,0.9363f,0.9201f,0.8995f,0.8773f,0.8515f,0.8249f,0.7954f,0.7658f,0.7351f,0.7041f,0.6737f,0.6442f,0.6151f,0.5879f,0.5661f,0.551f,0.5418f,0.5379f,0.5393f,0.5459f,0.5582f,0.5766f,0.6024f,0.637f,0.6827f,0.7433f,0.8244f,0.9354f,1.04f,0.9354f,0.8244f,0.7433f,0.6827f,0.637f,0.6024f,0.5766f,0.5582f,0.5459f,0.5393f,0.5379f,0.5418f,0.551f,0.5661f,0.5879f),
        listOf(floatArrayOf(0.96f,0.18f,-0.21f,0.97f,-9.13f,-9.93f), floatArrayOf(0.88f,-0.19f,0.25f,0.97f,22.65f,-9.55f)))
)

private const val BLOUB_PAPER = 0xFF121212

/** Расписание моргания, как BLINKS в bloub/face.ts: детерминированное, без состояния. */
private val BLOUB_BLINKS: FloatArray = run {
    val rnd = java.util.Random(0x5eed)
    val out = ArrayList<Float>()
    var t = 1.4f
    while (t < 900f) {
        out += t
        t += 1.9f + rnd.nextFloat() * 2.7f
        if (rnd.nextFloat() < 0.18f) { out += t; t += 0.24f }
    }
    out.toFloatArray()
}

private fun shapePath(shape: String, size: Size, breathe: Float = 1f): Path {
    val prof = BLOUB_SHAPES[shape] ?: BLOUB_SHAPES.getValue("cercle")
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = size.minDimension / 2f / 1.18f
    val n = prof.radii.size
    val pts = List(n) { i ->
        val a = i / n.toDouble() * 2 * PI
        val k = prof.radii[i] * r
        Offset(cx + cos(a).toFloat() * k * breathe, cy + sin(a).toFloat() * k / breathe)
    }
    // Сглаживание Catmull-Rom, как плавный bodyPath у Bloub.
    val path = Path()
    path.moveTo(pts[0].x, pts[0].y)
    for (i in 0 until n) {
        val p0 = pts[(i - 1 + n) % n]; val p1 = pts[i]; val p2 = pts[(i + 1) % n]; val p3 = pts[(i + 2) % n]
        path.cubicTo(
            p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f,
            p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f,
            p2.x, p2.y
        )
    }
    path.close()
    return path
}

/** Голова агента как в MC-Messenger: тело цвета агента, глаза-«таблетки» вырезаны. */
@Composable
internal fun AgentHead(shape: String, color: String, size: Dp, modifier: Modifier = Modifier, thinking: Boolean = false) {
    val body = parseColor(color, Color(0xFF0A0A0C))
    // «Жизнь в покое» из bloub/face.ts: медленный дрейф взгляда, саккады и
    // моргание по заранее вытянутому расписанию (1.9–4.6 с, иногда двойное).
    var t by remember { mutableFloatStateOf(0f) }
    // Взгляд следует за пальцем, как за курсором в ПК-клиенте; без касаний — дрейф.
    var center by remember { mutableStateOf(Offset.Unspecified) }
    var gx by remember { mutableFloatStateOf(0f) }
    var gy by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        var last = start
        while (true) withFrameNanos { now ->
            t = (now - start) / 1_000_000_000f
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f); last = now
            val p = PixiGaze.point
            val fresh = p.isSpecified && center.isSpecified && System.currentTimeMillis() - PixiGaze.at < 2600
            var tx = 0f; var ty = 0f
            if (fresh) {
                val dx = p.x - center.x; val dy = p.y - center.y
                val d = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                val k = (d / 240f).coerceAtMost(1f)
                tx = dx / d * 16f * k; ty = dy / d * 12f * k
            }
            val a = 1f - kotlin.math.exp(-dt * 9f)
            gx += (tx - gx) * a; gy += (ty - gy) * a
        }
    }
    fun wave(period: Float, phase: Float) = kotlin.math.sin((t / period + phase) * 2f * PI.toFloat()) * 0.7f +
        kotlin.math.sin((t / (period * 0.61f) + phase * 1.7f) * 2f * PI.toFloat()) * 0.3f
    val wander = if (thinking) 2.6f else 1.6f
    val yaw = (wave(11.3f, 0.4f) * 5.5f + wave(3.7f, 2.1f) * 1.6f) * wander + if (thinking) wave(1.6f, 0f) * 9f else 0f
    val pitch = (wave(9.1f, 1.3f) * 4.2f + wave(4.3f, 0.7f) * 1.3f) * wander
    val blink = remember { BLOUB_BLINKS }.let { list ->
        var lid = 1f
        val tt = t % 900f
        for (start in list) {
            if (tt < start) break
            val k = (tt - start) / 0.18f
            if (k in 0f..1f) { lid = if (k < 0.45f) 1f - k / 0.45f else (k - 0.45f) / 0.55f; break }
        }
        0.06f + 0.94f * lid.coerceIn(0f, 1f)
    }
    val breathe = 1f + kotlin.math.sin(t / (if (thinking) 0.9f else 3.4f) * 2f * PI.toFloat()) * (if (thinking) 0.02f else 0.012f)
    val lookX = kotlin.math.sin(Math.toRadians(yaw.toDouble())).toFloat() * 70f + gx
    val lookY = -kotlin.math.sin(Math.toRadians(pitch.toDouble())).toFloat() * 70f + gy
    val prof = BLOUB_SHAPES[shape] ?: BLOUB_SHAPES.getValue("cercle")
    Canvas(modifier.size(size).onGloballyPositioned { c ->
        val b = c.boundsInWindow(); center = Offset(b.center.x, b.center.y)
    }) {
        // Тело чуть поворачивается вслед за взглядом.
        translate(left = (lookX * 0.06f) * this.size.minDimension / 236f, top = (lookY * 0.05f) * this.size.minDimension / 236f) {
            drawPath(shapePath(shape, this.size, breathe), body)
        }
        val unit = this.size.minDimension / 2f / 1.18f / 100f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val eyeColor = Color(BLOUB_PAPER)
        prof.eyes.forEach { m ->
            val matrix = androidx.compose.ui.graphics.Matrix().apply {
                // SVG matrix(a,b,c,d,e,f) → столбцы Compose
                values[androidx.compose.ui.graphics.Matrix.ScaleX] = m[0] * unit
                values[androidx.compose.ui.graphics.Matrix.SkewY] = m[1] * unit
                values[androidx.compose.ui.graphics.Matrix.SkewX] = m[2] * unit
                values[androidx.compose.ui.graphics.Matrix.ScaleY] = m[3] * unit
                values[androidx.compose.ui.graphics.Matrix.TranslateX] = cx + (m[4] + lookX) * unit
                values[androidx.compose.ui.graphics.Matrix.TranslateY] = cy + (m[5] + lookY) * unit
            }
            val eye = Path().apply {
                val h = 8.5f * blink
                addRoundRect(androidx.compose.ui.geometry.RoundRect(-13.5f, -h, 13.5f, h, h, h))
                transform(matrix)
            }
            drawPath(eye, eyeColor)
        }
    }
}

/** Последнее касание экрана Pixi: глаза агентов смотрят туда. */
internal object PixiGaze {
    var point: Offset = Offset.Unspecified
    var at: Long = 0L
}

/** Подглядывает за касаниями, ничего не перехватывая. */
internal fun Modifier.pixiGaze(): Modifier = composed {
    var origin by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { origin = it.positionInWindow() }.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            e.changes.firstOrNull()?.let { ch -> PixiGaze.point = ch.position + origin; PixiGaze.at = System.currentTimeMillis() }
        }
    }
    }
}

/* ------------------------------- Экран -------------------------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixiAgentScreen(myName: String, onBack: () -> Unit, bridge: PixiBridge? = null, onOpenChat: () -> Unit = onBack, initialQuestion: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var sessions by remember { mutableStateOf(AgentStore.load(context).ifEmpty { listOf(AgentStore.fresh(0)) }) }
    var currentId by remember { mutableStateOf(sessions.first().id) }
    var access by remember { mutableStateOf(AgentAccess(false, true, setOf(PIXI_MODELS[0].id), "none")) }
    var model by remember { mutableStateOf(AgentStore.model(context)) }
    var showList by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var showPlus by remember { mutableStateOf(false) }
    var showContext by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AgentSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<AgentMsg?>(null) }
    var input by remember { mutableStateOf("") }
    var attached by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var attachedFile by remember { mutableStateOf<Pair<String, String>?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val session = sessions.firstOrNull { it.id == currentId } ?: sessions.first()
    fun update(next: AgentSession) {
        sessions = sessions.map { if (it.id == next.id) next else it }
        AgentStore.save(context, sessions)
    }
    fun unlocked(id: String) = id == PIXI_MODELS[0].id || id in access.models
    val activeModel = PIXI_MODELS.firstOrNull { it.id == model && unlocked(it.id) } ?: PIXI_MODELS[0]

    LaunchedEffect(Unit) { access = PixiApi.status() }
    // Вопрос из каталога модов («Спросить у Агента»): попадает сразу в поле ввода.
    LaunchedEffect(initialQuestion) {
        if (!initialQuestion.isNullOrBlank() && !busy) input = initialQuestion
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        scope.launch {
            val shots = withContext(Dispatchers.IO) { uris.take(4).mapNotNull { encodeImage(context, it) } }
            attached = (attached + shots).take(4)
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val file = withContext(Dispatchers.IO) { readTextFile(context, uri) }
            if (file != null) attachedFile = file
        }
    }

    var turnSeq by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<Pair<String, kotlinx.coroutines.CompletableDeferred<Boolean>>?>(null) }

    /** Шаги показываем сразу, поток текста — только для текущего хода (иначе висел старый пузырь). */
    fun setLive(turn: Int, change: (AgentMsg) -> AgentMsg) {
        if (turnSeq != turn || !busy) return
        live = change(live ?: AgentMsg("assistant", ""))
    }

    suspend fun runAgentTurn(turn: Int, modelId: String, history: List<AgentMsg>, images: List<Pair<String, String>>, userText: String): AgentMsg {
        val steps = ArrayList(live?.steps.orEmpty())
        // Схемы инструментов уходят вместе с запросом — иначе модель их не видит
        // и отвечает только текстом, а веб-поиск «не существует».
        val messages = PixiApi.wire(history, images, TOOL_HINT)
        val seen = HashMap<String, Int>()
        var text = ""
        var reasoning = ""
        for (roundNo in 0 until 20) {
            val r = PixiApi.round(modelId, messages, PixiTools.schemas) { t, rs ->
                scope.launch { setLive(turn) { it.copy(text = t, reasoning = rs) } }
            }.getOrElse { return AgentMsg("assistant", it.message ?: "Не удалось получить ответ", error = true, steps = steps) }
            text = r.text; reasoning = r.reasoning
            if (r.calls.isEmpty()) break
            PixiApi.fitContext(messages)
            val calls = JSONArray()
            r.calls.forEach { c ->
                calls.put(JSONObject().put("id", c.id).put("type", "function")
                    .put("function", JSONObject().put("name", c.name).put("arguments", c.args.ifBlank { "{}" })))
            }
            messages.put(JSONObject().put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls", calls))
            for (c in r.calls) {
                val args = runCatching { JSONObject(c.args.ifBlank { "{}" }) }.getOrDefault(JSONObject())
                val label = PixiTools.label(c.name)
                val detail = PixiTools.detail(c.name, args)
                val key = c.name + args.toString()
                val repeats = (seen[key] ?: 0) + 1
                seen[key] = repeats
                val result: JSONObject = if (repeats > 2) {
                    JSONObject().put("error", "Этот вызов уже был. Используй прошлый результат и ответь.")
                } else {
                    val allowed = if (PixiTools.needsConfirm(c.name)) {
                        val ask = kotlinx.coroutines.CompletableDeferred<Boolean>()
                        val count = args.optInt("count", 1).coerceIn(1, 100)
                        confirm = ("Отправить «" + args.optString("text").take(200) + "»" + (if (count > 1) " $count раз" else "") +
                            " в чат " + args.optString("to") + args.optString("channel").takeIf { it.isNotBlank() }?.let { " · #$it" }.orEmpty() + "?") to ask
                        val ok = ask.await()
                        confirm = null
                        ok
                    } else true
                    if (!allowed) JSONObject().put("error", "Пользователь отменил отправку")
                    else {
                        val index = steps.size
                        steps += AgentStep(c.name, label, detail, running = true)
                        setLive(turn) { it.copy(steps = steps.toList()) }
                        val res = PixiTools.run(context, bridge, c) { progress ->
                            scope.launch {
                                if (index < steps.size) steps[index] = steps[index].copy(detail = progress)
                                setLive(turn) { it.copy(steps = steps.toList()) }
                            }
                        }
                        val ok = !res.has("error") || res.optBoolean("ok", false)
                        val finalDetail = when (c.name) {
                            "send_message" -> res.optString("chat").ifBlank { detail }.let { chat ->
                                val n = res.optInt("sent", 0); if (n > 1) "$n × $chat" else chat
                            }
                            "github_download" -> res.optString("saved").ifBlank { detail }
                            "open_chat" -> res.optString("opened").ifBlank { detail }
                            else -> detail
                        }
                        steps[index] = AgentStep(c.name, label, finalDetail, ok = ok)
                        setLive(turn) { it.copy(steps = steps.toList()) }
                        if (c.name == "open_chat" && ok) onOpenChat()
                        res
                    }
                }
                val payload = result.toString().let { if (it.length > 14000) it.take(14000) else it }
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", c.id).put("content", payload))
            }
            if (roundNo == 19) text = text.ifBlank { "Остановился: слишком много шагов подряд." }
        }
        return AgentMsg("assistant", text.ifBlank { if (steps.isNotEmpty()) "Готово." else "Агент не ответил. Попробуйте ещё раз." }, reasoning = reasoning, steps = steps.map { it.copy(running = false) })
    }

    fun send() {
        val text = input.trim()
        if ((text.isBlank() && attached.isEmpty() && attachedFile == null) || busy) return
        val file = attachedFile
        val prompt = listOfNotNull(text.ifBlank { null }, file?.let { "Файл: ${it.first}\n\n${it.second}" }).joinToString("\n\n")
        val shown = listOfNotNull(text.ifBlank { null }, file?.let { "Файл: ${it.first}" }).joinToString("\n\n").ifBlank { "Изображение" }
        val images = attached
        input = ""; attached = emptyList(); attachedFile = null
        val base = session.copy(messages = session.messages + AgentMsg("user", shown, images = images.map { "data:${it.first};base64,${it.second}" }))
        update(base)
        val history = base.messages.dropLast(1) + AgentMsg("user", prompt.ifBlank { "Посмотри изображение" })
        busy = true
        val turn = ++turnSeq
        live = AgentMsg("assistant", "", steps = if (images.isNotEmpty()) listOf(AgentStep("view_image", PixiTools.label("view_image"), if (images.size > 1) "${images.size} шт." else "")) else emptyList())
        job = scope.launch {
            val reply = runAgentTurn(turn, activeModel.id, history, images, text)
            if (turnSeq != turn) return@launch
            val fresh = sessions.firstOrNull { it.id == base.id } ?: base
            update(fresh.copy(messages = fresh.messages + reply))
            live = null
            busy = false
        }
    }

    fun stop() {
        turnSeq++
        confirm?.second?.complete(false); confirm = null
        job?.cancel()
        val partial = live
        if (partial != null) {
            val fresh = sessions.firstOrNull { it.id == currentId } ?: session
            update(fresh.copy(messages = fresh.messages + AgentMsg("assistant", partial.text.ifBlank { "Остановил." }, steps = partial.steps.map { it.copy(running = false) })))
        }
        live = null; busy = false
    }

    Box(Modifier.fillMaxSize().background(RiftBg).pixiGaze()) {
        Column(Modifier.fillMaxSize()) {
            // Шапка
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
                IconButton(onClick = { showList = true }) { McIcon("icons/uagent/sidebar.svg", 20.dp, tint = RiftText, description = "Агенты") }
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { showInfo = true }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                ) {
                    AgentHead(session.shape, session.color, 24.dp, thinking = busy)
                    Spacer(Modifier.width(8.dp))
                    Text(session.name, color = RiftText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = {
                    val next = AgentStore.fresh(sessions.size)
                    sessions = sessions + next; currentId = next.id; AgentStore.save(context, sessions)
                }) { McIcon("icons/uagent/newAgent.svg", 20.dp, tint = RiftText, description = "Новый агент") }
            }
            HorizontalDivider(color = RiftBorder)

            if (access.ready && !access.open) {
                AccessGate(access.application, session) { reason ->
                    scope.launch { if (PixiApi.apply(reason)) access = access.copy(application = "pending") }
                }
                return@Column
            }

            val list = rememberLazyListState()
            val rows = session.messages + listOfNotNull(live)
            LaunchedEffect(rows.size, live?.text?.length, live?.steps?.size) { if (rows.isNotEmpty()) list.animateScrollToItem(rows.size) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AgentHead(session.shape, session.color, 72.dp, thinking = busy)
                        Spacer(Modifier.height(14.dp))
                        Text(GREETING, color = RiftText, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                    }
                }
                items(rows) { msg -> AgentBubble(msg, session, live === msg && busy) }
            }

            // Вложения
            if (attached.isNotEmpty() || attachedFile != null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    attached.forEachIndexed { i, (mime, data) ->
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).clickable { attached = attached.filterIndexed { j, _ -> j != i } }) {
                            coil3.compose.AsyncImage("data:$mime;base64,$data", null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        }
                    }
                    attachedFile?.let { f ->
                        Row(Modifier.clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).clickable { attachedFile = null }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            McIcon("icons/uagent/attachFile.svg", 16.dp, tint = RiftMuted)
                            Spacer(Modifier.width(6.dp))
                            Text(f.first, color = RiftText, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            // Композер
            Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(10.dp).clip(RoundedCornerShape(16.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                BasicTextField(
                    value = input, onValueChange = { input = it.take(8000) },
                    textStyle = TextStyle(color = RiftText, fontSize = 15.sp), cursorBrush = SolidColor(RiftRed),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 140.dp).padding(vertical = 6.dp),
                    decorationBox = { inner ->
                        if (input.isEmpty()) Text("Дайте задачу агенту ${session.name}", color = RiftFaint, fontSize = 15.sp)
                        inner()
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(RiftPanelRaised).clickable { showPlus = true }, contentAlignment = Alignment.Center) {
                        McIcon("icons/add.svg", 16.dp, tint = RiftText, description = "Добавить")
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(RiftPanelRaised).clickable { showModels = true }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        PixiMark(activeModel.tone, 14.dp)
                        Spacer(Modifier.width(6.dp))
                        TierBadge(activeModel)
                        Spacer(Modifier.width(4.dp))
                        Text("˄", color = RiftMuted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    val used = contextUsage(session.messages, input)
                    ContextRing(used.total / CONTEXT_LIMIT.toFloat(), Modifier.clickable { showContext = true })
                    Spacer(Modifier.width(10.dp))
                    val canSend = input.isNotBlank() || attached.isNotEmpty() || attachedFile != null
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(if (busy || canSend) RiftText else RiftPanelRaised)
                            .clickable(enabled = busy || canSend) { if (busy) stop() else send() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (busy) Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.dp)).background(RiftBg))
                        else McIcon("messenger/send.svg", 16.dp, tint = if (canSend) RiftBg else RiftFaint, description = "Отправить")
                    }
                }
            }
        }

        // Список агентов
        AnimatedVisibility(showList, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable { showList = false })
        }
        AnimatedVisibility(showList, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
            Column(Modifier.fillMaxHeight().width(280.dp).background(RiftPanel).statusBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Агенты", color = RiftText, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showList = false }) { McIcon("icons/uagent/closeAgentTab.svg", 18.dp, tint = RiftMuted) }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                    val next = AgentStore.fresh(sessions.size)
                    sessions = sessions + next; currentId = next.id; AgentStore.save(context, sessions); showList = false
                }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    McIcon("icons/uagent/newAgent.svg", 18.dp, tint = RiftText)
                    Spacer(Modifier.width(10.dp))
                    Text("Новый агент", color = RiftText, fontSize = 14.sp)
                }
                HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 6.dp))
                sessions.forEach { s ->
                    val on = s.id == currentId
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) RiftPanelRaised else Color.Transparent)
                        .pressable(onClick = { currentId = s.id; showList = false }, onLongClick = { deleting = s }).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        AgentHead(s.shape, s.color, 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            val last = s.messages.lastOrNull { it.text.isNotBlank() }?.text ?: "Нет сообщений"
                            Text(last, color = RiftMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { deleting = s }, modifier = Modifier.size(30.dp)) {
                            McIcon("pixi/Pixi_DeleteAgent.svg", 16.dp, tint = RiftMuted, description = "Удалить чат")
                        }
                    }
                }
            }
        }
    }

    if (showModels) {
        ModelPicker(activeModel.id, ::unlocked, onDismiss = { showModels = false }) { row ->
            model = row.id; AgentStore.setModel(context, row.id); showModels = false
        }
    }
    confirm?.let { (question, ask) ->
        ConfirmDialog(
            title = "Pixi хочет отправить сообщение",
            text = question,
            confirm = "Отправить",
            onConfirm = { ask.complete(true) },
            onDismiss = { ask.complete(false) }
        )
    }
    deleting?.let { target ->
        ConfirmDialog(
            title = "Удалить чат",
            text = "Чат с агентом ${target.name} и вся его история будут удалены с этого устройства.",
            confirm = "Удалить",
            onConfirm = {
                if (busy && target.id == currentId) stop()
                val rest = sessions.filterNot { it.id == target.id }.ifEmpty { listOf(AgentStore.fresh(0)) }
                sessions = rest
                if (currentId == target.id || rest.none { it.id == currentId }) currentId = rest.first().id
                AgentStore.save(context, rest); deleting = null
            },
            onDismiss = { deleting = null }
        )
    }
    if (showPlus) {
        ActionSheet(onDismiss = { showPlus = false }, actions = listOf(
            SheetAction("Файл", icon = "icons/uagent/attachFile.svg", subtitle = "Текстовый файл до 60 КБ") { pickFile.launch("*/*") },
            SheetAction("Изображение", icon = "icons/upload.svg", subtitle = if (activeModel.id == "pixi-2.0-lite" || activeModel.id == "pixi-2.0-pro") "До 4 изображений" else "Эта модель не видит изображения") { pickImage.launch("image/*") },
            SheetAction("Очистить диалог", icon = "pixi/Pixi_DeleteAgent.svg", danger = true, dividerBefore = true) { update(session.copy(messages = emptyList())) },
        ))
    }
    if (showContext) {
        val used = contextUsage(session.messages, input)
        ActionSheet(title = "Контекст · ${(used.total * 100 / CONTEXT_LIMIT).coerceAtMost(100)}% из 65K", onDismiss = { showContext = false }, actions = emptyList()) {
            listOf(
                "Система" to used.system, "Инструменты" to 0, "Сборка" to 0, "Сервер" to 0, "Мод" to 0,
                "Диалог" to used.dialog, "Свободно" to (CONTEXT_LIMIT - used.total).coerceAtLeast(0)
            ).forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
                    Text(label, color = RiftText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(formatTokens(value), color = RiftMuted, fontSize = 13.sp)
                }
            }
        }
    }
    if (showInfo) {
        AgentInfoSheet(
            session = session,
            onDismiss = { showInfo = false },
            onChange = { update(it) },
            onCopyId = { scope.launch { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(ClipData.newPlainText("id", session.id))) } },
            onDelete = { showInfo = false; deleting = session }
        )
    }
}

@Composable
private fun AgentBubble(msg: AgentMsg, session: AgentSession, streaming: Boolean) {
    if (msg.role == "user") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (msg.images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                msg.images.forEach { coil3.compose.AsyncImage(it, null, Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
            }
            Text(msg.text, color = RiftText, fontSize = 15.sp,
                modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)).background(RiftPanelRaised).padding(horizontal = 12.dp, vertical = 9.dp))
        }
        return
    }
    var showThink by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth()) {
        AgentHead(session.shape, session.color, 26.dp, thinking = streaming)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (msg.reasoning.isNotBlank()) {
                Text(if (showThink) "Скрыть размышления модели" else "Показать размышления модели", color = RiftMuted, fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showThink = !showThink }.padding(vertical = 2.dp))
                if (showThink) Text(msg.reasoning, color = RiftFaint, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
            AgentSteps(msg.steps)
            when {
                streaming && msg.text.isBlank() -> ThinkingDots()
                msg.error -> Text(msg.text, color = RiftDnd, fontSize = 15.sp, lineHeight = 21.sp)
                else -> AgentMarkdown(msg.text)
            }
        }
    }
}

@Composable
private fun ThinkingDots() {
    val t = rememberInfiniteTransition(label = "dots")
    val phase by t.animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "p")
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            val on = phase.toInt() == i
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (on) RiftText else RiftFaint))
        }
    }
}

@Composable
private fun ContextRing(fraction: Float, modifier: Modifier = Modifier) {
    val f = fraction.coerceIn(0f, 1f)
    val color = when {
        f > 0.9f -> RiftDnd
        f > 0.7f -> RiftIdle
        else -> RiftMuted
    }
    Canvas(modifier.size(20.dp)) {
        val stroke = 2.4.dp.toPx()
        drawCircle(RiftPanelRaised, style = Stroke(stroke))
        drawArc(color, -90f, 360f * f.coerceAtLeast(0.02f), false, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentInfoSheet(session: AgentSession, onDismiss: () -> Unit, onChange: (AgentSession) -> Unit, onCopyId: () -> Unit, onDelete: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var name by remember(session.id) { mutableStateOf(session.name) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, contentColor = RiftText, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentHead(session.shape, session.color, 56.dp)
                Spacer(Modifier.width(12.dp))
                if (editing) {
                    BasicTextField(name, { name = it.take(32) }, singleLine = true,
                        textStyle = TextStyle(color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold), cursorBrush = SolidColor(RiftRed),
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).padding(horizontal = 10.dp, vertical = 8.dp))
                    Spacer(Modifier.width(8.dp))
                    PillButton("Готово", primary = true) { onChange(session.copy(name = name.trim().ifBlank { session.name })); editing = false }
                } else {
                    Text(session.name, color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { editing = true }) { McIcon("icons/uagent/editAgentName.svg", 18.dp, tint = RiftMuted, description = "Изменить имя") }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Форма", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PIXI_SHAPES.forEach { s ->
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(if (s == session.shape) RiftPanelRaised else RiftPanelSoft)
                        .clickable { onChange(session.copy(shape = s)) }, contentAlignment = Alignment.Center) { AgentHead(s, session.color, 30.dp) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Цвет", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PIXI_COLORS.forEach { c ->
                    Box(Modifier.size(28.dp).clip(CircleShape).background(parseColor(c))
                        .border(2.dp, if (c.equals(session.color, true)) RiftText else Color.Transparent, CircleShape)
                        .clickable { onChange(session.copy(color = c)) })
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanelSoft).padding(3.dp)) {
                listOf("Активность", "Библиотека").forEachIndexed { i, label ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent)
                        .clickable { tab = i }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(label, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (tab == 0) {
                val asked = session.messages.count { it.role == "user" }
                val replies = session.messages.count { it.role == "assistant" && !it.error }
                Text(if (asked == 0) "Пока нет активности" else "Задач: $asked · Ответов: $replies", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                val shots = session.messages.flatMap { it.images }
                if (shots.isEmpty()) Text("Здесь появятся файлы и изображения из диалога", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    shots.forEach { coil3.compose.AsyncImage(it, null, Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                }
            }
            HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onCopyId(); onDismiss() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                McIcon("pixi/Pixi_CopyAgentID.svg", 18.dp, tint = RiftText); Spacer(Modifier.width(12.dp)); Text("Копировать ID агента", fontSize = 14.sp)
            }
            // Удаление — только мусоркой в списке чатов.
        }
    }
}

@Composable
private fun AccessGate(status: String, session: AgentSession, onApply: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    var form by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AgentHead(session.shape, session.color, 80.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            when (status) {
                "pending" -> "Заявка отправлена. Мы сообщим, когда агент станет доступен."
                "rejected" -> "Заявка отклонена. Можно отправить новую позже."
                else -> "Pixi Agent пока открыт по заявкам. Расскажите, для чего он вам нужен."
            },
            color = RiftText, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        if (status != "pending") {
            if (form) {
                BasicTextField(reason, { reason = it.take(1000) }, textStyle = TextStyle(color = RiftText, fontSize = 14.sp), cursorBrush = SolidColor(RiftRed),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(12.dp))
                Spacer(Modifier.height(10.dp))
                PillButton("Отправить заявку", primary = true, enabled = reason.trim().length >= 4) { onApply(reason.trim()) }
            } else PillButton("Подать заявку", primary = true) { form = true }
        }
    }
}

private data class ContextUse(val system: Int, val dialog: Int) { val total get() = system + dialog }

private fun contextUsage(messages: List<AgentMsg>, draft: String): ContextUse {
    val dialogChars = messages.sumOf { it.text.length } + draft.length
    return ContextUse(system = 2_400, dialog = (dialogChars / 3.2).toInt())
}

private fun formatTokens(v: Int): String = if (v >= 1000) "%.1fK".format(v / 1000f) else v.toString()

private fun encodeImage(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val scale = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
    val scaled = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
    val out = java.io.ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
    "image/jpeg" to Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}.getOrNull()

private fun readTextFile(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    var name = "файл"
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
    }
    val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.decodeToString() ?: return null
    name to text.take(60_000)
}.getOrNull()


/* --------------------------- Модели и текст --------------------------- */

/** Значок Pixi: квадрат и маленький квадрат в углу (launcherMark). */
@Composable
internal fun PixiMark(tone: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 16f
        drawRect(tone, size = Size(11 * u, 11 * u))
        drawRect(tone, topLeft = Offset(11 * u, 11 * u), size = Size(5 * u, 5 * u))
    }
}

@Composable
private fun TierBadge(row: PixiModel) {
    val ink = when (row.tier) { "Pro" -> Color(0xD9000000); "Ultra" -> Color(0xD9FFFFFF); else -> Color.White }
    Box(Modifier.heightIn(min = 18.dp).widthIn(min = 36.dp).clip(RoundedCornerShape(6.dp)).background(row.tone).padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center) {
        Text(row.tier, color = ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Выбор модели как uag2-model-menu: значок, плашка тарифа, семейство, замок или «Выбрана». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPicker(current: String, unlocked: (String) -> Boolean, onDismiss: () -> Unit, onPick: (PixiModel) -> Unit) {
    var hint by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, contentColor = RiftText, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 14.dp)) {
            Text("Модель", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
            PIXI_MODELS.forEach { row ->
                val locked = !unlocked(row.id)
                val on = row.id == current
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (on) Color(0x0DFFFFFF) else Color.Transparent)
                        .clickable { if (locked) hint = true else onPick(row) }
                        .padding(horizontal = 8.dp, vertical = 9.dp)
                        .alpha(if (locked) 0.55f else 1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PixiMark(row.tone, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    TierBadge(row)
                    Spacer(Modifier.width(8.dp))
                    Text(row.family, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    when {
                        locked -> McIcon("icons/lock.svg", 14.dp, tint = Color(0x8CFFFFFF), description = "Недоступна")
                        on -> Text("Выбрана", color = Color(0x59FFFFFF), fontSize = 14.sp)
                    }
                }
            }
            if (hint) Text("Эта модель сейчас недоступна публично. Она может быть открыта позже.", color = RiftMuted, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
        }
    }
}

/**
 * Ответ агента: абзацы с отступом, списки, **жирный** и `код`, как в пузыре MC-Messenger.
 * Склеенные при потоковой выдаче слова («слово.Слово») разделяются пробелом.
 */
@Composable
private fun AgentText(raw: String) {
    // Сначала делим по ``` — код не трогаем и не режем по пустым строкам.
    val parts = remember(raw) {
        raw.split("```").mapIndexed { i, chunk -> (i % 2 == 1) to chunk }.filter { it.second.isNotBlank() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { (isCode, chunk) ->
            if (isCode) {
                val code = (if (chunk.contains('\n')) chunk.substringAfter('\n') else chunk).trimEnd()
                Text(code, color = RiftText, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).horizontalScroll(rememberScrollState()).padding(10.dp))
            } else {
                chunk.split(Regex("\\n{2,}")).map { it.trim('\n').trimEnd() }.filter { it.isNotBlank() }.forEach { block ->
                    Text(inlineMarkdown(tidySpaces(block)), color = RiftText, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }
        }
    }
}

/** Ссылки, почта и пути: внутри них пробелы не вставляем. */
private val KEEP_TOKEN = Regex("""(?:https?://|www\.)\S+|\S+@\S+\.\S+|\S*[/\\]\S+""")

private val SPACE_RULES: List<Pair<Regex, String>> = listOf(
    // Русский: «слово.Слово», «слово,слово»
    Regex("([а-яё])([.!?…])([А-ЯЁ])") to "$1$2 $3",
    Regex("([а-яёА-ЯЁ])([,;:])([а-яёА-ЯЁ])") to "$1$2 $3",
    // Английский: «word.Word» (не трогаем e.g., U.S., .NET), «word,word», «note:Text»
    Regex("([a-z]{2,})([.!?])([A-Z][a-z])") to "$1$2 $3",
    Regex("([a-zA-Z]{2,})([,;])([a-zA-Z]{2,})") to "$1$2 $3",
    Regex("([a-zA-Z]{2,}):([A-Z][a-z])") to "$1: $2",
    // Стык языков: «word.Слово», «слово.Word», «word,слово»
    Regex("([a-zA-Z])([.!?,;:])([А-ЯЁа-яё])") to "$1$2 $3",
    Regex("([а-яёА-ЯЁ])([.!?,;:])([A-Za-z]{2,})") to "$1$2 $3",
    // Закрывающая скобка или кавычка перед словом: «(text)and» → «(text) and»
    Regex("([a-zA-Zа-яёА-ЯЁ]{2,}[)»”])([a-zA-Zа-яёА-ЯЁ]{2,})") to "$1 $2",
)

internal fun tidySpaces(raw: String): String {
    val clean = raw.replace('\u00A0', ' ').replace(Regex("[\u200B\u200C\u200D\uFEFF]"), "")
    // Части в `обратных кавычках` — это код, оставляем как есть.
    return clean.split('`').mapIndexed { i, part -> if (i % 2 == 1) part else fixPlain(part) }.joinToString("`")
}

private fun fixPlain(text: String): String {
    val out = StringBuilder()
    var last = 0
    KEEP_TOKEN.findAll(text).forEach { m ->
        out.append(applyRules(text.substring(last, m.range.first)))
        out.append(m.value)
        last = m.range.last + 1
    }
    out.append(applyRules(text.substring(last)))
    return out.toString()
}

private fun applyRules(text: String): String =
    SPACE_RULES.fold(text) { acc, (re, to) -> re.replace(acc, to) }

private fun inlineMarkdown(block: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val lines = block.lines()
    lines.forEachIndexed { li, lineRaw ->
        var line = lineRaw
        val bullet = Regex("^\\s*([-*•])\\s+").find(line)
        val heading = Regex("^#{1,4}\\s+").find(line)
        if (bullet != null) { append("•  "); line = line.substring(bullet.range.last + 1) }
        if (heading != null) line = line.substring(heading.range.last + 1)
        val start = length
        var i = 0
        while (i < line.length) {
            when {
                line.startsWith("**", i) && line.indexOf("**", i + 2) > i + 1 -> {
                    val end = line.indexOf("**", i + 2)
                    withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(line.substring(i + 2, end)) }
                    i = end + 2
                }
                line[i] == '`' && line.indexOf('`', i + 1) > i -> {
                    val end = line.indexOf('`', i + 1)
                    withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, background = Color(0x22FFFFFF))) { append(line.substring(i + 1, end)) }
                    i = end + 1
                }
                else -> { append(line[i]); i++ }
            }
        }
        if (heading != null) addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold), start, length)
        if (li < lines.lastIndex) append('\n')
    }
}
