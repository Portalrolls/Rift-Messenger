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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
    PixiModel("pixi-2.0-lite", "Lite", "Pixi 2.0", Color(0xFF3EC98A)),
    PixiModel("pixi-2.0-pro", "Pro", "Pixi 2.0", Color(0xFF3B93F0)),
    PixiModel("pixi-2.0-ultra", "Ultra", "Pixi 2.0", Color(0xFF8B5CF6)),
    PixiModel("pixi-2.1-flash", "Flash", "Pixi 2.1", Color(0xFFF0B429)),
)

internal val PIXI_SHAPES = listOf("cercle", "galet", "squircle", "capsule", "triangle", "hexagone", "nuage", "goutte")
internal val PIXI_COLORS = listOf(
    "#8b5e3c", "#e8483f", "#f08a24", "#f0b429", "#3ecf8e", "#2fbfa0",
    "#3b93f0", "#8b5cf6", "#e152b0", "#a3a3a3", "#f1efe9"
)

internal data class AgentMsg(val role: String, val text: String, val images: List<String> = emptyList(), val reasoning: String = "", val error: Boolean = false)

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
                        AgentMsg(m.optString("role"), m.optString("text"), reasoning = m.optString("reasoning"), error = m.optBoolean("error"))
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
                msgs.put(JSONObject().put("role", m.role).put("text", m.text).put("reasoning", m.reasoning).put("error", m.error))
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

    /** Поток ответа: onDelta получает накопленный текст. Возвращает итог или ошибку. */
    suspend fun chat(
        model: String,
        history: List<AgentMsg>,
        images: List<Pair<String, String>>,
        onDelta: (text: String, reasoning: String) -> Unit,
    ): Result<AgentMsg> = withContext(Dispatchers.IO) {
        runCatching {
            val messages = JSONArray()
            history.filter { !it.error && it.text.isNotBlank() }.takeLast(24).forEach { m ->
                val row = JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", m.text)
                messages.put(row)
            }
            if (images.isNotEmpty() && messages.length() > 0) {
                val last = messages.getJSONObject(messages.length() - 1)
                val arr = JSONArray()
                images.forEach { (mime, data) -> arr.put(JSONObject().put("mime", mime).put("data", data)) }
                last.put("images", arr)
            }
            val payload = JSONObject().put("messages", messages).put("clientVersion", CLIENT_VERSION).put("model", model)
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
                    val (t, r) = presentAnswer(o?.optString("reply").orEmpty(), o?.optString("reasoning").orEmpty())
                    return@use AgentMsg("assistant", t.ifBlank { "Агент не ответил" }, reasoning = r)
                }
                val text = StringBuilder()
                val think = StringBuilder()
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
                            text.append(ev.optString("text"))
                            think.append(ev.optString("reasoning"))
                            val (t, r) = presentAnswer(text.toString(), think.toString())
                            onDelta(t, r)
                        }
                        "done" -> done = ev
                        "error" -> failed = ev.optString("error", "Ошибка агента")
                    }
                }
                if (failed.isNotBlank()) error(failed)
                val live = stripTags(text.toString())
                val final = stripTags(done?.optString("reply").orEmpty())
                val settled = when {
                    live.isBlank() -> final
                    final.isBlank() || live.startsWith(final) -> live
                    final.startsWith(live) -> final
                    else -> live
                }
                val reason = listOf(done?.optString("reasoning").orEmpty(), think.toString()).maxByOrNull { it.length }.orEmpty()
                val (t, r) = presentAnswer(settled, reason)
                AgentMsg("assistant", t.ifBlank { "Агент не ответил. Попробуйте ещё раз." }, reasoning = r.take(8000))
            }
        }
    }
}

/** Убирает <think>…</think> и служебные теги инструментов из текста модели. */
private fun stripTags(raw: String): String = raw
    .replace(Regex("(?s)<think>.*?(</think>|$)"), "")
    .replace(Regex("(?s)<tool_call>.*?(</tool_call>|$)"), "")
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

private fun shapePath(shape: String, size: Size): Path {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = size.minDimension / 2f * 0.92f
    val path = Path()
    fun radial(fn: (Double) -> Double) {
        val steps = 96
        for (i in 0..steps) {
            val a = i / steps.toDouble() * 2 * PI
            val k = fn(a).toFloat() * r
            val x = cx + cos(a).toFloat() * k
            val y = cy + sin(a).toFloat() * k
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }
    when (shape) {
        "galet" -> radial { a -> (1 + 0.075 * cos(2 * a + 0.5) + 0.035 * cos(3 * a + 2.1)) / 1.1 }
        "squircle" -> radial { a ->
            val c = Math.abs(cos(a)); val s = Math.abs(sin(a)); val n = 4.2
            Math.pow(Math.pow(c, n) + Math.pow(s, n), -1 / n) / 1.19
        }
        "capsule" -> path.addRoundRect(androidx.compose.ui.geometry.RoundRect(cx - r, cy - r * 0.62f, cx + r, cy + r * 0.62f, r * 0.62f, r * 0.62f))
        "triangle" -> radial { a ->
            val n = 3; val seg = 2 * PI / n; val t = ((a + PI / 2) % seg + seg) % seg - seg / 2
            (cos(PI / n) / cos(t)).coerceAtMost(1.0) * 0.98 + 0.02 * cos(3 * (a + PI / 2))
        }
        "hexagone" -> radial { a ->
            val n = 6; val seg = 2 * PI / n; val t = (a % seg + seg) % seg - seg / 2
            (cos(PI / n) / cos(t)) * 0.97
        }
        "nuage" -> radial { a -> 0.86 + 0.1 * cos(5 * a - 0.6) + 0.04 * sin(a) }
        "goutte" -> radial { a -> 0.78 + 0.2 * -sin(a) * (if (sin(a) < 0) 1.0 else 0.35) }
        else -> path.addOval(androidx.compose.ui.geometry.Rect(cx - r, cy - r, cx + r, cy + r))
    }
    return path
}

/** Голова агента с глазами: анимация моргания и «дыхания» как у bloub. */
@Composable
internal fun AgentHead(shape: String, color: String, size: Dp, modifier: Modifier = Modifier, thinking: Boolean = false) {
    val body = parseColor(color, Color(0xFFE8483F))
    val light = (body.red * 0.299f + body.green * 0.587f + body.blue * 0.114f) > 0.72f
    val eye = if (light) Color(0xFF17171A) else Color(0xFF111114)
    val transition = rememberInfiniteTransition(label = "head")
    val blink by transition.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes { durationMillis = 4200; 1f at 0; 1f at 3900; 0.1f at 4020; 1f at 4200 }),
        label = "blink"
    )
    val look by transition.animateFloat(
        -1f, 1f,
        infiniteRepeatable(tween(if (thinking) 900 else 3600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "look"
    )
    Canvas(modifier.size(size)) {
        drawPath(shapePath(shape, this.size), body)
        val w = this.size.width
        val ew = w * 0.085f
        val eh = w * 0.2f * blink
        val dx = look * w * 0.035f
        val y = this.size.height * 0.46f
        listOf(0.37f, 0.63f).forEach { fx ->
            drawRoundRect(eye, topLeft = Offset(w * fx - ew / 2 + dx, y - eh / 2), size = Size(ew, eh.coerceAtLeast(w * 0.02f)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(ew / 2, ew / 2))
        }
    }
}

/* ------------------------------- Экран -------------------------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixiAgentScreen(myName: String, onBack: () -> Unit) {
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
        live = AgentMsg("assistant", "")
        job = scope.launch {
            val result = PixiApi.chat(activeModel.id, history, images) { t, r -> scope.launch { live = AgentMsg("assistant", t, reasoning = r) } }
            val reply = result.getOrElse { AgentMsg("assistant", it.message ?: "Не удалось получить ответ", error = true) }
            val fresh = sessions.firstOrNull { it.id == base.id } ?: base
            update(fresh.copy(messages = fresh.messages + reply))
            live = null
            busy = false
        }
    }

    fun stop() {
        job?.cancel()
        val partial = live
        if (partial != null) {
            val fresh = sessions.firstOrNull { it.id == currentId } ?: session
            update(fresh.copy(messages = fresh.messages + AgentMsg("assistant", partial.text.ifBlank { "Остановил." })))
        }
        live = null; busy = false
    }

    Box(Modifier.fillMaxSize().background(RiftBg)) {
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
            LaunchedEffect(rows.size, live?.text?.length) { if (rows.isNotEmpty()) list.animateScrollToItem(rows.size) }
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
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(activeModel.tone))
                        Spacer(Modifier.width(6.dp))
                        Text(activeModel.tier, color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                        .clickable { currentId = s.id; showList = false }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        AgentHead(s.shape, s.color, 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            val last = s.messages.lastOrNull { it.text.isNotBlank() }?.text ?: "Нет сообщений"
                            Text(last, color = RiftMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showModels) {
        ActionSheet(title = "Модель", onDismiss = { showModels = false }, actions = PIXI_MODELS.map { row ->
            val locked = !unlocked(row.id)
            SheetAction(
                label = "${row.tier} · ${row.family}",
                subtitle = when {
                    locked -> "Эта модель сейчас недоступна публично. Она может быть открыта позже"
                    row.id == activeModel.id -> "Выбрана"
                    row.id == PIXI_MODELS[0].id -> "Бесплатно"
                    else -> "Доступна по вашему аккаунту"
                },
                icon = if (locked) "icons/lock.svg" else null,
            ) { if (!locked) { model = row.id; AgentStore.setModel(context, row.id) } }
        })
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
            onDelete = {
                val rest = sessions.filterNot { it.id == session.id }.ifEmpty { listOf(AgentStore.fresh(0)) }
                sessions = rest; currentId = rest.first().id; AgentStore.save(context, rest); showInfo = false
            }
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
            when {
                streaming && msg.text.isBlank() -> ThinkingDots()
                else -> Text(msg.text, color = if (msg.error) RiftDnd else RiftText, fontSize = 15.sp, lineHeight = 21.sp)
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
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onDelete() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                McIcon("pixi/Pixi_DeleteAgent.svg", 18.dp, tint = RiftDnd); Spacer(Modifier.width(12.dp)); Text("Удалить агента", color = RiftDnd, fontSize = 14.sp)
            }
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
