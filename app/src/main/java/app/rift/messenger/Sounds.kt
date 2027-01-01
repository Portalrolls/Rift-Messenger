package app.rift.messenger

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.ToneGenerator

/**
 * Звуки как в MC-Messenger (chatsV2/sounds.ts): рингтоны входящего/исходящего звонка (loop),
 * connect / hangup / reject, send / message. Плюс тихий щелчок интерфейса.
 * Каждая группа выключается в настройках.
 */
object Sounds {
    private var app: Context? = null
    private var ring: MediaPlayer? = null
    private var ringKind: String? = null
    private var pool: SoundPool? = null
    private val ids = HashMap<String, Int>()
    private val volume = mapOf("incoming" to 0.7f, "outgoing" to 0.55f, "connect" to 0.75f, "hangup" to 0.7f,
        "reject" to 0.7f, "send" to 0.55f, "message" to 0.65f)
    private var lastTap = 0L
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_SYSTEM, 18) }.getOrNull() }

    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        val p = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
        pool = p
        listOf("connect", "hangup", "reject", "send", "message").forEach { k ->
            runCatching { context.assets.openFd("mc/sounds/$k.mp3").use { ids[k] = p.load(it, 1) } }
        }
    }

    /** Одноразовый звук. */
    fun play(kind: String) {
        val allowed = when (kind) {
            "send", "message" -> RiftPrefs.messageSounds
            else -> RiftPrefs.callSounds
        }
        if (!allowed) return
        val id = ids[kind] ?: return
        val v = volume[kind] ?: 0.7f
        runCatching { pool?.play(id, v, v, 1, 0, 1f) }
    }

    /** Рингтон: incoming / outgoing, повторяется до stopRing(). */
    fun startRing(kind: String) {
        if (ringKind == kind) return
        stopRing()
        if (!RiftPrefs.callSounds) return
        val ctx = app ?: return
        runCatching {
            val mp = MediaPlayer()
            ctx.assets.openFd("mc/sounds/$kind.mp3").use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(if (kind == "incoming") AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            mp.isLooping = true
            val v = volume[kind] ?: 0.6f
            mp.setVolume(v, v)
            mp.prepare()
            mp.start()
            ring = mp
            ringKind = kind
        }
    }

    fun stopRing() {
        runCatching { ring?.stop() }
        runCatching { ring?.release() }
        ring = null
        ringKind = null
    }

    /** Короткий щелчок интерфейса (кнопки, вкладки). */
    fun tap() {
        if (!RiftPrefs.uiSounds) return
        val now = System.currentTimeMillis()
        if (now - lastTap < 60) return
        lastTap = now
        runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 18) }
    }

    /** Переходы фаз звонка → звуки, как в rtc.ts. */
    fun onVoicePhase(prev: String, next: String) {
        if (prev == next) return
        when (next) {
            "incoming" -> startRing("incoming")
            "outgoing" -> startRing("outgoing")
            "active", "voice" -> { stopRing(); play("connect") }
            "idle" -> {
                val wasRinging = ringKind != null
                stopRing()
                play(if (wasRinging && prev == "incoming") "reject" else "hangup")
            }
            else -> if (prev == "incoming" || prev == "outgoing") stopRing()
        }
    }
}
