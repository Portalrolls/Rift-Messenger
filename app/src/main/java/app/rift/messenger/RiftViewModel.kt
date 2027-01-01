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
import app.rift.messenger.data.Social
import app.rift.messenger.data.ServerAdmin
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
    val voice: MessengerVoiceUiState = MessengerVoiceUiState(),
    /** Кеш пользователей по id: ники, лица, статусы для сообщений и списков. */
    val people: Map<String, MessengerUser> = emptyMap(),
    /** Кто печатает в открытой беседе: userId -> время события. */
    val typing: Map<String, Long> = emptyMap(),
    val loadingOlder: Boolean = false,
    val historyEnd: Boolean = false,
    val replyTo: MessengerMessage? = null,
    val mutedChannels: Set<String> = emptySet(),
    val pinnedChannels: Set<String> = emptySet(),
    /** Время первого непрочитанного сообщения в открытом канале: черта «Новое». */
    val newDividerAt: Long? = null
) {
    fun person(id: String?): MessengerUser? = id?.let { people[it] }
    /** Настоящее имя отправителя — никогда не «Вы». */
    fun nameOf(id: String?, fallback: String? = null): String =
        person(id)?.shownName ?: fallback?.takeIf { it.isNotBlank() } ?: (if (id != null && id == me?.id) me?.shownName else null) ?: "Игрок"
}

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
            hiddenMessages = local.getStringSet("hidden_messages", emptySet())?.toSet().orEmpty(),
            mutedChannels = local.getStringSet("muted_channels", emptySet())?.toSet().orEmpty(),
            pinnedChannels = local.getStringSet("pinned_channels", emptySet())?.toSet().orEmpty()
        )
    )
    val state: StateFlow<RiftUiState> = _state.asStateFlow()

    private val voiceManagerDelegate = lazy {
        MessengerVoiceManager(application, repository) { voiceState ->
            Sounds.onVoicePhase(_state.value.voice.phase, voiceState.phase)
            val err = voiceState.error
            val fresh = err != null && err != _state.value.voice.error
            _state.value = _state.value.copy(voice = voiceState)
            // Раньше причина сброса звонка нигде не показывалась.
            if (fresh) showError(err!!)
        }
    }
    private val voiceManager by voiceManagerDelegate

    init {
        if (_state.value.authenticated) {
            refreshAll()
            refreshStickerInventory()
            startRealtime()
            startBackgroundFeeds()
        }
    }

    private var feedsJob: Job? = null
    private val seenNews = application.getSharedPreferences("rift_news_seen", 0)

    /** Опрос «Новостей» и ленты MC-Messenger: уведомление о новых публикациях. */
    private fun startBackgroundFeeds() {
        if (feedsJob?.isActive == true) return
        feedsJob = viewModelScope.launch {
            launch { runCatching { app.rift.messenger.data.Social.refreshSnapshot() } }
            while (isActive) {
                runCatching { checkFreshPosts() }
                delay(3 * 60_000L)
            }
        }
    }

    private suspend fun checkFreshPosts() {
        val fresh = NewsFeed.latest(getApplication())
        for ((source, post) in fresh) {
            val key = "last_$source"
            val last = seenNews.getString(key, null)
            if (last == null) { seenNews.edit().putString(key, post.id).apply(); continue }
            if (last == post.id) continue
            seenNews.edit().putString(key, post.id).apply()
            if (post.authorId.isNotBlank() && post.authorId == _state.value.me?.id) continue
            val title = if (source == "articles") "Новости: " + post.title.ifBlank { "новая статья" }
                else "MC-Messenger: " + post.authorName.ifBlank { "новая публикация" }
            val text = (post.title.takeIf { source != "articles" && it.isNotBlank() } ?: post.body)
                .replace(Regex("\\s+"), " ").take(180).ifBlank { "Новая публикация в ленте" }
            Notifications.show(getApplication(), Notifications.NEWS, title, text, key = "news_$source", tab = "news")
        }
    }

    /** Запоминает пользователей, чтобы везде показывать ники и лица. */
    private fun remember(users: Collection<MessengerUser?>) {
        val add = users.filterNotNull().filter { !it.id.isNullOrBlank() }
        if (add.isEmpty()) return
        val next = _state.value.people.toMutableMap()
        for (u in add) {
            val prev = next[u.id!!]
            next[u.id] = if (prev == null) u else u.copy(
                username = u.username ?: prev.username,
                skinUrl = u.skinUrl ?: prev.skinUrl,
                avatarUrl = u.avatarUrl ?: prev.avatarUrl,
                uuid = u.uuid ?: prev.uuid,
                provider = u.provider ?: prev.provider,
                bannerUrl = u.bannerUrl ?: prev.bannerUrl,
                presenceStatus = u.presenceStatus ?: prev.presenceStatus,
                lastSeenAt = maxOf(u.lastSeenAt, prev.lastSeenAt),
                verified = u.verified || prev.verified,
                nickname = u.nickname ?: prev.nickname,
                roleIds = u.roleIds.ifEmpty { prev.roleIds },
                role = u.role ?: prev.role
            )
        }
        _state.value = _state.value.copy(people = next)
    }

    fun completeElySignIn(accessToken: String, skinUrl: String?, refreshToken: String?) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.createMessengerSession(accessToken, skinUrl, provider = "ely").onSuccess { session ->
                refreshToken?.let { vault.elyRefreshToken = it }
                vault.gameAccessToken = accessToken
                _state.value = _state.value.copy(authenticated = true, me = session.user, busy = false)
                remember(listOf(session.user))
                refreshAll()
                refreshStickerInventory()
                startRealtime()
                startBackgroundFeeds()
            }.onFailure {
                _state.value = _state.value.copy(busy = false, error = it.message ?: "Не удалось войти через Ely.by.")
            }
        }
    }

    fun setReplyTo(message: MessengerMessage?) {
        _state.value = _state.value.copy(replyTo = message)
    }

    fun toggleChannelFlag(kind: String, channelId: String) {
        val current = if (kind == "mute") _state.value.mutedChannels else _state.value.pinnedChannels
        val next = current.toMutableSet().apply { if (!add(channelId)) remove(channelId) }
        local.edit().putStringSet(if (kind == "mute") "muted_channels" else "pinned_channels", next).apply()
        _state.value = if (kind == "mute") _state.value.copy(mutedChannels = next) else _state.value.copy(pinnedChannels = next)
    }

    fun markRead(conversationId: String) {
        viewModelScope.launch { repository.markConversationRead(conversationId) }
        // Локальный маркер «прочитано» для черты «Новое».
        seenRead.edit().putLong(readKey(conversationId, _state.value.selectedChannelId), System.currentTimeMillis()).apply()
        _state.value = _state.value.copy(
            conversations = _state.value.conversations.map {
                if (it.id == conversationId) it.copy(unreadCount = 0, mentionCount = 0) else it
            },
            newDividerAt = null
        )
    }

    private val seenRead by lazy { getApplication<Application>().getSharedPreferences("rift_channel_read", 0) }
    private fun readKey(conversationId: String?, channelId: String?): String =
        (conversationId.orEmpty() + "|" + channelId.orEmpty())

    private fun lastReadAt(conversationId: String?, channelId: String?): Long =
        seenRead.getLong(readKey(conversationId, channelId), 0L)

    /**
     * Канал реально открыт и сообщения загружены: запоминаем границу «Новое» до отметки,
     * затем пишем маркер и снимаем счётчик беседы. Серверу о прочтении докладываем один раз
     * на открытие, чтобы счётчики остальных каналов сервера не обнулялись раньше времени.
     */
    private fun markChannelSeen(conversationId: String, channelId: String?, messages: List<MessengerMessage>) {
        val meId = _state.value.me?.id
        val prev = lastReadAt(conversationId, channelId)
        val firstUnread = messages.firstOrNull { (it.createdAt ?: 0L) > prev && it.senderId != null && it.senderId != meId }
        val newest = messages.maxOfOrNull { it.createdAt ?: 0L } ?: System.currentTimeMillis()
        seenRead.edit().putLong(readKey(conversationId, channelId), maxOf(newest, System.currentTimeMillis())).apply()
        _state.value = _state.value.copy(newDividerAt = firstUnread?.createdAt)
        // Серверу докладываем о прочтении отдельно от черты «Новое»: markRead сбросил бы её.
        if (_state.value.conversations.firstOrNull { it.id == conversationId }?.let { it.unreadCount > 0 || it.mentionCount > 0 } == true ||
            prev == 0L) {
            viewModelScope.launch { repository.markConversationRead(conversationId) }
            _state.value = _state.value.copy(conversations = _state.value.conversations.map {
                if (it.id == conversationId) it.copy(unreadCount = 0, mentionCount = 0) else it
            })
        }
    }

    private var lastTypingSent = 0L
    fun notifyTyping() {
        val conversation = _state.value.activeConversation ?: return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 3_000) return
        lastTypingSent = now
        viewModelScope.launch { repository.sendTyping(conversation.id, _state.value.selectedChannelId) }
    }

    /** Подгрузка старой истории: before = время самого старого сообщения. */
    fun loadOlder() {
        val st = _state.value
        val conversation = st.activeConversation ?: return
        if (st.loadingOlder || st.historyEnd || st.loading) return
        val oldest = st.messages.firstOrNull()?.createdAt ?: return
        _state.value = st.copy(loadingOlder = true)
        viewModelScope.launch {
            repository.loadMessages(conversation.id, st.selectedChannelId, before = oldest).onSuccess { older ->
                val cur = _state.value
                if (cur.activeConversation?.id != conversation.id) return@onSuccess
                val known = cur.messages.mapTo(HashSet()) { it.id }
                val add = older.filter { it.id !in known }
                _state.value = cur.copy(
                    messages = (add + cur.messages).sortedBy { it.createdAt ?: 0L },
                    loadingOlder = false,
                    historyEnd = add.isEmpty()
                )
            }.onFailure {
                _state.value = _state.value.copy(loadingOlder = false, error = it.message)
            }
        }
    }

    /** Найти профиль пользователя для всплывающей карточки (без перехода). */
    suspend fun fetchProfile(userId: String): MessengerUser? =
        repository.loadProfile(userId).getOrNull()?.let { remember(listOf(it)); _state.value.people[userId] ?: it } ?: _state.value.people[userId]

    fun searchUsers(query: String, onResult: (List<MessengerUser>) -> Unit) {
        viewModelScope.launch { onResult(repository.searchUsers(query).getOrNull().orEmpty()) }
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
                vault.gameAccessToken = minecraft.accessToken
                _state.value = _state.value.copy(
                    authenticated = true,
                    me = session.user,
                    busy = false
                )
                remember(listOf(session.user))
                refreshAll()
                refreshStickerInventory()
                startRealtime()
                startBackgroundFeeds()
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
        val stream = MessengerRealtime()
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
        fun str(o: com.google.gson.JsonObject?, key: String): String? =
            o?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
        val nestedMessage = payload.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
        val conversationId = str(payload, "conversationId") ?: str(nestedMessage, "conversationId")
        val activeId = _state.value.activeConversation?.id
        val isActive = conversationId != null && conversationId == activeId

        when (eventName) {
            "message" -> {
                val message = app.rift.messenger.data.Parse.message(nestedMessage ?: payload, _state.value.me?.id)
                val channelId = message?.channelId ?: str(payload, "channelId")
                if (message != null) {
                    remember(listOf(MessengerUser(id = message.senderId, username = message.senderUsername)))
                    val mine = message.senderId != null && message.senderId == _state.value.me?.id
                    if (!mine && channelId == null) Sounds.play("message")
                    val sameChannel = channelId == null || channelId == _state.value.selectedChannelId
                    if (isActive && sameChannel) {
                        val cur = _state.value
                        // Заменяем «отправляется…» на настоящее сообщение, дубли по id не добавляем.
                        val base = cur.messages.filterNot { it.pending && mine && it.body == message.body }
                        val next = if (base.any { it.id == message.id }) base.map { if (it.id == message.id) message else it }
                            else base + message
                        _state.value = cur.copy(messages = next.sortedBy { it.createdAt ?: 0L },
                            typing = cur.typing - (message.senderId ?: ""))
                        if (!mine) {
                            viewModelScope.launch { repository.markConversationRead(conversationId!!) }
                            seenRead.edit().putLong(readKey(conversationId, channelId), System.currentTimeMillis()).apply()
                        }
                    }
                    // Другой канал открытого сервера: счётчик на канале растёт сразу.
                    if (!mine && isActive && !sameChannel && channelId != null) {
                        val d = _state.value.serverDetails
                        if (d != null) _state.value = _state.value.copy(serverDetails = d.copy(channels = d.channels.copy(channels = d.channels.channels.map {
                            if (it.id == channelId) it.copy(unreadCount = it.unreadCount + 1) else it
                        })))
                    }
                    if (!mine && !(isActive && sameChannel && appVisible) && !(!appVisible && BackgroundSync.running)) notifyIncoming(conversationId, channelId, message)
                }
                refreshConversationsQuietly()
            }
            "message_deleted" -> {
                val id = str(payload, "messageId") ?: str(payload, "id") ?: str(nestedMessage, "id")
                if (isActive && id != null) {
                    _state.value = _state.value.copy(messages = _state.value.messages.map {
                        if (it.id == id) it.copy(deleted = true, body = null, attachment = null) else it
                    })
                } else if (isActive) refreshMessages()
            }
            "reaction", "message_edited", "message_updated", "pin", "pins" -> {
                if (isActive) {
                    val updated = app.rift.messenger.data.Parse.message(nestedMessage, _state.value.me?.id)
                    if (updated != null && _state.value.messages.any { it.id == updated.id }) {
                        _state.value = _state.value.copy(messages = _state.value.messages.map { if (it.id == updated.id) updated else it })
                    } else refreshMessages()
                }
            }
            "typing" -> {
                val userId = str(payload, "userId") ?: return
                if (userId == _state.value.me?.id || !isActive) return
                val channel = str(payload, "channelId")
                if (channel != null && _state.value.selectedChannelId != null && channel != _state.value.selectedChannelId) return
                str(payload, "username")?.let { remember(listOf(MessengerUser(id = userId, username = it))) }
                _state.value = _state.value.copy(typing = _state.value.typing + (userId to System.currentTimeMillis()))
                viewModelScope.launch {
                    delay(6_000)
                    val ts = _state.value.typing[userId] ?: return@launch
                    if (System.currentTimeMillis() - ts >= 5_500) _state.value = _state.value.copy(typing = _state.value.typing - userId)
                }
            }
            "presence", "activity" -> {
                val userId = str(payload, "userId") ?: return
                val prev = _state.value.people[userId]
                val user = (prev ?: MessengerUser(id = userId)).copy(
                    username = str(payload, "username") ?: prev?.username,
                    presenceStatus = str(payload, "presenceStatus") ?: prev?.presenceStatus,
                    lastSeenAt = app.rift.messenger.data.Parse.run { payload.time("lastSeenAt") } ?: System.currentTimeMillis()
                )
                _state.value = _state.value.copy(people = _state.value.people + (userId to user))
                if (userId == _state.value.me?.id) _state.value = _state.value.copy(me = _state.value.me?.copy(presenceStatus = user.presenceStatus))
            }
            "read" -> refreshConversationsQuietly()
            "conversation", "conversation_updated", "member_changed", "member_muted", "member_unmuted" -> {
                val deleted = payload.get("deleted")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
                if (deleted && isActive) closeConversation()
                refreshConversationsQuietly()
                if (isActive && !deleted) reloadServerDetails(conversationId!!)
            }
            "channels" -> {
                val active = _state.value.activeConversation
                if (active != null && active.id == conversationId && active.peer == null) reloadServerDetails(active.id)
            }
            "social" -> viewModelScope.launch {
                runCatching { app.rift.messenger.data.Social.refreshSnapshot() }
                runCatching { checkFreshPosts() }
            }
            "news", "news_created", "news_post", "post_published", "article", "announcement" ->
                viewModelScope.launch { runCatching { checkFreshPosts() } }
            "friend" -> refreshAll()
            "game_invite" -> {
                val from = str(payload, "fromUsername") ?: str(payload, "username") ?: "Друг"
                Notifications.show(getApplication(), Notifications.MESSAGES, from, "Приглашает в мир по сети", key = "invite_$from")
            }
            "signal" -> viewModelScope.launch { voiceManager.handleSignal(payload) }
            "voice" -> viewModelScope.launch { voiceManager.handleVoiceEvent(payload) }
            "voice_mod" -> viewModelScope.launch { voiceManager.handleVoiceMod(payload) }
            else -> Unit
        }
    }

    /** Видно ли приложение пользователю (ставит Activity). */
    @Volatile var appVisible: Boolean = true

    private fun notifyIncoming(conversationId: String?, channelId: String?, message: MessengerMessage) {
        val st = _state.value
        val conversation = st.conversations.firstOrNull { it.id == conversationId }
        if (channelId != null && channelId in st.mutedChannels) return
        val me = st.me
        val body = message.body.orEmpty()
        val myNames = listOfNotNull(me?.username, me?.nickname).map { "@" + it.lowercase() }
        val lower = body.lowercase()
        val mentioned = myNames.any { lower.contains(it) } || lower.contains("@everyone") || lower.contains("@here") ||
            (message.replyTo?.senderId != null && message.replyTo.senderId == me?.id)
        val direct = conversation?.isDirect == true || conversation == null && channelId == null
        if (!direct && !mentioned) return
        val sender = st.nameOf(message.senderId, message.senderUsername)
        val title = if (direct) "Личное сообщение" else (conversation?.title ?: "Сервер")
        val text = when {
            message.attachment != null && body.isBlank() -> if (message.attachment.isImage) "Изображение" else "Вложение: " + (message.attachment.name ?: "файл")
            body.startsWith("[[sticker:") -> "Стикер"
            else -> body.take(300)
        }.let { "$sender: $it" }
        Notifications.show(getApplication(), if (direct) Notifications.MESSAGES else Notifications.MENTIONS, title, text,
            key = "conv_" + (conversationId ?: sender), conversationId = conversationId)
    }

    private var quietRefresh: Job? = null
    private fun refreshConversationsQuietly() {
        if (quietRefresh?.isActive == true) return
        quietRefresh = viewModelScope.launch {
            delay(350)
            repository.loadConversations().onSuccess { list ->
                _state.value = _state.value.copy(conversations = list)
                remember(list.flatMap { it.members + listOfNotNull(it.peer) })
            }
        }
    }

    fun openConversationById(conversationId: String) {
        val known = _state.value.conversations.firstOrNull { it.id == conversationId }
        if (known != null) { openConversation(known); return }
        viewModelScope.launch {
            repository.loadConversations().onSuccess { list ->
                _state.value = _state.value.copy(conversations = list)
                list.firstOrNull { it.id == conversationId }?.let { openConversation(it) }
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            val meResult = repository.loadMe()
            val chatsResult = repository.loadConversations()
            val friendsResult = repository.loadFriends()

            meResult.getOrNull()?.let { u -> u.id?.let { id -> vault.rememberCurrent(id, u.shownName) } }
            _state.value = _state.value.copy(
                loading = false,
                me = meResult.getOrNull() ?: _state.value.me,
                conversations = chatsResult.getOrNull().orEmpty(),
                friends = friendsResult.getOrNull()?.friends.orEmpty(),
                incomingRequests = friendsResult.getOrNull()?.incoming.orEmpty(),
                outgoingRequests = friendsResult.getOrNull()?.outgoing.orEmpty(),
                authenticated = !vault.readToken().isNullOrBlank()
            )
            remember(
                listOfNotNull(meResult.getOrNull()) +
                    chatsResult.getOrNull().orEmpty().flatMap { it.members + listOfNotNull(it.peer) } +
                    friendsResult.getOrNull()?.friends.orEmpty() +
                    friendsResult.getOrNull()?.incoming.orEmpty() +
                    friendsResult.getOrNull()?.outgoing.orEmpty()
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
            error = null,
            historyEnd = false,
            typing = emptyMap(),
            replyTo = null
        )
        remember(conversation.members + listOfNotNull(conversation.peer))
        // Прочтение и черта «Новое» — в markChannelSeen после загрузки сообщений: так счётчик
        // беседы не обнуляется до реального просмотра, а первый вход показывает границу непрочитанного.
        _state.value = _state.value.copy(newDividerAt = null)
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
                    remember(details.conversation.members)
                    _state.value = _state.value.copy(
                        serverDetails = details,
                        selectedChannelId = chosenChannel
                    )
                    launch {
                        repository.loadRoles(conversation.id).onSuccess { roles ->
                            if (_state.value.activeConversation?.id == conversation.id)
                                _state.value = _state.value.copy(serverRoles = roles.sortedByDescending { it.position })
                        }
                    }
                    launch { runCatching { Social.loadServer(conversation.id) } }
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
                markChannelSeen(conversation.id, chosenChannel, messages)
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
        val details = _state.value.serverDetails
        _state.value = _state.value.copy(
            selectedChannelId = channelId,
            // Открыли канал — его счётчик гаснет сразу, не дожидаясь сервера.
            serverDetails = details?.copy(channels = details.channels.copy(channels = details.channels.channels.map {
                if (it.id == channelId) it.copy(unreadCount = 0, mentionCount = 0) else it
            })),
            messages = emptyList(),
            loading = true,
            historyEnd = false,
            typing = emptyMap(),
            replyTo = null,
            newDividerAt = null
        )
        viewModelScope.launch {
            repository.loadMessages(conversation.id, channelId).onSuccess { messages ->
                _state.value = _state.value.copy(
                    messages = messages.sortedBy { it.createdAt ?: 0L },
                    loading = false
                )
                markChannelSeen(conversation.id, channelId, messages)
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

    /** Мост для Pixi: агент читает и пишет в чаты от имени пользователя (после подтверждения). */
    internal val pixiBridge: app.rift.messenger.agent.PixiBridge = object : app.rift.messenger.agent.PixiBridge {
        override fun state() = _state.value
        override suspend fun openDm(userId: String) = repository.openDm(userId).onSuccess { conv ->
            if (_state.value.conversations.none { it.id == conv.id }) _state.value = _state.value.copy(conversations = _state.value.conversations + conv)
        }
        override suspend fun channels(conversationId: String) = repository.loadServerDetails(conversationId).map { it.channels.channels }
        override suspend fun send(conversationId: String, channelId: String?, text: String) = repository.send(conversationId, text, channelId).map { }
        override suspend fun read(conversationId: String, channelId: String?) = repository.loadMessages(conversationId, channelId)
        override suspend fun searchUsers(query: String) = repository.searchUsers(query)
        override fun open(conversation: Conversation, channelId: String?) = openConversation(conversation, channelId)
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

    private val presencePrefs by lazy { getApplication<Application>().getSharedPreferences("rift_presence", android.content.Context.MODE_PRIVATE) }
    private var presenceJob: kotlinx.coroutines.Job? = null

    /** Выбранный статус (online/idle/dnd/offline) — как cv2.presence в ПК-клиенте. */
    private val wantedPresence: String get() = presencePrefs.getString("status", "online") ?: "online"

    /**
     * Приложение на экране: сообщаем серверу свой статус сразу и раз в минуту,
     * как hydrateMessenger → POST /presence в MC-Messenger. Иначе друзья видят «не в сети».
     */
    fun onAppVisible(visible: Boolean) {
        appVisible = visible
        presenceJob?.cancel()
        if (!visible) return
        presenceJob = viewModelScope.launch {
            while (true) {
                val status = wantedPresence
                if (vault.readToken().isNullOrBlank()) { delay(5_000); continue }
                repository.setPresence(status).onSuccess {
                    _state.value.me?.let { me -> if (me.presenceStatus != status) _state.value = _state.value.copy(me = me.copy(presenceStatus = status)) }
                }
                delay(60_000)
            }
        }
    }

    fun setPresence(status: String) {
        presencePrefs.edit().putString("status", status).apply()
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

    /** Создание своего сервера, как «Создайте свой сервер» в MC-Messenger. */
    fun createServer(title: String, description: String, image: android.net.Uri?) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            val avatar = image?.let { ServerAdmin.imageDataUrl(getApplication(), it, 512) }
            ServerAdmin.create(title, description, avatar)
                .onSuccess { id ->
                    repository.loadConversations().onSuccess { list ->
                        _state.value = _state.value.copy(conversations = list)
                        list.firstOrNull { it.id == id }?.let { openConversation(it) }
                    }
                }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
            _state.value = _state.value.copy(busy = false)
        }
    }

    /** Перечитать сервер после правки настроек: название, значок, обложка. */
    fun reloadServer(id: String) {
        viewModelScope.launch {
            Social.loadServer(id)
            repository.loadConversations().onSuccess { list ->
                val fresh = list.firstOrNull { it.id == id }
                val active = _state.value.activeConversation
                _state.value = _state.value.copy(
                    conversations = list,
                    activeConversation = if (active?.id == id && fresh != null) fresh else active,
                    serverDetails = _state.value.serverDetails?.let { d -> if (d.conversation.id == id && fresh != null) d.copy(conversation = fresh) else d }
                )
            }
        }
    }

    fun leaveServer(id: String) {
        val meId = _state.value.me?.id ?: return
        viewModelScope.launch {
            ServerAdmin.leave(id, meId)
                .onSuccess { if (_state.value.activeConversation?.id == id) closeConversation(); refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun deleteServer(id: String) {
        viewModelScope.launch {
            ServerAdmin.delete(id)
                .onSuccess { if (_state.value.activeConversation?.id == id) closeConversation(); refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun setServerNickname(id: String, nickname: String) {
        val meId = _state.value.me?.id ?: return
        viewModelScope.launch {
            ServerAdmin.setNickname(id, meId, nickname).onFailure { _state.value = _state.value.copy(error = it.message) }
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
        Sounds.play("send")
        val reply = replyToId ?: _state.value.replyTo?.id
        val me = _state.value.me
        val temp = MessengerMessage(
            id = "pending-" + System.nanoTime(), senderId = me?.id, senderUsername = me?.username,
            body = value, createdAt = System.currentTimeMillis(), replyToId = reply,
            replyTo = _state.value.replyTo?.let { app.rift.messenger.data.MessageReply(it.id, it.senderId, it.senderUsername, it.body, it.deleted, it.attachment?.name) },
            channelId = _state.value.selectedChannelId, pending = true
        )
        _state.value = _state.value.copy(messages = _state.value.messages + temp, replyTo = null)
        viewModelScope.launch {
            repository.send(conversation.id, value, _state.value.selectedChannelId, reply)
                .onSuccess { sent ->
                    val cur = _state.value
                    _state.value = cur.copy(messages = cur.messages.filterNot { it.id == temp.id }.let { list ->
                        if (sent != null && list.none { it.id == sent.id }) (list + sent).sortedBy { it.createdAt ?: 0L } else list
                    })
                    if (sent == null) refreshMessages()
                }
                .onFailure {
                    _state.value = _state.value.copy(error = it.message, messages = _state.value.messages.filterNot { m -> m.id == temp.id })
                }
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

    fun joinPublicServer(conversationId: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, error = null)
            repository.joinPublicConversation(conversationId).onSuccess { conv ->
                _state.value = _state.value.copy(busy = false)
                refreshAll()
                openConversation(conv)
            }.onFailure { _state.value = _state.value.copy(busy = false, error = it.message ?: "Не удалось вступить на сервер.") }
        }
    }

    fun blockUser(userId: String) {
        viewModelScope.launch {
            repository.blockUser(userId).onSuccess { refreshAll() }
                .onFailure { _state.value = _state.value.copy(error = it.message) }
        }
    }

    fun reportUser(userId: String, reason: String = "Нарушение правил") {
        viewModelScope.launch {
            repository.sendReport(reason = reason, targetType = "user", targetId = userId, conversationId = _state.value.activeConversation?.id)
                .onFailure { _state.value = _state.value.copy(error = it.message) }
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
            _state.value = _state.value.copy(messages = _state.value.messages.map { m ->
                if (m.id != messageId) m else {
                    val existing = m.reactions.firstOrNull { it.emoji == emoji }
                    val next = when {
                        existing == null -> m.reactions + app.rift.messenger.data.MessageReaction(emoji, 1, true)
                        existing.me -> m.reactions.mapNotNull { if (it.emoji == emoji) it.copy(count = it.count - 1, me = false).takeIf { r -> r.count > 0 } else it }
                        else -> m.reactions.map { if (it.emoji == emoji) it.copy(count = it.count + 1, me = true) else it }
                    }
                    m.copy(reactions = next)
                }
            })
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
        voiceManager.peerNameSelf = me.shownName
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

    fun toggleVoiceDeafen() {
        viewModelScope.launch { voiceManager.toggleDeafen() }
    }

    /** Применить скин к аккаунту игры (Minecraft или Ely.by), как applyCosmetics в клиенте. */
    suspend fun applySkin(png: ByteArray, slim: Boolean): app.rift.messenger.data.SkinApply.Outcome {
        val r = app.rift.messenger.data.SkinApply.applySkin(vault.gameAccessToken, vault.provider, png, slim)
        if (r.ok) refreshAll()
        return r
    }

    suspend fun applyCape(capeId: String?): app.rift.messenger.data.SkinApply.Outcome = app.rift.messenger.data.SkinApply.applyCape(vault.gameAccessToken, vault.provider, capeId)

    suspend fun myCapes(): List<app.rift.messenger.data.SkinApply.Cape> = app.rift.messenger.data.SkinApply.capes(vault.gameAccessToken, vault.provider, _state.value.me?.username)

    val gameProvider: String? get() = vault.provider

    fun startScreenShare(permission: android.content.Intent) {
        viewModelScope.launch { voiceManager.startScreenShare(permission) }
    }

    fun stopScreenShare() {
        viewModelScope.launch { voiceManager.stopScreenShare() }
    }

    /** Видео показа экрана от участника и EGL-контекст для отрисовки. */
    fun remoteScreen(userId: String): org.webrtc.VideoTrack? =
        if (voiceManagerDelegate.isInitialized()) voiceManager.remoteVideo[userId] else null

    val screenEgl: org.webrtc.EglBase.Context?
        get() = if (voiceManagerDelegate.isInitialized()) voiceManager.eglContext else null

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
            val cached = _state.value.people[userId]
            if (cached != null) _state.value = _state.value.copy(profile = cached)
            repository.loadProfile(userId).onSuccess {
                remember(listOf(it))
                _state.value = _state.value.copy(profile = _state.value.people[userId] ?: it)
            }.onFailure {
                if (cached == null) _state.value = _state.value.copy(profile = MessengerUser(id = userId))
            }
        }
    }

    fun closeProfile() {
        _state.value = _state.value.copy(profile = null)
    }

    private fun refreshMessages() {
        val active = _state.value.activeConversation ?: return
        viewModelScope.launch {
            val channel = _state.value.selectedChannelId
            repository.loadMessages(active.id, channel).onSuccess { items ->
                val cur = _state.value
                if (cur.activeConversation?.id != active.id || cur.selectedChannelId != channel) return@onSuccess
                val fresh = items.associateBy { it.id }
                val newest = items.minOfOrNull { it.createdAt ?: 0L } ?: 0L
                // Старые подгруженные страницы сохраняем, свежую часть берём с сервера.
                val older = cur.messages.filter { (it.createdAt ?: 0L) < newest && it.id !in fresh && !it.pending }
                _state.value = cur.copy(messages = (older + items).sortedBy { it.createdAt ?: 0L })
            }
        }
    }

    /** Аккаунты на устройстве (Microsoft и Ely.by), текущий — первым. */
    fun savedAccounts(): List<app.rift.messenger.security.TokenVault.SavedAccount> = vault.accounts()

    /** Данные для фоновой связи: кто я, какие беседы личные, как зовут людей. */
    fun backgroundSnapshot(): BackgroundSync.Snapshot {
        val st = _state.value
        val names = HashMap<String, String>()
        st.people.forEach { (id, u) -> names[id] = u.shownName }
        st.conversations.forEach { c -> c.peer?.id?.let { id -> names.putIfAbsent(id, c.peer.shownName) } }
        return BackgroundSync.Snapshot(
            meId = st.me?.id,
            myNames = listOfNotNull(st.me?.username, st.me?.nickname),
            direct = st.conversations.filter { it.isDirect }.map { it.id }.toSet(),
            titles = st.conversations.associate { it.id to (it.title ?: it.peer?.shownName ?: "беседа") },
            names = names,
            muted = st.mutedChannels
        )
    }

    private fun dropSession() {
        BackgroundSync.stop(getApplication())
        if (_state.value.isRecording) stopVoiceRecording(send = false)
        if (voiceManagerDelegate.isInitialized()) voiceManager.resetSession()
        reconnectJob?.cancel()
        feedsJob?.cancel()
        realtime?.close()
        realtime = null
        repository.signOut()
    }

    /** Переключиться на сохранённый аккаунт без повторного входа. */
    fun switchAccount(id: String) {
        if (_state.value.me?.id == id) return
        val keep = _state.value
        dropSession()
        if (!vault.restore(id)) { _state.value = RiftUiState(favorites = keep.favorites, hiddenMessages = keep.hiddenMessages); return }
        _state.value = RiftUiState(favorites = keep.favorites, hiddenMessages = keep.hiddenMessages, authenticated = true)
        refreshAll()
        refreshStickerInventory()
        startRealtime()
        startBackgroundFeeds()
    }

    /** Войти ещё в один аккаунт: текущий остаётся в списке сохранённых. */
    fun addAccount() {
        _state.value.me?.let { u -> u.id?.let { vault.rememberCurrent(it, u.shownName) } }
        val keep = _state.value
        dropSession()
        _state.value = RiftUiState(favorites = keep.favorites, hiddenMessages = keep.hiddenMessages)
    }

    fun forgetAccount(id: String) = vault.forget(id)

    fun signOut() {
        BackgroundSync.stop(getApplication())
        _state.value.me?.id?.let { vault.forget(it) }
        if (_state.value.isRecording) stopVoiceRecording(send = false)
        if (voiceManagerDelegate.isInitialized()) voiceManager.resetSession()
        reconnectJob?.cancel()
        feedsJob?.cancel()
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
