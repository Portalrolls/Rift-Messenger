package app.rift.messenger

import android.app.Application
import android.net.Uri
import android.media.MediaRecorder
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.rift.messenger.auth.MinecraftAuthService
import app.rift.messenger.data.ApiFactory
import app.rift.messenger.data.AttachmentUpload
import app.rift.messenger.data.Conversation
import app.rift.messenger.data.MessengerMessage
import app.rift.messenger.data.MessengerRepository
import app.rift.messenger.data.MessengerRealtime
import app.rift.messenger.data.MessengerUser
import app.rift.messenger.data.MessengerSticker
import app.rift.messenger.data.MessengerStickerPack
import app.rift.messenger.data.ServerInvite
import app.rift.messenger.data.ServerDetails
import app.rift.messenger.data.MessengerVoiceUiState
import app.rift.messenger.data.ServerRole
import app.rift.messenger.voice.MessengerVoiceManager
import app.rift.messenger.security.TokenVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RiftUiState(
    val authenticated: Boolean = false,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val me: MessengerUser? = null,
    val conversations: List<Conversation> = emptyList(),
    val friends: List<MessengerUser> = emptyList(),
    val stickers: List<MessengerSticker> = emptyList(),
    val myStickers: List<MessengerSticker> = emptyList(),
    val stickerCatalog: List<MessengerStickerPack> = emptyList(),
    val incomingRequests: List<MessengerUser> = emptyList(),
    val outgoingRequests: List<MessengerUser> = emptyList(),
    val activeConversation: Conversation? = null,
    val serverDetails: ServerDetails? = null,
    val serverRoles: List<ServerRole> = emptyList(),
    val moderationBusyUserId: String? = null,
    val messages: List<MessengerMessage> = emptyList(),
    val selectedChannelId: String? = null,
    val search: String = "",
    val favorites: Set<String> = emptySet(),
    val hiddenMessages: Set<String> = emptySet(),
    val profile: MessengerUser? = null,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val voice: MessengerVoiceUiState = MessengerVoiceUiState()
)

class RiftViewModel(application: Application) : AndroidViewModel(application) {
    private val vault = TokenVault(application)
    private val repository = MessengerRepository(ApiFactory.create(vault), vault)
    private val minecraftAuth = MinecraftAuthService()
    private var realtime: MessengerRealtime? = null
    private var reconnectJob: Job? = null
    private var mediaRecorder: MediaRecorder? = null
    private var voiceRecordingFile: java.io.File? = null
    private var recordingTimerJob: Job? = null

    private val local = application.getSharedPreferences("rift_local_state", 0)
    private val _state = MutableStateFlow(
        RiftUiState(
            authenticated = !vault.readToken().isNullOrBlank(),
            favorites = local.getStringSet("favorites", emptySet())?.toSet().orEmpty(),
            hiddenMessages = local.getStringSet("hidden_messages", emptySet())?.toSet().orEmpty()
        )
    )
    val state: StateFlow<RiftUiState> = _state.asStateFlow()

    private val voiceManagerDelegate = lazy {
        MessengerVoiceManager(application, repository) { voiceState ->
            _state.value = _state.value.copy(voice = voiceState)
        }
    }
    private val voiceManager by voiceManagerDelegate

    init {
        if (_state.value.authenticated) {
            refreshAll()
            refreshStickerInventory()
            startRealtime()
        }
    }

    fun dismissError() {
        _state.value = _state.value.copy(error = null)
    }

    fun showError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun setSearch(value: String) {
        _state.value = _state.value.copy(search = value)
    }

    fun completeMicrosoftSignIn(msaAccessToken: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            val result = runCatching {
                val minecraft = minecraftAuth.exchangeMicrosoftToken(msaAccessToken)
                val session = repository.createMessengerSession(
                    minecraft.accessToken,
                    minecraft.skinUrl
                ).getOrThrow()
                _state.value = _state.value.copy(
                    authenticated = true,
                    me = session.user,
                    busy = false
                )
                refreshAll()
                refreshStickerInventory()
                startRealtime()
            }
            result.onFailure {
                _state.value = _state.value.copy(
                    busy = false,
                    error = if (it is java.net.UnknownHostException) "Не найден адрес сервера. Проверьте интернет и DNS. ${it.message}"
                        else it.message ?: "Не удалось подключиться к MC-Messenger."
                )
            }
        }
    }

    private fun startRealtime() {
        val token = vault.readToken().orEmpty()
        if (token.isBlank()) {
            realtime?.close()
            realtime = null
            return
        }
        reconnectJob?.cancel()
        reconnectJob = null
        realtime?.close()
        val stream = MessengerRealtime(BuildConfig.MESSENGER_API_BASE)
        realtime = stream
        stream.connect(
            sessionToken = token,
            onEvent = ::onRealtimeEvent,
            onFailure = {
                if (_state.value.authenticated && vault.readToken() == token) {
                    if (reconnectJob?.isActive != true) {
                        reconnectJob = viewModelScope.launch {
                            delay(4_000)
                            val stillValid = _state.value.authenticated && vault.readToken() == token
                            reconnectJob = null
                            if (stillValid) startRealtime()
                        }
                    }
                }
            },
            onUnauthorized = {
                vault.clear()
                realtime?.close()
                realtime = null
                reconnectJob?.cancel()
                reconnectJob = null
                _state.value = _state.value.copy(
                    authenticated = false,
                    error = "Сессия MC-Messenger истекла. Войдите через Microsoft ещё раз."
                )
            }
        )
    }

    private fun onRealtimeEvent(eventName: String, payload: com.google.gson.JsonObject) {
        val nestedMessage = payload.get("message")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
        val conversationId = payload.get("conversationId")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.takeIf { it.isNotBlank() }
            ?: nestedMessage?.get("conversationId")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString

        when (eventName) {
            "message" -> {
                val sender = nestedMessage?.get("senderId")?.takeIf { it.isJsonPrimitive }?.asString
                if (sender != null && sender != _state.value.me?.id && conversationId != _state.value.activeConversation?.id) {
                    val name = nestedMessage.get("senderUsername")?.takeIf { it.isJsonPrimitive }?.asString
                    val body = nestedMessage.get("body")?.takeIf { it.isJsonPrimitive }?.asString
                    notifyMessage(getApplication(), name ?: "Новое сообщение", body ?: "Вложение")
                }
                val activeId = _state.value.activeConversation?.id
                if (conversationId != null && conversationId == activeId) {
                    refreshMessages()
                    viewModelScope.launch {
                        repository.markConversationRead(conversationId)
                            .onFailure { _state.value = _state.value.copy(error = it.message) }
                    }
                }
                refreshAll()
            }
            "message_deleted", "reaction" -> {
                if (conversationId != null && conversationId == _state.value.activeConversation?.id) {
                    refreshMessages()
                }
                refreshAll()
            }
            "conversation", "conversation_updated", "member_changed", "read" -> {
                refreshAll()
                if (conversationId != null && conversationId == _state.value.activeConversation?.id) {
                    refreshMessages()
                }
            }
            "channels" -> {
                val active = _state.value.activeConversation
                if (active != null && active.id == conversationId && active.peer == null) {
                    viewModelScope.launch {
                        repository.loadServerDetails(active.id).onSuccess { details ->
                            _state.value = _state.value.copy(serverDetails = details)
                        }.onFailure {
                            _state.value = _state.value.copy(error = it.message)
                        }
                    }
                }
                refreshAll()
            }
            "news", "news_created", "news_post", "post_published", "article", "announcement" -> {
                val content = sequenceOf("news", "post", "article", "data")
                    .mapNotNull { key -> payload.get(key)?.takeIf { it.isJsonObject }?.asJsonObject }
                    .firstOrNull() ?: payload
                fun textValue(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
                    content.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                }
                val title = textValue("title", "name", "headline") ?: "Новая публикация"
                val body = textValue("summary", "body", "content", "message")
                    ?.replace(Regex("\\s+"), " ")
                    ?.take(180)
                    .orEmpty()
                notifyMessage(getApplication(), "Новости: $title", body)
            }
            "friend", "presence", "activity" -> refreshAll()
            "signal" -> viewModelScope.launch { voiceManager.handleSignal(payload) }
            "voice" -> viewModelScope.launch { voiceManager.handleVoiceEvent(payload) }
            "voice_mod" -> viewModelScope.launch { voiceManager.handleVoiceMod(payload) }
            else -> Unit
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            val meResult = repository.loadMe()
            val chatsResult = repository.loadConversations()
            val friendsResult = repository.loadFriends()

            _state.value = _state.value.copy(
                loading = false,
                me = meResult.getOrNull() ?: _state.value.me,
                conversations = chatsResult.getOrNull().orEmpty(),
                friends = friendsResult.getOrNull()?.friends.orEmpty(),
                incomingRequests = friendsResult.getOrNull()?.incoming.orEmpty(),
                outgoingRequests = friendsResult.getOrNull()?.outgoing.orEmpty(),
                authenticated = !vault.readToken().isNullOrBlank()
            )
            chatsResult.exceptionOrNull()?.let {
                _state.value = _state.value.copy(error = it.message ?: "Не удалось загрузить переписки.")
            }
        }
    }

    fun openConversation(conversation: Conversation, channelId: String? = null) {
        val isDirect = conversation.type == "dm" || conversation.peer != null
        _state.value = _state.value.copy(
            activeConversation = conversation,
            serverDetails = null,
            serverRoles = emptyList(),
            selectedChannelId = channelId,
            messages = emptyList(),
            loading = true,
            error = null
        )
        viewModelScope.launch {
            var chosenChannel = channelId
            if (!isDirect) {
                repository.loadServerDetails(conversation.id).onSuccess { details ->
                    val textChannels = details.channels.channels
                        .filter { it.kind == "text" }
                        .sortedBy { it.position }
                    val defaultChannel = textChannels.firstOrNull { it.slug == "general" }
                        ?: textChannels.firstOrNull()
                    if (chosenChannel == null) chosenChannel = defaultChannel?.id
                    _state.value = _state.value.copy(
                        serverDetails = details,
                        selectedChannelId = chosenChannel
                    )
                }.onFailure {
                    _state.value = _state.value.copy(
                        error = it.message ?: "Не удалось загрузить каналы сообщества."
                    )
                }
            }

            repository.loadMessages(conversation.id, chosenChannel).onSuccess { messages ->
                _state.value = _state.value.copy(
                    selectedChannelId = chosenChannel,
                    messages = messages.sortedBy { it.createdAt ?: 0L },
                    loading = false
                )
            }.onFailure {
                _state.value = _state.value.copy(
                    loading = false,
                    error = it.message ?: "Не удалось открыть переписку."
                )
            }
        }
    }

    fun selectChannel(channelId: String) {
        val conversation = _state.value.activeConversation ?: return
        _state.value = _state.value.copy(
            selectedChannelId = channelId,
            messages = emptyList(),
            loading = true
        )
        viewModelScope.launch {
            repository.loadMessages(conversation.id, channelId).onSuccess { messages ->
                _state.value = _state.value.copy(
                    messages = messages.sortedBy { it.createdAt ?: 0L },
                    loading = false
                )
            }.onFailure {
                _state.value = _state.value.copy(
                    loading = false,
                    error = it.message ?: "Не удалось открыть канал."
                )
            }
        }
    }

    fun openDirectMessage(user: MessengerUser) {
        val userId = user.id ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.openDm(userId).onSuccess { conversation ->
                _state.value = _state.value.copy(busy = false)
                openConversation(conversation)
                refreshAll()
            }.onFailure {
                _state.value = _state.value.copy(busy = false, error = it.message)
            }
        }
    }

    fun closeConversation() {
        if (_state.value.isRecording) stopVoiceRecording(send = false)
        _state.value = _state.value.copy(
            activeConversation = null,
            serverDetails = null,
            serverRoles = emptyList(),
            messages = emptyList(),
            selectedChannelId = null
        )
    }

    @Suppress("DEPRECATION")
    fun startVoiceRecording() {
        if (_state.value.isRecording) return
        if (_state.value.activeConversation == null) {
            showError("Сначала открой переписку.")
            return
        }
        try {
            val app = getApplication<Application>()
            val file = java.io.File(app.cacheDir, "rift_voice_${System.currentTimeMillis()}.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(app)
            } else {
                MediaRecorder()
            }
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(44_100)
            recorder.setAudioEncodingBitRate(96_000)
            recorder.setOutputFile(file.absolutePath)
            recorder.prepare()
            recorder.start()

            mediaRecorder = recorder
            voiceRecordingFile = file
            _state.value = _state.value.copy(
                isRecording = true,
                recordingSeconds = 0,
                error = null
            )
            recordingTimerJob?.cancel()
            recordingTimerJob = viewModelScope.launch {
                while (isActive && _state.value.isRecording) {
                    delay(1_000)
                    if (_state.value.isRecording) {
                        _state.value = _state.value.copy(
                            recordingSeconds = _state.value.recordingSeconds + 1
                        )
                    }
                }
            }
        } catch (error: Exception) {
            runCatching { mediaRecorder?.release() }
            mediaRecorder = null
            voiceRecordingFile?.delete()
            voiceRecordingFile = null
            _state.value = _state.value.copy(
                isRecording = false,
                recordingSeconds = 0,
                error = error.message ?: "Не удалось начать запись голоса."
            )
        }
    }

    fun stopVoiceRecording(send: Boolean = true) {
        val file = voiceRecordingFile
        val conversation = _state.value.activeConversation
        val channelId = _state.value.selectedChannelId
        val recorder = mediaRecorder

        recordingTimerJob?.cancel()
        recordingTimerJob = null
        mediaRecorder = null
        voiceRecordingFile = null
        _state.value = _state.value.copy(isRecording = false, recordingSeconds = 0)

        val recorded = runCatching {
            recorder?.stop()
            recorder?.release()
            file?.isFile == true && file.length() > 512
        }.getOrElse {
            runCatching { recorder?.release() }
            false
        }

        if (!recorded || file == null || !send || conversation == null) {
            file?.delete()
            if (!recorded && send) {
                _state.value = _state.value.copy(error = "Запись слишком короткая или не удалась.")
            }
            return
        }

        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            val attachment = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = file.readBytes()
                    require(bytes.size <= 12 * 1024 * 1024) { "Голосовое сообщение больше лимита 12 МБ." }
                    AttachmentUpload(
                        name = "voice-message.m4a",
                        mime = "audio/mp4",
                        dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    )
                }
            }
            attachment.onSuccess {
                repository.send(
                    conversation.id,
                    it.name,
                    channelId,
                    attachment = it
                ).onSuccess { refreshMessages() }
                    .onFailure { _state.value = _state.value.copy(error = it.message) }
            }.onFailure {
                _state.value = _state.value.copy(error = it.message)
            }
            file.delete()
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun refreshStickerInventory() {
        viewModelScope.launch {
            repository.loadStickerInventory().onSuccess { inventory ->
                _state.value = _state.value.copy(
                    stickers = inventory.all,
                    myStickers = inventory.mine,
                    stickerCatalog = inventory.catalog
                )
            }
        }
    }

    fun toggleStickerPack(pack: String, add: Boolean) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.setStickerPack(pack, add)
                .onSuccess { refreshStickerInventory() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun sendSticker(stickerId: Int) {
        val conversation = _state.value.activeConversation ?: return
        if (stickerId <= 0) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            repository.send(
                conversation.id,
                "[[sticker:${stickerId}]]",
                _state.value.selectedChannelId
            ).onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun pinMessage(messageId: String, pinned: Boolean) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.pin(conversation.id, messageId, pinned)
                .onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun setPresence(status: String) {
        viewModelScope.launch {
            repository.setPresence(status)
                .onSuccess {
                    val me = _state.value.me
                    _state.value = _state.value.copy(
                        me = me?.copy(presenceStatus = status)
                    )
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun loadServerRoles() {
        val conversation = _state.value.activeConversation ?: return
        if (conversation.peer != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.loadRoles(conversation.id)
                .onSuccess { roles ->
                    _state.value = _state.value.copy(serverRoles = roles.sortedByDescending { it.position })
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun createServerRole(name: String, permissions: Map<String, Boolean>) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.createRole(
                conversation.id,
                mapOf(
                    "name" to name.trim().take(32),
                    "color" to "#99AAB5",
                    "permissions" to permissions
                )
            ).onSuccess { loadServerRoles() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun deleteServerRole(roleId: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.deleteRole(conversation.id, roleId)
                .onSuccess { loadServerRoles() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun assignServerRole(userId: String, roleId: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.assignRole(conversation.id, userId, roleId)
                .onSuccess {
                    repository.loadServerDetails(conversation.id).onSuccess { details ->
                        _state.value = _state.value.copy(serverDetails = details)
                    }
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun createServerChannel(name: String, kind: String) {
        val conversation = _state.value.activeConversation ?: return
        val categoryId = _state.value.serverDetails?.channels?.channels
            ?.firstOrNull { it.id == _state.value.selectedChannelId }?.categoryId
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.createChannel(conversation.id, name, kind, categoryId)
                .onSuccess {
                    repository.loadServerDetails(conversation.id).onSuccess { details ->
                        val created = details.channels.channels.firstOrNull { it.name == name.trim() && it.kind == kind }
                        _state.value = _state.value.copy(
                            serverDetails = details,
                            selectedChannelId = created?.id ?: _state.value.selectedChannelId
                        )
                    }
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun createServerCategory(name: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.createCategory(conversation.id, name)
                .onSuccess {
                    repository.loadServerDetails(conversation.id).onSuccess { details ->
                        _state.value = _state.value.copy(serverDetails = details)
                    }
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun kickServerMember(userId: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(moderationBusyUserId = userId, error = null)
            repository.kickMember(conversation.id, userId)
                .onSuccess { reloadServerDetails(conversation.id) }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(moderationBusyUserId = null)
        }
    }

    fun banServerMember(userId: String, reason: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(moderationBusyUserId = userId, error = null)
            repository.banMember(conversation.id, userId, reason)
                .onSuccess { reloadServerDetails(conversation.id) }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(moderationBusyUserId = null)
        }
    }

    fun muteServerMember(userId: String, reason: String, minutes: Int = 60) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(moderationBusyUserId = userId, error = null)
            repository.muteMember(conversation.id, userId, reason, minutes)
                .onSuccess { reloadServerDetails(conversation.id) }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(moderationBusyUserId = null)
        }
    }

    private fun reloadServerDetails(conversationId: String) {
        viewModelScope.launch {
            repository.loadServerDetails(conversationId).onSuccess { details ->
                _state.value = _state.value.copy(serverDetails = details)
            }.onFailure {
                _state.value = _state.value.copy(error = it.message)
            }
        }
    }

    fun createInvite(onCreated: (String) -> Unit) {
        val conversation = _state.value.activeConversation ?: return
        if (conversation.peer != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.createInvite(conversation.id)
                .onSuccess { invite ->
                    val value = invite.url?.takeIf { it.isNotBlank() } ?: invite.token
                    if (value.isNotBlank()) onCreated(value)
                    else _state.value = _state.value.copy(error = "Сервер не вернул ссылку приглашения.")
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun joinInvite(token: String) {
        val code = token.trim().substringAfterLast('/').substringBefore('?')
        if (code.isBlank()) {
            showError("Введи код или ссылку приглашения.")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.joinInvite(code)
                .onSuccess { conversation ->
                    closeConversation()
                    refreshAll()
                    openConversation(conversation)
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun sendText(text: String, replyToId: String? = null) {
        val conversation = _state.value.activeConversation ?: return
        val value = text.trim()
        if (value.isEmpty()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            repository.send(conversation.id, value, _state.value.selectedChannelId, replyToId)
                .onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun sendAttachment(uri: Uri) {
        val context = getApplication<Application>()
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                    } ?: "attachment"
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Не удалось прочитать выбранный файл.")
                    require(bytes.size <= 12 * 1024 * 1024) { "Файл больше лимита 12 МБ." }
                    AttachmentUpload(name, mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
            }
            result.onSuccess { attachment ->
                repository.send(
                    conversation.id,
                    attachment.name,
                    _state.value.selectedChannelId,
                    attachment = attachment
                ).onSuccess { refreshMessages() }
                    .onFailure { _state.value = _state.value.copy(error = it.message) }
            }.onFailure {
                _state.value = _state.value.copy(error = it.message)
            }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun toggleFavorite(messageId: String) {
        val next = _state.value.favorites.toMutableSet()
        if (!next.add(messageId)) next.remove(messageId)
        local.edit().putStringSet("favorites", next).apply()
        _state.value = _state.value.copy(favorites = next)
    }

    fun deleteForMe(messageId: String) {
        val next = _state.value.hiddenMessages.toMutableSet()
        next.add(messageId)
        local.edit().putStringSet("hidden_messages", next).apply()
        _state.value = _state.value.copy(hiddenMessages = next)
    }

    fun deleteForEveryone(messageId: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.deleteForEveryone(conversation.id, messageId)
                .onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun forwardMessage(message: MessengerMessage, recipient: MessengerUser) {
        val userId = recipient.id?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.openDm(userId).onSuccess { destination ->
                val text = buildString {
                    append("Пересланное сообщение от ")
                    append(message.senderUsername ?: "Игрок")
                    append(":\n")
                    if (!message.body.isNullOrBlank()) append(message.body)
                    val attachment = message.attachment
                    if (attachment != null) {
                        if (isNotEmpty()) append("\n")
                        append("Вложение: ")
                        append(attachment.name ?: "файл")
                        attachment.url?.takeIf { it.isNotBlank() }?.let {
                            append("\n")
                            append(it)
                        }
                    }
                }
                repository.send(destination.id, text)
                    .onSuccess { refreshAll() }
                    .onFailure { _state.value = _state.value.copy(error = it.message) }
            }.onFailure {
                _state.value = _state.value.copy(error = it.message)
            }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun reportMessage(messageId: String, reason: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.sendReport(
                reason = reason,
                targetType = "message",
                targetId = messageId,
                conversationId = conversation.id
            ).onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun editMessage(messageId: String, text: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.edit(conversation.id, messageId, text)
                .onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun react(messageId: String, emoji: String) {
        val conversation = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.react(conversation.id, messageId, emoji)
                .onSuccess { refreshMessages() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun sendFriendRequest(username: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.sendFriendRequest(username)
                .onSuccess { refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun acceptFriendRequest(userId: String) {
        viewModelScope.launch {
            repository.acceptFriendRequest(userId)
                .onSuccess { refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun declineFriendRequest(userId: String) {
        viewModelScope.launch {
            repository.declineFriendRequest(userId)
                .onSuccess { refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun startDirectCall() {
        val conversation = _state.value.activeConversation ?: return
        val peer = conversation.peer ?: return
        val me = _state.value.me ?: return
        val peerId = peer.id ?: return
        val myId = me.id ?: me.uuid.orEmpty()
        viewModelScope.launch {
            voiceManager.startDirectCall(
                conversation.id,
                peerId,
                peer.username ?: "Игрок",
                myId
            )
        }
    }

    fun answerIncomingCall() {
        viewModelScope.launch { voiceManager.answerIncoming() }
    }

    fun declineIncomingCall() {
        viewModelScope.launch { voiceManager.declineIncoming() }
    }

    fun hangupVoiceCall() {
        viewModelScope.launch { voiceManager.hangup() }
    }

    fun toggleVoiceMute() {
        viewModelScope.launch { voiceManager.toggleMute() }
    }

    fun toggleVoiceSpeaker() {
        voiceManager.toggleSpeaker()
    }

    fun joinVoiceChannel(channelId: String) {
        val conversation = _state.value.activeConversation ?: return
        val me = _state.value.me ?: return
        val myId = me.id ?: me.uuid.orEmpty()
        if (myId.isBlank()) {
            showError("Не удалось определить ваш ID для голосового канала.")
            return
        }
        viewModelScope.launch {
            voiceManager.joinVoiceChannel(conversation.id, channelId, myId)
        }
    }

    fun openProfile(userId: String) {
        viewModelScope.launch {
            repository.loadProfile(userId).onSuccess {
                _state.value = _state.value.copy(profile = it)
            }.onFailure {
                _state.value = _state.value.copy(error = it.message)
            }
        }
    }

    fun closeProfile() {
        _state.value = _state.value.copy(profile = null)
    }

    private fun refreshMessages() {
        val active = _state.value.activeConversation ?: return
        viewModelScope.launch {
            repository.loadMessages(active.id, _state.value.selectedChannelId).onSuccess { items ->
                _state.value = _state.value.copy(messages = items.sortedBy { it.createdAt ?: 0L })
            }
        }
    }

    fun signOut() {
        if (_state.value.isRecording) stopVoiceRecording(send = false)
        if (voiceManagerDelegate.isInitialized()) voiceManager.resetSession()
        reconnectJob?.cancel()
        realtime?.close()
        realtime = null
        repository.signOut()
        _state.value = RiftUiState(
            favorites = _state.value.favorites,
            hiddenMessages = _state.value.hiddenMessages
        )
    }

    override fun onCleared() {
        if (_state.value.isRecording) stopVoiceRecording(send = false)
        if (voiceManagerDelegate.isInitialized()) voiceManager.close()
        reconnectJob?.cancel()
        realtime?.close()
        realtime = null
        super.onCleared()
    }
}
