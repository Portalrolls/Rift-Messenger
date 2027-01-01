package app.rift.messenger

import android.app.*
import android.content.*
import android.graphics.Bitmap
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
import coil3.size.Size
import coil3.transform.Transformation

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

    fun init(context: Context) {
        val s = context.getSharedPreferences("rift_ui", Context.MODE_PRIVATE)
        store = s
        accent = Color(s.getInt("accent", accent.toArgb()))
        snow = s.getBoolean("snow", false)
        animations = s.getBoolean("animations", true)
        notifications = s.getBoolean("notifications", true)
    }

    fun pickAccent(color: Color) { accent = color; store?.edit()?.putInt("accent", color.toArgb())?.apply() }
    fun toggle(key: String, on: Boolean) {
        when (key) { "snow" -> snow = on; "animations" -> animations = on; else -> notifications = on }
        store?.edit()?.putBoolean(key, on)?.apply()
    }
}

fun notifyMessage(context: Context, title: String, text: String) {
    if (!RiftPrefs.notifications) return
    val manager = context.getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled()) return
    manager.createNotificationChannel(NotificationChannel("messages", "Сообщения", NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )
    manager.notify(
        title.hashCode(),
        Notification.Builder(context, "messages").setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).build()
    )
}

/** Cuts the face and hat layer out of a Minecraft skin texture; other images pass through. */
class HeadTransformation : Transformation() {
    override val cacheKey = "minecraft-head"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        if (input.width != 64 || (input.height != 64 && input.height != 32)) return input
        val out = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint().apply { isFilterBitmap = false }
        val target = android.graphics.Rect(0, 0, 128, 128)
        canvas.drawBitmap(input, android.graphics.Rect(8, 8, 16, 16), target, paint)
        canvas.drawBitmap(input, android.graphics.Rect(40, 8, 48, 16), target, paint)
        return out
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
