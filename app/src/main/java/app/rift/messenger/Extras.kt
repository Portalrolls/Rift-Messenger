package app.rift.messenger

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

    fun init(context: Context) {
        val s = context.getSharedPreferences("rift_ui", Context.MODE_PRIVATE)
        store = s
        accent = Color(s.getInt("accent", accent.toArgb()))
        snow = s.getBoolean("snow", false)
        animations = s.getBoolean("animations", true)
        notifications = s.getBoolean("notifications", true)
        uiSounds = s.getBoolean("ui_sounds", true)
        callSounds = s.getBoolean("call_sounds", true)
        messageSounds = s.getBoolean("message_sounds", true)
        uiScale = s.getFloat("ui_scale", 1f)
        language = s.getString("language", "ru") ?: "ru"
    }

    fun pickScale(v: Float) { uiScale = v; store?.edit()?.putFloat("ui_scale", v)?.apply() }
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
            else -> notifications = on
        }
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
    var value by remember { mutableFloatStateOf(start[2]) }
    val color = Color.hsv(hue, saturation, value)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Свой цвет") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).background(color))
                Text("Оттенок"); Slider(hue, { hue = it }, valueRange = 0f..360f)
                Text("Насыщенность"); Slider(saturation, { saturation = it })
                Text("Яркость"); Slider(value, { value = it }, valueRange = 0.3f..1f)
            }
        },
        confirmButton = { TextButton({ RiftPrefs.pickAccent(color); close() }) { Text("Выбрать") } },
        dismissButton = { TextButton(close) { Text("Отмена") } }
    )
}

@Composable
internal fun AccentPicker(close: () -> Unit) = ColorPicker(close)
