package app.rift.messenger

import android.content.ContentValues
import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

// ───────────── Голосовые сообщения ─────────────

/** Один активный плеер на всё приложение: запуск нового останавливает предыдущий. */
private object VoiceBus {
    var player: MediaPlayer? = null
    var ownerId by mutableStateOf<String?>(null)
    fun stop() { runCatching { player?.release() }; player = null; ownerId = null }
}

internal fun looksLikeVoice(name: String?, mime: String?): Boolean =
    mime?.startsWith("audio/") == true || name?.let { Regex("^voice[_-]", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true ||
        name?.lowercase()?.let { n -> listOf(".m4a", ".ogg", ".opus", ".mp3", ".wav", ".aac").any { n.endsWith(it) } } == true

private fun fmt(ms: Int): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

/** Плеер как в MC-Messenger: кнопка, волна в цвете акцента с прогрессом, перемотка касанием, время. */
@Composable
internal fun VoicePlayer(id: String, url: String) {
    val context = LocalContext.current
    val mine = VoiceBus.ownerId == id
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Волна: стабильная по id сообщения (расшифровка файла на телефоне ради рисунка не нужна).
    val bars = remember(id) {
        val r = java.util.Random(id.hashCode().toLong())
        FloatArray(40) { i -> (0.25f + 0.55f * r.nextFloat() * (0.6f + 0.4f * kotlin.math.sin(i * 0.45f).let { it * it })).coerceIn(0.15f, 1f) }
    }
    LaunchedEffect(mine) { if (!mine) { playing = false; if (position >= duration) position = 0 } }
    LaunchedEffect(playing, mine) {
        while (playing && mine) {
            VoiceBus.player?.let { p -> runCatching { position = p.currentPosition; if (duration <= 0) duration = p.duration } }
            delay(50)
        }
    }
    DisposableEffect(id) { onDispose { if (VoiceBus.ownerId == id) VoiceBus.stop() } }
    fun start() {
        val p = VoiceBus.player
        if (mine && p != null) { p.start(); playing = true; return }
        VoiceBus.stop()
        loading = true; failed = false
        val mp = MediaPlayer()
        VoiceBus.player = mp; VoiceBus.ownerId = id
        runCatching {
            mp.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(context, android.net.Uri.parse(url), app.rift.messenger.security.TokenVault.currentToken()?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap())
            mp.setOnPreparedListener { duration = it.duration; loading = false; if (position in 1 until duration) it.seekTo(position); it.start(); playing = true }
            mp.setOnCompletionListener { playing = false; position = 0 }
            mp.setOnErrorListener { _, _, _ -> loading = false; playing = false; failed = true; true }
            mp.prepareAsync()
        }.onFailure { loading = false; failed = true; VoiceBus.stop() }
    }
    Row(Modifier.widthIn(min = 220.dp, max = 300.dp).clip(RoundedCornerShape(18.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(18.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(RiftRed).clickable {
            if (playing) { runCatching { VoiceBus.player?.pause() }; playing = false } else start()
        }, contentAlignment = Alignment.Center) {
            if (loading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
            else PlayPauseGlyph(playing, 13.dp, Color.White)
        }
        Spacer(Modifier.width(10.dp))
        val progress = if (duration > 0) position.toFloat() / duration else 0f
        val accent = RiftRed; val idle = RiftMuted.copy(alpha = 0.35f)
        Canvas(Modifier.weight(1f).height(28.dp).pointerInput(id) {
            detectTapGestures { o ->
                val f = (o.x / size.width).coerceIn(0f, 1f)
                if (duration > 0) { position = (f * duration).toInt(); if (mine) runCatching { VoiceBus.player?.seekTo(position) } }
            }
        }) {
            val n = bars.size; val slot = size.width / n; val bw = (slot * 0.55f).coerceAtLeast(2f)
            for (i in 0 until n) {
                val h = (bars[i] * (size.height - 4f)).coerceAtLeast(3f)
                drawRoundRect(if ((i + 0.5f) / n <= progress) accent else idle, Offset(i * slot, (size.height - h) / 2f), Size(bw, h), CornerRadius(bw / 2f))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(if (failed) "—" else fmt(if (playing || position > 0) position else duration), color = RiftMuted, fontSize = 11.sp)
    }
}

@Composable
private fun PlayPauseGlyph(playing: Boolean, size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        if (playing) {
            val w = this.size.width * 0.3f
            drawRoundRect(color, Offset(0f, 0f), Size(w, this.size.height), CornerRadius(w / 2))
            drawRoundRect(color, Offset(this.size.width - w, 0f), Size(w, this.size.height), CornerRadius(w / 2))
        } else {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(this@Canvas.size.width * 0.12f, 0f); lineTo(this@Canvas.size.width, this@Canvas.size.height / 2f)
                lineTo(this@Canvas.size.width * 0.12f, this@Canvas.size.height); close()
            }
            drawPath(p, color)
        }
    }
}

// ───────────── Галерея ─────────────

internal class GalleryItem(val messageId: String, val url: String, val name: String?, val canDelete: Boolean)

@Composable
private fun Chevron(left: Boolean, color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val s = this.size
        val x0 = if (left) s.width * 0.7f else s.width * 0.3f
        val x1 = if (left) s.width * 0.3f else s.width * 0.7f
        drawLine(color, Offset(x0, 0f), Offset(x1, s.height / 2), 2.2.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(x1, s.height / 2), Offset(x0, s.height), 2.2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun DownloadGlyph(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val s = this.size; val w = 2.dp.toPx()
        drawLine(color, Offset(s.width / 2, 0f), Offset(s.width / 2, s.height * 0.62f), w, StrokeCap.Round)
        drawLine(color, Offset(s.width * 0.25f, s.height * 0.4f), Offset(s.width / 2, s.height * 0.65f), w, StrokeCap.Round)
        drawLine(color, Offset(s.width * 0.75f, s.height * 0.4f), Offset(s.width / 2, s.height * 0.65f), w, StrokeCap.Round)
        drawLine(color, Offset(s.width * 0.1f, s.height * 0.92f), Offset(s.width * 0.9f, s.height * 0.92f), w, StrokeCap.Round)
    }
}

@Composable
private fun Dots(count: Int, current: Int, light: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val on = i == current
            val w by animateDpAsState(if (on) 14.dp else 6.dp, label = "dot")
            val a by animateFloatAsState(if (on) 1f else 0.45f, label = "dotA")
            Box(Modifier.height(6.dp).width(w).clip(CircleShape).background((if (on) RiftRed else if (light) Color.White else RiftMuted).copy(alpha = a)))
        }
    }
}

/** Несколько фото подряд — одна карусель: свайп, стрелки, точки; касание открывает просмотр. */
@Composable
internal fun GalleryCarousel(items: List<GalleryItem>, onOpen: (Int) -> Unit) {
    val pager = rememberPagerState { items.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(280.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanel)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { items[it].messageId }) { page ->
                AsyncImage(items[page].url, tr("Изображение"), Modifier.fillMaxSize().clickable { onOpen(page) }, contentScale = ContentScale.Crop)
            }
            if (pager.currentPage > 0) ArrowButton(true, Modifier.align(Alignment.CenterStart).padding(6.dp)) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
            if (pager.currentPage < items.size - 1) ArrowButton(false, Modifier.align(Alignment.CenterEnd).padding(6.dp)) { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("${pager.currentPage + 1} / ${items.size}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(6.dp))
        Dots(items.size, pager.currentPage, light = false)
    }
}

@Composable
private fun ArrowButton(left: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Chevron(left, Color.White)
    }
}

/** Полноэкранный просмотр: листание, масштаб щипком, скачивание и удаление с выбором «одно / все». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryViewer(items: List<GalleryItem>, start: Int, onDelete: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    var zoomed by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { delay(1800); toast = null } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { items[it].messageId }) { page ->
                ZoomableImage(items[page].url, active = page == pager.currentPage, onZoom = { zoomed = it })
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) { Chevron(true, Color.White) }
                Text(if (items.size > 1) "${pager.currentPage + 1} / ${items.size}" else "", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { if (items.size > 1) sheet = "save" else scope.launch { toast = saveImages(context, listOf(items[pager.currentPage])) } },
                    contentAlignment = Alignment.Center) { DownloadGlyph(Color.White) }
                if (items.any { it.canDelete }) Box(Modifier.size(40.dp).clip(CircleShape).clickable { sheet = "delete" }, contentAlignment = Alignment.Center) {
                    McIcon("newchatV2/delete.svg", 20.dp, tint = RiftDnd, description = tr("Удалить"))
                }
            }
            if (items.size > 1) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp)) { Dots(items.size, pager.currentPage, light = true) }
            toast?.let {
                Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 48.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(it, color = RiftText, fontSize = 13.sp)
                }
            }
        }
        sheet?.let { mode ->
            val cur = items[pager.currentPage]
            val deletable = items.filter { it.canDelete }
            ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = RiftPanel, dragHandle = null) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode == "save") {
                        SheetRow(tr("Скачать 1 выбранное фото")) { sheet = null; scope.launch { toast = saveImages(context, listOf(cur)) } }
                        SheetRow(photoCount("Скачать", items.size)) { sheet = null; scope.launch { toast = saveImages(context, items) } }
                    } else {
                        if (cur.canDelete) SheetRow(tr("Удалить 1 выбранное фото"), danger = true) { sheet = null; onDelete(listOf(cur.messageId)); onDismiss() }
                        if (deletable.size > 1) SheetRow(photoCount("Удалить", deletable.size), danger = true) { sheet = null; onDelete(deletable.map { it.messageId }); onDismiss() }
                    }
                    PillButton("Отмена", modifier = Modifier.fillMaxWidth()) { sheet = null }
                }
            }
        }
    }
}

private fun photoCount(verb: String, n: Int): String {
    if (RiftPrefs.language == "en") return "${if (verb == "Скачать") "Download" else "Delete"} $n photos"
    val word = when { n % 10 == 1 && n % 100 != 11 -> "фото"; else -> "фото" }
    return "$verb $n $word"
}

@Composable
private fun SheetRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised).clickable(onClick = onClick).padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (danger) RiftDnd else RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ZoomableImage(url: String, active: Boolean, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(active) { if (!active) { scale = 1f; offset = Offset.Zero } }
    Box(Modifier.fillMaxSize()
        .pointerInput(url) {
            detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero; onZoom(false) } else { scale = 2.5f; onZoom(true) } })
        }
        .pointerInput(url) {
            // Жест масштаба обрабатываем только двумя пальцами или при увеличении, чтобы свайп листал страницы.
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.size < 2 && scale <= 1f) continue
                    val zoom = e.calculateZoom()
                    val pan = e.calculatePan()
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                    onZoom(scale > 1f)
                    e.changes.forEach { it.consume() }
                }
            }
        }, contentAlignment = Alignment.Center) {
        AsyncImage(url, null, Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }, contentScale = ContentScale.Fit)
    }
}

private val saveHttp by lazy { OkHttpClient() }

/** Сохраняет фото в «Изображения/Rift» через MediaStore. Возвращает текст для подсказки. */
private suspend fun saveImages(context: Context, items: List<GalleryItem>): String = withContext(Dispatchers.IO) {
    var ok = 0
    items.forEachIndexed { i, it ->
        runCatching {
            val req = Request.Builder().url(it.url).apply {
                app.rift.messenger.security.TokenVault.currentToken()?.let { t -> header("Authorization", "Bearer $t") }
            }.build()
            saveHttp.newCall(req).execute().use { r ->
                check(r.isSuccessful)
                val mime = r.header("Content-Type")?.substringBefore(';')?.takeIf { m -> m.startsWith("image/") } ?: "image/jpeg"
                val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; else -> "jpg" }
                val name = "rift_${System.currentTimeMillis()}_$i.$ext"
                val bytes = r.body!!.bytes()
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime)
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Rift")
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                    context.contentResolver.openOutputStream(uri)!!.use { o -> o.write(bytes) }
                } else {
                    val dir = java.io.File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Rift").apply { mkdirs() }
                    java.io.File(dir, name).writeBytes(bytes)
                }
                ok++
            }
        }
    }
    when { ok == 0 -> tr("Не удалось выполнить действие"); ok == 1 -> tr("Фото сохранено"); else -> tr("Фото сохранены") }
}
