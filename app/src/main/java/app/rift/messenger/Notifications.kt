package app.rift.messenger

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Уведомления Rift. Каналы создаются один раз при старте процесса, чтобы их было
 * видно в настройках системы до первого сообщения.
 */
object Notifications {
    const val MESSAGES = "messages"
    const val MENTIONS = "mentions"
    const val NEWS = "news"
    const val CALLS = "calls"

    const val EXTRA_CONVERSATION = "rift.conversation"
    const val EXTRA_TAB = "rift.tab"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        listOf(
            NotificationChannel(MESSAGES, "Сообщения", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Личные сообщения и беседы MC-Messenger"
            },
            NotificationChannel(MENTIONS, "Упоминания", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Упоминания @ник, @everyone и @here на серверах"
            },
            NotificationChannel(NEWS, "Новости", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Новые публикации в «Новостях» и от MC-Messenger"
            },
            NotificationChannel(CALLS, "Звонки", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Входящие звонки"
            }
        ).forEach(manager::createNotificationChannel)
    }

    /** Категория включена в шестерёнке рядом с «Уведомления»? */
    fun categoryEnabled(channel: String): Boolean = when (channel) {
        MESSAGES -> RiftPrefs.notifMessages
        MENTIONS -> RiftPrefs.notifMentions
        NEWS -> RiftPrefs.notifNews
        CALLS -> RiftPrefs.notifCalls
        else -> true
    }

    private fun allowed(context: Context, channel: String = MESSAGES): Boolean {
        if (!RiftPrefs.notifications || !categoryEnabled(channel)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    }

    fun show(
        context: Context,
        channel: String,
        title: String,
        text: String,
        key: String = title,
        conversationId: String? = null,
        tab: String? = null
    ) {
        if (!allowed(context, channel)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply {
                conversationId?.let { putExtra(EXTRA_CONVERSATION, it) }
                tab?.let { putExtra(EXTRA_TAB, it) }
            }
        val open = PendingIntent.getActivity(
            context, key.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setColor(0xFFFE8A62.toInt())
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(channel)
            .setCategory(if (channel == NEWS) Notification.CATEGORY_SOCIAL else Notification.CATEGORY_MESSAGE)
            .build()
        runCatching { manager.notify(key.hashCode(), notification) }
    }

    fun cancel(context: Context, key: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(key.hashCode())
    }
}

/** Старый вызов оставлен для совместимости. */
fun notifyMessage(context: Context, title: String, text: String) =
    Notifications.show(context, Notifications.MESSAGES, title, text)
