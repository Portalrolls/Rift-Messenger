package app.rift.messenger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import app.rift.messenger.data.MessengerRealtime
import app.rift.messenger.data.Parse
import app.rift.messenger.security.TokenVault

/**
 * Фоновая связь: пока приложение свернуто, Android обрывает поток событий Activity,
 * и сообщения перестают приходить. Этот сервис держит свой поток MC-Messenger
 * и показывает уведомления о личных сообщениях и упоминаниях.
 */
class BackgroundSync : Service() {
    /** Что знает приложение о беседах: ставит ViewModel, чтобы сервис не гадал. */
    data class Snapshot(
        val meId: String? = null,
        val myNames: List<String> = emptyList(),
        val direct: Set<String> = emptySet(),
        val titles: Map<String, String> = emptyMap(),
        val names: Map<String, String> = emptyMap(),
        val muted: Set<String> = emptySet()
    )

    private var stream: MessengerRealtime? = null
    private val main = Handler(Looper.getMainLooper())
    private var retry = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        // Старый канал мог остаться с повышенной важностью (её нельзя понизить) — удаляем его.
        runCatching { nm?.deleteNotificationChannel("rift_background") }
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Фоновая связь", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Служебная: держит соединение, когда приложение свернуто. Можно скрыть в настройках системы"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        })
        val open = PendingIntent.getActivity(this, 7, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle("Rift Messenger")
            // Служебное уведомление с пустым текстом выглядело как «пустое сообщение».
            .setContentText("Фоновая связь активна: сообщения и упоминания приходят вовремя")
            .setStyle(Notification.BigTextStyle().bigText("Фоновая связь активна: Rift держит соединение, пока приложение свёрнуто, и показывает сообщения и упоминания"))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED) }
            .build()
        // Уже запущен — уведомление не пересоздаём, чтобы оно не всплывало при каждом возврате.
        if (running && stream != null) return START_STICKY
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
            else startForeground(ID, n)
        }.onFailure { stopSelf(); return START_NOT_STICKY }
        running = true
        if (stream == null) connect()
        return START_STICKY
    }

    private fun connect() {
        val token = TokenVault(this).readToken().orEmpty()
        if (token.isBlank() || !RiftPrefs.notifications) { stopSelf(); return }
        val s = MessengerRealtime()
        stream = s
        s.connect(token,
            onEvent = { name, payload -> retry = 0; if (name == "message") onMessage(payload) },
            onFailure = {
                stream = null
                retry = (retry + 1).coerceAtMost(6)
                main.postDelayed({ if (running && stream == null) connect() }, 2_000L * retry)
            },
            onUnauthorized = { stream = null; stopSelf() })
    }

    private fun onMessage(payload: com.google.gson.JsonObject) {
        // Когда приложение на экране, уведомления показывает оно само.
        if (appVisible) return
        val snap = snapshot
        val nested = payload.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
        val m = Parse.message(nested ?: payload, snap.meId) ?: return
        if (m.senderId != null && m.senderId == snap.meId) return
        val conversationId = m.conversationId ?: payload.get("conversationId")?.takeIf { it.isJsonPrimitive }?.asString
        val channelId = m.channelId ?: payload.get("channelId")?.takeIf { it.isJsonPrimitive }?.asString
        if (channelId != null && channelId in snap.muted) return
        val body = m.body.orEmpty()
        val lower = body.lowercase()
        val mentioned = snap.myNames.any { lower.contains("@" + it.lowercase()) } ||
            lower.contains("@everyone") || lower.contains("@here") ||
            (m.replyTo?.senderId != null && m.replyTo.senderId == snap.meId)
        val direct = conversationId != null && conversationId in snap.direct ||
            channelId == null && (conversationId == null || conversationId !in snap.titles)
        if (!direct && !mentioned) return
        val sender = m.senderId?.let { snap.names[it] } ?: m.senderUsername ?: "Сообщение"
        val title = if (direct) "Личное сообщение" else (conversationId?.let { snap.titles[it] } ?: "Сервер")
        val text = when {
            m.attachment != null && body.isBlank() -> if (m.attachment.isImage) "Изображение" else "Вложение: " + (m.attachment.name ?: "файл")
            body.startsWith("[[sticker:") -> "Стикер"
            body.isBlank() -> "Новое сообщение"
            else -> body.take(300)
        }.let { "$sender: $it" }
        Notifications.show(this, if (direct) Notifications.MESSAGES else Notifications.MENTIONS, title, text,
            key = "conv_" + (conversationId ?: sender), conversationId = conversationId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        stream?.close(); stream = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "rift_background_quiet"
        private const val ID = 4107
        @Volatile var running = false
        @Volatile var appVisible = true
        @Volatile var snapshot = Snapshot()

        fun start(context: Context) {
            if (!RiftPrefs.notifications || TokenVault(context).readToken().isNullOrBlank()) { stop(context); return }
            runCatching { context.startForegroundService(Intent(context, BackgroundSync::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, BackgroundSync::class.java)) }
        }
    }
}
