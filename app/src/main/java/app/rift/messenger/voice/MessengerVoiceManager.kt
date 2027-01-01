package app.rift.messenger.voice

import android.content.Context
import android.media.AudioManager
import app.rift.messenger.data.IceServerConfig
import app.rift.messenger.data.MessengerRepository
import app.rift.messenger.data.MessengerVoiceUiState
import app.rift.messenger.data.VoiceParticipant
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import android.content.Intent
import android.media.projection.MediaProjection
import org.webrtc.AudioSource
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.RtpSender
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.AudioTrack
import org.webrtc.IceCandidate
import org.webrtc.audio.JavaAudioDeviceModule
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resumeWithException

/**
 * Native audio-only WebRTC client for MC-Messenger.
 * Signaling payloads follow the upstream call.ts contract.
 */
class MessengerVoiceManager(
    context: Context,
    private val repository: MessengerRepository,
    private val onState: (MessengerVoiceUiState) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var factory: PeerConnectionFactory? = null
    private var audioModule: JavaAudioDeviceModule? = null
    private var audioSource: AudioSource? = null
    private var localTrack: AudioTrack? = null
    private var conversationId: String? = null
    private var peerId: String? = null
    private var peerName: String = ""
    private var voiceChannelId: String? = null
    private var myUserId: String = ""
    /** Мой ник для callerName в call_ring. */
    var peerNameSelf: String = ""
    private var muted = false
    /** «Заглушить звук» (наушники): не слышим никого и сами молчим, как в MC-Messenger. */
    private var deafened = false
    private var speakerphone = true
    private var iceServers: List<PeerConnection.IceServer> = emptyList()

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val pendingIce = ConcurrentHashMap<String, MutableList<IceCandidate>>()
    private var state = MessengerVoiceUiState()
    /**
     * Идёт штатное завершение звонка: закрытие PeerConnection даёт ICE DISCONNECTED,
     * и без этой пометки после сброса показывалось «связь потеряна».
     */
    @Volatile private var closing = false

    private fun publish(error: String? = state.error) {
        val connected = peerConnections.values.count { pc ->
            val current = pc.iceConnectionState()
            current == PeerConnection.IceConnectionState.CONNECTED ||
                current == PeerConnection.IceConnectionState.COMPLETED
        }
        state = state.copy(
            muted = muted,
            deafened = deafened,
            speakerphone = speakerphone,
            connectedPeers = connected,
            error = error
        )
        onState(state)
    }

    private suspend fun ensureFactory() {
        if (factory != null && localTrack != null) return

        val serverConfig = repository.loadRtcIceServers().getOrElse {
            listOf(IceServerConfig(listOf("stun:stun.l.google.com:19302")))
        }
        iceServers = serverConfig.flatMap { server ->
            server.urls.map { url ->
                val builder = PeerConnection.IceServer.builder(url)
                if (!server.username.isNullOrBlank()) builder.setUsername(server.username)
                if (!server.credential.isNullOrBlank()) builder.setPassword(server.credential)
                builder.createIceServer()
            }
        }

        if (factory == null) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .createInitializationOptions()
            )
            val adm = JavaAudioDeviceModule.builder(appContext)
                .setSamplesReadyCallback { samples -> onMicSamples(samples.data) }
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            audioModule = adm
            val egl = eglBase ?: EglBase.create().also { eglBase = it }
            factory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
        }

        if (audioSource == null) {
            audioSource = factory!!.createAudioSource(MediaConstraints())
            localTrack = factory!!.createAudioTrack("rift_audio_track", audioSource)
            localTrack?.setEnabled(!muted && !deafened)
        }

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        applyAudioRoute()
    }

    // ===== Демонстрация экрана (publishScreen в rtc.ts MC-Messenger) =====
    private var eglBase: EglBase? = null
    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenSource: VideoSource? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenTrack: VideoTrack? = null
    private val screenSenders = ConcurrentHashMap<String, RtpSender>()
    /** Видео от других участников (их показ экрана). */
    val remoteVideo = ConcurrentHashMap<String, VideoTrack>()
    val eglContext: EglBase.Context? get() = eglBase?.eglBaseContext

    /** Новый оффер всем участникам после добавления или снятия видеодорожки. */
    private suspend fun renegotiateAll() {
        val isVoice = voiceChannelId != null
        val type = if (isVoice) "vc_offer" else "call_sdp_offer"
        peerConnections.forEach { (uid, pc) ->
            runCatching {
                val offer = createOffer(pc)
                setLocal(pc, offer)
                sendSignal(type, uid, sdp = offer, channelId = if (isVoice) voiceChannelId else null)
            }
        }
    }

    /** Есть ли Prime у текущего аккаунта: с ним разрешены 1080p/60, без — 720p/30, как в screen.ts. */
    private fun hasPrime(): Boolean =
        runCatching { app.rift.messenger.data.Social.users.value[myUserId]?.hasPrime == true }.getOrDefault(false)

    suspend fun startScreenShare(permission: Intent) {
        val inCall = peerId != null && conversationId != null
        if (voiceChannelId == null && !inCall) { publish("Демонстрация доступна в звонке или голосовом канале"); return }
        if (screenTrack != null) return
        runCatching {
            ensureFactory()
            ScreenShareService.start(appContext)
            // MediaProjection можно получить только после старта foreground-сервиса.
            var waited = 0
            while (!ScreenShareService.running && waited < 2000) { kotlinx.coroutines.delay(50); waited += 50 }
            val f = factory ?: error("WebRTC не инициализирован.")
            val egl = eglBase ?: error("Нет EGL")
            val capturer = ScreenCapturerAndroid(permission, object : MediaProjection.Callback() {
                override fun onStop() { scope.launch { stopScreenShare() } }
            })
            val source = f.createVideoSource(true)
            val helper = SurfaceTextureHelper.create("rift-screen", egl.eglBaseContext)
            capturer.initialize(helper, appContext, source.capturerObserver)
            // Без Prime — 720p/30 (FREE_MAX_H и FREE_MAX_FPS в screen.ts), с Prime — до 1080p/60.
            val prime = hasPrime()
            val maxSide = if (prime) 1920f else 1280f
            val fps = if (prime) 60 else 30
            val dm = appContext.resources.displayMetrics
            val scale = minOf(1f, maxSide / maxOf(dm.widthPixels, dm.heightPixels))
            capturer.startCapture((dm.widthPixels * scale).toInt() / 2 * 2, (dm.heightPixels * scale).toInt() / 2 * 2, fps)
            val track = f.createVideoTrack("rift-screen", source)
            screenCapturer = capturer; screenSource = source; screenHelper = helper; screenTrack = track
            peerConnections.forEach { (uid, pc) -> screenSenders[uid] = pc.addTrack(track, listOf("rift-screen")) }
            renegotiateAll()
            announceScreen(true)
        }.onFailure {
            releaseScreen()
            publish(it.message ?: "Не удалось начать показ экрана")
        }
    }

    suspend fun stopScreenShare() {
        if (screenTrack == null) return
        screenSenders.forEach { (uid, sender) -> runCatching { peerConnections[uid]?.removeTrack(sender) } }
        screenSenders.clear()
        releaseScreen()
        runCatching { renegotiateAll() }
        runCatching { announceScreen(false) }
    }

    private fun releaseScreen() {
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        screenCapturer = null
        runCatching { screenTrack?.dispose() }
        screenTrack = null
        runCatching { screenSource?.dispose() }
        screenSource = null
        runCatching { screenHelper?.dispose() }
        screenHelper = null
        screenSenders.clear()
        ScreenShareService.stop(appContext)
    }

    // ===== Детектор речи (как startVad в rtc.ts MC-Messenger) =====
    @Volatile private var vadSpeaking = false
    @Volatile private var vadLoudAt = 0L

    /** PCM16 с микрофона: громкость выше порога — говорю, тишина 400 мс — замолчал. */
    private fun onMicSamples(data: ByteArray) {
        if (voiceChannelId == null) return
        var sum = 0.0
        var i = 0
        while (i + 1 < data.size) {
            val v = ((data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xFF)).toShort().toDouble()
            sum += v * v
            i += 2
        }
        val rms = kotlin.math.sqrt(sum / maxOf(1, data.size / 2))
        val now = System.currentTimeMillis()
        val loud = !muted && rms > 900.0
        if (loud) vadLoudAt = now
        val next = if (loud) true else vadSpeaking && now - vadLoudAt < 400
        if (next != vadSpeaking) {
            vadSpeaking = next
            scope.launch { setMySpeaking(next) }
        }
    }

    private suspend fun setMySpeaking(on: Boolean) {
        val me = myUserId.takeIf { it.isNotBlank() } ?: return
        val channel = voiceChannelId ?: return
        state = state.copy(speaking = if (on) state.speaking + me else state.speaking - me)
        publish()
        state.participants.map { it.userId }.filter { it != me }.forEach { to ->
            runCatching { sendSignal("vc_speaking", to, channelId = channel, extra = mapOf("speaking" to on)) }
        }
    }

    /** Флаг показа экрана — и в канале, и в личном звонке; vc_* сигналы уходят только в канал. */
    suspend fun announceScreen(on: Boolean) {
        val me = myUserId.takeIf { it.isNotBlank() } ?: return
        state = state.copy(sharingScreen = on, screenSharers = if (on) state.screenSharers + me else state.screenSharers - me)
        publish()
        val channel = voiceChannelId ?: return
        if (state.phase != "voice") return
        state.participants.map { it.userId }.filter { it != me }.forEach { to ->
            runCatching { sendSignal(if (on) "vc_screen_start" else "vc_screen_stop", to, channelId = channel) }
        }
    }

    private fun applyAudioRoute() {
        @Suppress("DEPRECATION")
        run { audioManager.isSpeakerphoneOn = speakerphone }
    }

    private fun createPeer(remoteId: String): PeerConnection {
        peerConnections[remoteId]?.let { return it }
        val currentFactory = factory ?: error("WebRTC не инициализирован.")
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(stateValue: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(stateValue: PeerConnection.IceConnectionState) {
                scope.launch {
                    // После сброса звонка колбэки закрытых соединений ничего не публикуют.
                    if (closing || state.phase == "idle") return@launch
                    when (stateValue) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            val targetPhase = if (voiceChannelId != null) "voice" else "active"
                            if (state.phase != targetPhase) state = state.copy(phase = targetPhase)
                            publish(null)
                        }
                        PeerConnection.IceConnectionState.FAILED ->
                            publish("Не удалось установить голосовое соединение.")
                        // DISCONNECTED — часто временно, WebRTC сам переходит обратно в CONNECTED.
                        PeerConnection.IceConnectionState.DISCONNECTED -> publish(null)
                        else -> Unit
                    }
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(stateValue: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidate(candidate: IceCandidate) {
                val conv = conversationId ?: return
                val channel = voiceChannelId
                val type = if (channel == null) "call_ice" else "vc_ice"
                val payload = mapOf(
                    "type" to type,
                    "toUserId" to remoteId,
                    "channelId" to channel,
                    "candidate" to mapOf(
                        "candidate" to candidate.sdp,
                        "sdpMid" to candidate.sdpMid,
                        "sdpMLineIndex" to candidate.sdpMLineIndex
                    )
                )
                scope.launch {
                    repository.sendVoiceSignal(conv, payload)
                        .onFailure { publish(it.message ?: "Не удалось отправить ICE-кандидат.") }
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) {
                stream.audioTracks.forEach { it.setEnabled(!deafened) }
            }
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<MediaStream>) {
                (receiver.track() as? AudioTrack)?.setEnabled(!deafened)
                (receiver.track() as? VideoTrack)?.let { video ->
                    video.setEnabled(true)
                    remoteVideo[remoteId] = video
                    scope.launch { publish() }
                }
            }
        }

        val connection = currentFactory.createPeerConnection(config, observer)
            ?: error("Не удалось создать PeerConnection.")
        val track = localTrack ?: error("Микрофон не инициализирован.")
        connection.addTrack(track, listOf("rift-audio"))
        screenTrack?.let { screenSenders[remoteId] = connection.addTrack(it, listOf("rift-screen")) }
        peerConnections[remoteId] = connection
        return connection
    }

    private suspend fun createOffer(connection: PeerConnection): SessionDescription =
        suspendCancellableCoroutine { continuation ->
            connection.createOffer(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {
                    continuation.resumeWith(Result.success(description))
                }
                override fun onSetSuccess() = Unit
                override fun onCreateFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
                override fun onSetFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
            }, MediaConstraints())
        }

    private suspend fun createAnswer(connection: PeerConnection): SessionDescription =
        suspendCancellableCoroutine { continuation ->
            connection.createAnswer(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {
                    continuation.resumeWith(Result.success(description))
                }
                override fun onSetSuccess() = Unit
                override fun onCreateFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
                override fun onSetFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
            }, MediaConstraints())
        }

    private suspend fun setLocal(connection: PeerConnection, description: SessionDescription) {
        suspendCancellableCoroutine<Unit> { continuation ->
            connection.setLocalDescription(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) = Unit
                override fun onSetSuccess() {
                    continuation.resumeWith(Result.success(Unit))
                }
                override fun onCreateFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
                override fun onSetFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
            }, description)
        }
    }

    private suspend fun setRemote(connection: PeerConnection, description: SessionDescription) {
        suspendCancellableCoroutine<Unit> { continuation ->
            connection.setRemoteDescription(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) = Unit
                override fun onSetSuccess() {
                    continuation.resumeWith(Result.success(Unit))
                }
                override fun onCreateFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
                override fun onSetFailure(error: String) {
                    continuation.resumeWithException(IllegalStateException(error))
                }
            }, description)
        }
    }

    private fun parseSdp(payload: JsonObject): SessionDescription? {
        val element = payload.get("sdp") ?: return null
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val type = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val sdp = obj.get("sdp")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val descriptionType = runCatching {
            SessionDescription.Type.fromCanonicalForm(type.lowercase())
        }.getOrNull() ?: return null
        return SessionDescription(descriptionType, sdp)
    }

    private fun parseCandidate(payload: JsonObject): IceCandidate? {
        val element = payload.get("candidate") ?: return null
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val candidate = obj.get("candidate")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val mid = obj.get("sdpMid")?.takeIf { it.isJsonPrimitive }?.asString ?: "0"
        val line = obj.get("sdpMLineIndex")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
        return IceCandidate(mid, line, candidate)
    }

    private suspend fun flushIce(remoteId: String, connection: PeerConnection) {
        val queued = pendingIce.remove(remoteId).orEmpty()
        queued.forEach { candidate -> runCatching { connection.addIceCandidate(candidate) } }
    }

    private suspend fun sendSignal(
        type: String,
        toUserId: String,
        sdp: SessionDescription? = null,
        candidate: IceCandidate? = null,
        channelId: String? = voiceChannelId,
        extra: Map<String, Any?> = emptyMap()
    ) {
        val conv = conversationId ?: error("Не найдена беседа для сигнала.")
        val body = mutableMapOf<String, Any?>(
            "type" to type,
            "toUserId" to toUserId,
            "channelId" to channelId
        )
        body.putAll(extra)
        if (sdp != null) {
            body["sdp"] = mapOf("type" to sdp.type.name.lowercase(), "sdp" to sdp.description)
        }
        if (candidate != null) {
            body["candidate"] = mapOf(
                "candidate" to candidate.sdp,
                "sdpMid" to candidate.sdpMid,
                "sdpMLineIndex" to candidate.sdpMLineIndex
            )
        }
        repository.sendVoiceSignal(conv, body).getOrThrow()
    }

    suspend fun startDirectCall(convId: String, targetId: String, targetName: String, currentUserId: String) {
        if (state.phase != "idle" || convId.isBlank() || targetId.isBlank()) return
        conversationId = convId
        peerId = targetId
        peerName = targetName
        myUserId = currentUserId
        voiceChannelId = null
        state = MessengerVoiceUiState(
            phase = "outgoing",
            conversationId = convId,
            peerId = targetId,
            peerName = targetName,
            speakerphone = speakerphone
        )
        publish(null)
        runCatching {
            ensureFactory()
            sendSignal("call_ring", targetId, channelId = null, extra = mapOf("callerName" to peerNameSelf))
        }.onFailure {
            reset(it.message ?: "Не удалось начать звонок.")
            return
        }
        // Без ответа 45 секунд — сбрасываем, как в MC-Messenger.
        val ringing = targetId
        scope.launch {
            kotlinx.coroutines.delay(45_000)
            if (state.phase == "outgoing" && peerId == ringing) {
                runCatching { sendSignal("call_hangup", ringing, channelId = null) }
                reset("Нет ответа")
            }
        }
    }

    suspend fun answerIncoming() {
        val remote = peerId ?: return
        if (state.phase != "incoming") return
        runCatching {
            ensureFactory()
            state = state.copy(phase = "connecting", error = null)
            publish()
            sendSignal("call_answer", remote, channelId = null)
        }.onFailure {
            reset(it.message ?: "Не удалось ответить на звонок.")
        }
    }

    suspend fun declineIncoming() {
        val remote = peerId
        if (remote != null && conversationId != null) {
            runCatching { sendSignal("call_reject", remote, channelId = null) }
        }
        reset()
    }

    suspend fun hangup() {
        if (voiceChannelId != null) {
            leaveVoiceChannel()
            return
        }
        val remote = peerId
        if (remote != null && state.phase != "idle") {
            runCatching { sendSignal("call_hangup", remote, channelId = null) }
        }
        reset()
    }

    /** Микрофон. Работает и вне звонка: выбор сохраняется и применяется при входе. */
    suspend fun toggleMute() {
        if (deafened) { deafened = false; muted = false } else muted = !muted
        applySelfAudio()
    }

    /** Наушники: заглушить всех собеседников и свой микрофон. */
    suspend fun toggleDeafen() {
        deafened = !deafened
        applySelfAudio()
    }

    private suspend fun applySelfAudio() {
        localTrack?.setEnabled(!muted && !deafened)
        peerConnections.values.forEach { pc ->
            runCatching { pc.receivers.forEach { r -> (r.track() as? AudioTrack)?.setEnabled(!deafened) } }
        }
        if (state.phase != "idle" && voiceChannelId != null && conversationId != null) {
            repository.updateVoiceState(conversationId!!, voiceChannelId!!, muted || deafened, deafened)
                .onFailure { publish(it.message) }
        }
        publish()
    }

    fun toggleSpeaker() {
        speakerphone = !speakerphone
        applyAudioRoute()
        publish()
    }

    suspend fun joinVoiceChannel(convId: String, channelId: String, currentUserId: String) {
        if (state.phase != "idle" && state.phase != "voice") return
        if (state.phase == "voice") leaveVoiceChannel()
        conversationId = convId
        voiceChannelId = channelId
        myUserId = currentUserId
        peerId = null
        state = MessengerVoiceUiState(
            phase = "connecting",
            conversationId = convId,
            channelId = channelId,
            speakerphone = speakerphone
        )
        publish(null)
        runCatching {
            ensureFactory()
            val members = repository.joinVoiceChannel(convId, channelId, muted).getOrThrow()
            state = state.copy(phase = "voice", participants = members)
            if (muted || deafened) scope.launch { applySelfAudio() }
            publish()
            members.filter { it.userId != currentUserId && currentUserId < it.userId }
                .forEach { member -> offerTo(member.userId) }
        }.onFailure {
            reset(it.message ?: "Не удалось подключиться к голосовому каналу.")
        }
    }

    suspend fun leaveVoiceChannel() {
        val conv = conversationId
        val channel = voiceChannelId
        if (conv != null && channel != null) {
            repository.leaveVoiceChannel(conv, channel)
        }
        reset()
    }

    private suspend fun offerTo(remoteId: String) {
        if (remoteId.isBlank() || peerConnections.containsKey(remoteId)) return
        val connection = createPeer(remoteId)
        val offer = createOffer(connection)
        setLocal(connection, offer)
        sendSignal("vc_offer", remoteId, sdp = offer, channelId = voiceChannelId)
    }

    private suspend fun handleIncomingOffer(remoteId: String, offer: SessionDescription, isVoice: Boolean) {
        val connection = peerConnections[remoteId] ?: createPeer(remoteId)
        setRemote(connection, offer)
        flushIce(remoteId, connection)
        val answer = createAnswer(connection)
        setLocal(connection, answer)
        sendSignal(
            if (isVoice) "vc_answer" else "call_sdp_answer",
            remoteId,
            sdp = answer,
            channelId = if (isVoice) voiceChannelId else null
        )
    }

    suspend fun handleSignal(payload: JsonObject) {
        val type = payload.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        val from = payload.get("fromUserId")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        val incomingConversation = payload.get("conversationId")?.takeIf { it.isJsonPrimitive }?.asString
        val incomingChannel = payload.get("channelId")?.takeIf { it.isJsonPrimitive }?.asString

        // Свои же сигналы (эхо с другой сессии) не трогают текущий звонок.
        if (myUserId.isNotBlank() && from == myUserId && type.startsWith("call_")) return
        when (type) {
            "vc_speaking" -> {
                if (incomingChannel != voiceChannelId || from == myUserId) return
                val on = payload.get("speaking")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
                state = state.copy(speaking = if (on) state.speaking + from else state.speaking - from)
                publish()
                return
            }
            "vc_screen_start", "vc_screen_stop" -> {
                if (incomingChannel != voiceChannelId || from == myUserId) return
                val on = type == "vc_screen_start"
                if (!on) remoteVideo.remove(from)
                state = state.copy(screenSharers = if (on) state.screenSharers + from else state.screenSharers - from)
                publish()
                return
            }
            "call_ring" -> {
                if (state.phase != "idle") {
                    val conv = incomingConversation ?: return
                    repository.sendVoiceSignal(
                        conv,
                        mapOf("type" to "call_reject", "toUserId" to from, "channelId" to null)
                    )
                    return
                }
                conversationId = incomingConversation
                peerId = from
                peerName = payload.get("fromUsername")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                state = MessengerVoiceUiState(
                    phase = "incoming",
                    conversationId = incomingConversation,
                    peerId = from,
                    peerName = peerName,
                    speakerphone = speakerphone
                )
                publish(null)
                return
            }
            "call_reject", "call_hangup" -> {
                if (peerId == null || peerId == from) reset()
                return
            }
            "call_answer" -> {
                if (state.phase == "outgoing" && peerId == from) {
                    state = state.copy(phase = "connecting")
                    publish(null)
                    runCatching {
                        ensureFactory()
                        val connection = createPeer(from)
                        val offer = createOffer(connection)
                        setLocal(connection, offer)
                        sendSignal("call_sdp_offer", from, sdp = offer, channelId = null)
                    }.onFailure { reset(it.message ?: "Не удалось создать SDP offer.") }
                }
                return
            }
            "call_sdp_offer" -> {
                if (peerId != from) return
                val offer = parseSdp(payload) ?: return
                runCatching {
                    ensureFactory()
                    state = state.copy(phase = "connecting")
                    publish(null)
                    handleIncomingOffer(from, offer, false)
                }.onFailure { reset(it.message ?: "Не удалось обработать offer.") }
                return
            }
            "call_sdp_answer" -> {
                if (peerId != from) return
                val answer = parseSdp(payload) ?: return
                val connection = peerConnections[from] ?: return
                runCatching {
                    setRemote(connection, answer)
                    flushIce(from, connection)
                }.onFailure { publish(it.message) }
                return
            }
            "call_ice" -> {
                if (peerId != from) return
                val candidate = parseCandidate(payload) ?: return
                val connection = peerConnections[from]
                if (connection == null || connection.remoteDescription == null) {
                    pendingIce.getOrPut(from) { mutableListOf() }.add(candidate)
                } else {
                    runCatching { connection.addIceCandidate(candidate) }
                }
                return
            }
            "vc_offer", "vc_answer", "vc_ice" -> {
                if (voiceChannelId == null || incomingChannel != voiceChannelId) return
                runCatching {
                    when (type) {
                        "vc_offer" -> {
                            val offer = parseSdp(payload) ?: return
                            ensureFactory()
                            handleIncomingOffer(from, offer, true)
                        }
                        "vc_answer" -> {
                            val answer = parseSdp(payload) ?: return
                            val connection = peerConnections[from] ?: return
                            setRemote(connection, answer)
                            flushIce(from, connection)
                        }
                        "vc_ice" -> {
                            val candidate = parseCandidate(payload) ?: return
                            val connection = peerConnections[from]
                            if (connection == null || connection.remoteDescription == null) {
                                pendingIce.getOrPut(from) { mutableListOf() }.add(candidate)
                            } else {
                                connection.addIceCandidate(candidate)
                            }
                        }
                    }
                }.onFailure { publish(it.message) }
            }
        }
    }

    suspend fun handleVoiceEvent(payload: JsonObject) {
        val channel = payload.get("channelId")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        if (channel != voiceChannelId) return
        val userId = payload.get("userId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val action = payload.get("action")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val members = payload.get("members")?.takeIf { it.isJsonArray }?.asJsonArray
        if (members != null) {
            val parsed = members.mapNotNull { item ->
                runCatching {
                    val member = item.asJsonObject
                    val id = member.get("userId")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: member.get("user_id")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: member.get("id")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: return@runCatching null
                    VoiceParticipant(
                        userId = id,
                        username = member.get("username")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                        muted = member.get("muted")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                        deafened = member.get("deafened")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                        serverMuted = member.get("serverMuted")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
                    )
                }.getOrNull()
            }
            state = state.copy(participants = parsed)
        }
        if (action == "join" && userId.isNotBlank() && userId != myUserId && myUserId < userId) {
            runCatching { offerTo(userId) }.onFailure { publish(it.message) }
        }
        if (action == "leave" && userId.isNotBlank()) {
            peerConnections.remove(userId)?.let {
                it.close()
                it.dispose()
            }
            pendingIce.remove(userId)
        }
        publish()
    }

    suspend fun handleVoiceMod(payload: JsonObject) {
        val userId = payload.get("userId")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        if (userId != myUserId) return
        when (payload.get("action")?.takeIf { it.isJsonPrimitive }?.asString) {
            "disconnect" -> leaveVoiceChannel()
            "mute" -> {
                muted = payload.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
                localTrack?.setEnabled(!muted)
                publish()
            }
            "deafen" -> {
                deafened = payload.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
                scope.launch { applySelfAudio() }
            }
        }
    }

    private fun closePeerConnections() {
        peerConnections.values.forEach { connection ->
            runCatching { connection.close() }
            runCatching { connection.dispose() }
        }
        peerConnections.clear()
        pendingIce.clear()
    }

    private fun reset(error: String? = null) {
        vadSpeaking = false
        closing = true
        releaseScreen()
        remoteVideo.clear()
        closePeerConnections()
        localTrack?.setEnabled(false)
        localTrack?.dispose()
        localTrack = null
        audioSource?.dispose()
        audioSource = null
        runCatching { factory?.dispose() }
        factory = null
        runCatching { audioModule?.release() }
        audioModule = null
        audioManager.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        run { audioManager.isSpeakerphoneOn = false }
        conversationId = null
        peerId = null
        peerName = ""
        voiceChannelId = null
        speakerphone = true
        iceServers = emptyList()
        state = MessengerVoiceUiState(error = error, muted = muted, deafened = deafened)
        onState(state)
        closing = false
    }

    /** Stop local audio/peer resources when the account signs out; keep the manager reusable. */
    fun resetSession() {
        reset()
    }

    fun close() {
        reset()
        scope.cancel()
    }
}
