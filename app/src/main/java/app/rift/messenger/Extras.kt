package app.rift.messenger

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.app.*
import android.content.*

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp



object RiftPrefs {
    private var store: SharedPreferences? = null
    var accent by mutableStateOf(Color(0xFFED4245))
        private set
    var snow by mutableStateOf(false)
        private set
    var animations by mutableStateOf(true)
        private set
    var notifications by mutableStateOf(true)
        private set
    /** Категории уведомлений: шестерёнка рядом с ползунком «Уведомления». */
    var notifMessages by mutableStateOf(true)
        private set
    var notifMentions by mutableStateOf(true)
        private set
    var notifNews by mutableStateOf(true)
        private set
    var notifCalls by mutableStateOf(true)
        private set
    /** Ветка чата под сценой голосового канала. */
    var voiceThread: Boolean = true
        set(v) { field = v; store?.edit()?.putBoolean("voice_thread", v)?.apply() }
    var uiSounds by mutableStateOf(true)
        private set
    var callSounds by mutableStateOf(true)
        private set
    var messageSounds by mutableStateOf(true)
        private set
    /** Масштаб интерфейса: 0.85…1.15, как ползунок «Масштаб интерфейса» в клиенте. */
    var uiScale by mutableStateOf(1f)
        private set
    var language by mutableStateOf("ru")
        private set
    /** dark | light | oled */
    var theme by mutableStateOf("dark")
    /** Оформление клиента: "rift" — как MC-Messenger, "social" — нижние вкладки Undefined Social. */
    var uiMode by mutableStateOf("rift")
        private set
    /** "" — без фона, "1".."8" — обои MC-Messenger, "img" / "video" — свой файл в filesDir. */
    var wallpaper by mutableStateOf("")
        private set
    var wallpaperBlur by mutableStateOf(true)
        private set

    fun init(context: Context) {
        val s = context.getSharedPreferences("rift_ui", Context.MODE_PRIVATE)
        store = s
        accent = Color(s.getInt("accent", accent.toArgb()))
        snow = s.getBoolean("snow", false)
        animations = s.getBoolean("animations", true)
        voiceThread = s.getBoolean("voice_thread", true)
        notifications = s.getBoolean("notifications", true)
        notifMessages = s.getBoolean("notif_messages", true)
        notifMentions = s.getBoolean("notif_mentions", true)
        notifNews = s.getBoolean("notif_news", true)
        notifCalls = s.getBoolean("notif_calls", true)
        uiSounds = s.getBoolean("ui_sounds", true)
        callSounds = s.getBoolean("call_sounds", true)
        messageSounds = s.getBoolean("message_sounds", true)
        uiScale = s.getFloat("ui_scale", 1f)
        language = s.getString("language", "ru") ?: "ru"
        theme = s.getString("theme", "dark") ?: "dark"
        uiMode = s.getString("ui_mode", "rift") ?: "rift"
        wallpaper = s.getString("wallpaper", "") ?: ""
        wallpaperBlur = s.getBoolean("wallpaper_blur", true)
    }

    fun pickScale(v: Float) { uiScale = v; store?.edit()?.putFloat("ui_scale", v)?.apply() }
    fun pickUiMode(v: String) { uiMode = v; store?.edit()?.putString("ui_mode", v)?.apply() }
    fun pickTheme(v: String) { theme = v; store?.edit()?.putString("theme", v)?.apply() }
    fun pickWallpaper(v: String) { wallpaper = v; store?.edit()?.putString("wallpaper", v)?.apply() }
    fun pickWallpaperBlur(v: Boolean) { wallpaperBlur = v; store?.edit()?.putBoolean("wallpaper_blur", v)?.apply() }
    fun pickLanguage(v: String) { language = v; store?.edit()?.putString("language", v)?.apply() }

    private var savedPosts: Set<String> = emptySet()

    fun isSavedPost(id: String): Boolean {
        if (savedPosts.isEmpty()) savedPosts = store?.getStringSet("saved_posts", emptySet())?.toSet().orEmpty()
        return id in savedPosts
    }

    fun toggleSavedPost(id: String): Boolean {
        val next = savedPosts.toMutableSet()
        val on = next.add(id)
        if (!on) next.remove(id)
        savedPosts = next
        store?.edit()?.putStringSet("saved_posts", next)?.apply()
        return on
    }

    fun pickAccent(color: Color) { accent = color; store?.edit()?.putInt("accent", color.toArgb())?.apply() }
    fun toggle(key: String, on: Boolean) {
        when (key) {
            "snow" -> snow = on; "animations" -> animations = on
            "ui_sounds" -> uiSounds = on; "call_sounds" -> callSounds = on; "message_sounds" -> messageSounds = on
            "notif_messages" -> notifMessages = on
            "notif_mentions" -> notifMentions = on
            "notif_news" -> notifNews = on
            "notif_calls" -> notifCalls = on
            else -> notifications = on
        }
        Sounds.ui(if (on) "toggle-on" else "toggle-off")
        store?.edit()?.putBoolean(key, on)?.apply()
    }
}

@Composable
fun Snow() {
    var elapsedMillis by remember { mutableLongStateOf(0L) }
    var previousFrame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { frameTime ->
                if (previousFrame != 0L) {
                    elapsedMillis += (frameTime - previousFrame).coerceIn(0L, 50L)
                }
                previousFrame = frameTime
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val elapsedSeconds = elapsedMillis / 1000f
        repeat(45) { i ->
            val cyclesPerSecond = 0.08f + (i % 5) * 0.018f
            val y = ((elapsedSeconds * cyclesPerSecond + i * 0.137f) % 1f) * size.height
            val x = (i * 0.6180339f % 1f) * size.width +
                kotlin.math.sin(elapsedMillis / 900f + i) * 14f
            drawCircle(Color.White.copy(alpha = 0.55f), (1.2f + i % 3) * density, Offset(x, y))
        }
    }
}

@Composable
fun SettingsScreen() {
    var picker by remember { mutableStateOf(false) }
    val colors = listOf(0xFFED4245, 0xFF5865F2, 0xFF3BA55D, 0xFFF0A020, 0xFFE662B7).map { Color(it) }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Настройки", fontSize = 24.sp)
        Text("Цвет акцента")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            colors.forEach { color ->
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(color)
                        .border(if (RiftPrefs.accent == color) 3.dp else 0.dp, Color.White, CircleShape)
                        .clickable { RiftPrefs.pickAccent(color) }
                )
            }
            Box(
                Modifier.size(40.dp).border(1.dp, Color.Gray, CircleShape).clip(CircleShape).clickable { picker = true },
                contentAlignment = Alignment.Center
            ) { Text("+", fontSize = 20.sp) }
        }
        SettingSwitch("Новогодний режим", RiftPrefs.snow) { RiftPrefs.toggle("snow", it) }
        SettingSwitch("Анимации интерфейса", RiftPrefs.animations) { RiftPrefs.toggle("animations", it) }
        SettingSwitch("Уведомления", RiftPrefs.notifications) { RiftPrefs.toggle("notifications", it) }
    }
    if (picker) ColorPicker { picker = false }
}

@Composable
private fun SettingSwitch(label: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, change)
    }
}

@Composable
private fun ColorPicker(close: () -> Unit) {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(RiftPrefs.accent.toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var saturation by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2].coerceAtLeast(0.3f)) }
    val color = Color.hsv(hue, saturation, value)
    val hex = "#%06X".format(color.toArgb() and 0xFFFFFF)
    AlertDialog(
        onDismissRequest = close,
        containerColor = RiftPanel,
        title = { Text("Свой цвет", color = RiftText, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(color))
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    Column {
                        Text(hex, color = RiftText, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Цвет акцента", color = RiftMuted, fontSize = 12.sp)
                    }
                }
                Text("Оттенок", color = RiftMuted, fontSize = 12.sp)
                GradientSlider(hue / 360f, { hue = it * 360f }, (0..6).map { Color.hsv((it * 60f) % 360f, 1f, 1f) }, Color.hsv(hue, 1f, 1f))
                Text("Насыщенность", color = RiftMuted, fontSize = 12.sp)
                GradientSlider(saturation, { saturation = it }, listOf(Color.hsv(hue, 0f, value), Color.hsv(hue, 1f, value)), color)
                Text("Яркость", color = RiftMuted, fontSize = 12.sp)
                GradientSlider((value - 0.3f) / 0.7f, { value = 0.3f + it * 0.7f }, listOf(Color.hsv(hue, saturation, 0.3f), Color.hsv(hue, saturation, 1f)), color)
            }
        },
        confirmButton = { TextButton({ RiftPrefs.pickAccent(color); close() }) { Text("Выбрать", color = color) } },
        dismissButton = { TextButton(close) { Text("Отмена", color = RiftMuted) } }
    )
}

/** Ползунок с цветной дорожкой: видно, какой цвет получится в каждой точке. */
@Composable
private fun GradientSlider(fraction: Float, onChange: (Float) -> Unit, colors: List<Color>, thumb: Color) {
    val f = fraction.coerceIn(0f, 1f)
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> change.consume(); onChange((change.position.x / size.width).coerceIn(0f, 1f)) }
            }
    ) {
        val r = size.height / 2f
        val trackH = 12.dp.toPx()
        val top = (size.height - trackH) / 2f
        drawRoundRect(androidx.compose.ui.graphics.Brush.horizontalGradient(colors, startX = r, endX = size.width - r),
            topLeft = androidx.compose.ui.geometry.Offset(0f, top), size = androidx.compose.ui.geometry.Size(size.width, trackH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackH / 2f))
        val cx = r + f * (size.width - 2 * r)
        val center = androidx.compose.ui.geometry.Offset(cx, size.height / 2f)
        drawCircle(Color.White, r - 1.dp.toPx(), center)
        drawCircle(thumb, r - 4.dp.toPx(), center)
    }
}

@Composable
internal fun AccentPicker(close: () -> Unit) = ColorPicker(close)
