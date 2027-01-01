package app.rift.messenger

import android.Manifest
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.*
import app.rift.messenger.security.TokenVault
import coil3.compose.AsyncImage
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.rememberLottieComposition
import kotlinx.coroutines.launch

internal val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🔥")

internal val EMOJI_SET = listOf(
    "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "🙂", "😉", "😊", "😇", "🥰", "😍", "🤩", "😘",
    "😋", "😛", "😜", "🤪", "😝", "🤑", "🤗", "🤭", "🤫", "🤔", "🤐", "🤨", "😐", "😑", "😶", "😏",
    "😒", "🙄", "😬", "😮‍💨", "🤥", "😌", "😔", "😪", "😴", "😷", "🤒", "🤕", "🤢", "🤮", "🥵", "🥶",
    "🥴", "😵", "🤯", "🤠", "🥳", "😎", "🤓", "🧐", "😕", "😟", "🙁", "😮", "😯", "😲", "😳", "🥺",
    "😦", "😧", "😨", "😰", "😥", "😢", "😭", "😱", "😖", "😣", "😞", "😓", "😩", "😫", "🥱", "😤",
    "😡", "😠", "🤬", "😈", "👿", "💀", "☠️", "💩", "🤡", "👻", "👽", "🤖", "😺", "😸", "😹", "😻",
    "👍", "👎", "👌", "✌️", "🤞", "🤟", "🤘", "🤙", "👈", "👉", "👆", "👇", "☝️", "✋", "🤚", "🖐️",
    "👋", "🤝", "🙏", "💪", "👀", "🧠", "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "💔", "❣️",
    "💯", "💢", "💥", "💫", "💦", "🔥", "✨", "⭐", "🌟", "🎉", "🎊", "🎁", "🏆", "🎮", "⚔️", "🛡️",
    "⛏️", "🪓", "🧱", "🌲", "🌍", "☀️", "🌙", "❄️", "⛄", "🎄", "🍕", "🍔", "🍟", "🍩", "🍪", "☕"
)

private val STICKER_RE = Regex("^\\[\\[sticker:(\\d+)]]$")

private sealed interface ChatRow {
    data class Day(val label: String, val key: String) : ChatRow
    data class Msg(val message: MessengerMessage, val head: Boolean, val gallery: List<MessengerMessage>? = null) : ChatRow
    /** Разделитель «Новое»: граница первого непрочитанного сообщения при первом просмотре. */
    object New : ChatRow
}

/** Текст сообщения без имени файла, которое сайт кладёт в body вместе с вложением. */
private fun visibleBody(m: MessengerMessage): String = m.body.orEmpty().let { b ->
    val att = m.attachment
    if (att != null && (b.trim() == att.name?.trim() || (att.isImage && Regex("^[^\\s/]+\\.(png|jpe?g|gif|webp|bmp|heic)$", RegexOption.IGNORE_CASE).matches(b.trim())))) "" else b
}

/** Фото без текста, которое можно склеить с соседними в одну карусель. */
private fun isBareImage(m: MessengerMessage): Boolean =
    !m.deleted && m.kind != "system" && m.attachment?.isImage == true && visibleBody(m).isBlank() && m.replyTo == null && m.replyToId == null

private fun buildRows(messages: List<MessengerMessage>, hidden: Set<String>, newFromTs: Long = 0L): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    var lastDay = ""
    var prev: MessengerMessage? = null
    for (m in messages) {
        if (m.id in hidden) continue
        val ts = m.createdAt ?: 0L
        if (newFromTs > 0L && ts >= newFromTs && out.none { it is ChatRow.New }) {
            // Черта «Новое» идёт после дневного разделителя, но перед самим сообщением.
            out += ChatRow.New
        }
        val day = if (ts > 0) formatDay(ts) else ""
        if (day.isNotEmpty() && day != lastDay) {
            out += ChatRow.Day(day, "day_$day"); lastDay = day; prev = null
        }
        val p = prev
        // Сервер принимает одно вложение на сообщение, поэтому альбом — это серия фото подряд.
        val last = out.lastOrNull() as? ChatRow.Msg
        if (p != null && last != null && isBareImage(m) && isBareImage(last.message) && p.senderId == m.senderId &&
            ((m.createdAt ?: 0) - (p.createdAt ?: 0)) <= 3 * 60_000) {
            out[out.size - 1] = last.copy(gallery = (last.gallery ?: listOf(last.message)) + m)
            prev = m
            continue
        }
        val head = p == null || p.senderId != m.senderId || m.replyTo != null || m.replyToId != null ||
            ((m.createdAt ?: 0) - (p.createdAt ?: 0)) > 7 * 60_000 || p.kind == "system"
        out += ChatRow.Msg(m, head)
        prev = m
    }
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatView(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onShowMembers: () -> Unit,
) {
    val conversation = state.activeConversation ?: return
    val channels = state.serverDetails?.channels?.channels.orEmpty()
    val channel = channels.firstOrNull { it.id == state.selectedChannelId }
    val peer = conversation.peer?.let { state.person(it.id) ?: it }
    val title = when {
        peer != null -> peer.shownName
        channel != null -> channel.name
        else -> conversation.title ?: "Чат"
    }
    val me = state.me
    val myNames = remember(me) { setOfNotNull(me?.username?.lowercase(), me?.nickname?.lowercase()) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    var field by remember(conversation.id, state.selectedChannelId) { mutableStateOf(TextFieldValue("")) }
    var editing by remember { mutableStateOf<MessengerMessage?>(null) }
    var menuFor by remember { mutableStateOf<MessengerMessage?>(null) }
    var reactFor by remember { mutableStateOf<MessengerMessage?>(null) }
    var forwarding by remember { mutableStateOf<MessengerMessage?>(null) }
    var reporting by remember { mutableStateOf<MessengerMessage?>(null) }
    var showPlus by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var showStickers by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showPins by remember { mutableStateOf(false) }
    var showThread by remember { mutableStateOf(RiftPrefs.voiceThread) }
    var viewGallery by remember { mutableStateOf<Pair<List<MessengerMessage>, Int>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::sendAttachment) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) viewModel.startVoiceRecording() else viewModel.showError("Для голосового сообщения нужен доступ к микрофону.")
    }
    val callPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) viewModel.startDirectCall() else viewModel.showError("Для звонка нужен доступ к микрофону.")
    }

    // Права канала: роли, переопределения и вид канала — закрытый канал больше не выглядит открытым.
    val myRoles = remember(state.serverRoles, me?.roleIds, state.serverDetails?.conversation?.members) {
        val meRow = state.serverDetails?.conversation?.members?.firstOrNull { it.id == me?.id } ?: conversation.members.firstOrNull { it.id == me?.id }
        val ids = (meRow?.roleIds ?: me?.roleIds).orEmpty()
        state.serverRoles.filter { it.id in ids }
    }
    val canWrite = remember(channel, myRoles, state.serverDetails?.conversation?.id) {
        ChannelPerms.canSend(channel, myRoles, me?.id, conversation.myRole in setOf("owner", "admin") ||
            conversation.members.firstOrNull { it.id == me?.id }?.role == "owner" ||
            conversation.members.firstOrNull { it.id == me?.id }?.role == "admin")
    }
    val visibleMessages = remember(state.messages, searchQuery, showSearch) {
        if (showSearch && searchQuery.isNotBlank()) state.messages.filter { it.body.orEmpty().contains(searchQuery, true) } else state.messages
    }
    val rows = remember(visibleMessages, state.hiddenMessages, state.newDividerAt) { buildRows(visibleMessages, state.hiddenMessages, state.newDividerAt ?: 0L) }
    val stickers = remember(state.stickers, state.myStickers) { (state.stickers + state.myStickers).associateBy { it.id } }

    Column(Modifier.fillMaxSize().background(RiftBg)) {
        // Шапка
        Row(Modifier.fillMaxWidth().background(RiftPanel).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            if (peer != null) {
                FaceAvatar(peer, 30.dp, showStatus = true, modifier = Modifier.clickable { peer.id?.let(onOpenProfile) })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable { peer.id?.let(onOpenProfile) }) {
                    NameLine(peer, title, fontSize = 15.sp)
                    Text(presenceLabel(peer), color = RiftText.copy(alpha = 0.62f), fontSize = 12.sp, maxLines = 1, style = TightStatus)
                }
                IconButton(onClick = { callPermission.launch(Manifest.permission.RECORD_AUDIO) }) { McIcon("newchatV2/call.svg", 19.dp, tint = RiftText, description = "Позвонить") }
            } else {
                McIcon(channelIcon(channel), 18.dp, tint = RiftMuted)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val topic = channel?.topic ?: conversation.description
                    if (!topic.isNullOrBlank()) Text(topic, color = RiftMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (channel?.isVoice == true) IconButton(onClick = { showThread = !showThread; RiftPrefs.voiceThread = showThread }) {
                    McIcon("newchatV2/chat.svg", 19.dp, tint = if (showThread) RiftText else RiftFaint, description = if (showThread) "Скрыть ветку" else "Показать ветку")
                }
                IconButton(onClick = onShowMembers) { McIcon("newchatV2/showUserOrChatUsers.svg", 19.dp, tint = RiftText, description = "Участники") }
            }
            IconButton(onClick = { showPins = true }) { McIcon("newchatV2/pin.svg", 18.dp, tint = RiftText, description = "Закреплённые") }
            IconButton(onClick = { showSearch = !showSearch; if (!showSearch) searchQuery = "" }) { McIcon("newchatV2/search18.svg", 18.dp, tint = if (showSearch) RiftRed else RiftText, description = "Поиск в чате") }
        }
        AnimatedVisibility(showSearch, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            RiftSearchBox(searchQuery, { searchQuery = it }, "Поиск в чате", Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        HorizontalDivider(color = RiftBorder)

        if (channel?.isVoice == true) {
            // Страница голосового канала: сверху сцена, снизу ветка (скрывается иконкой в шапке).
            val stageH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.44f).dp
            VoiceStage(state, viewModel, channel, if (showThread) Modifier.height(stageH) else Modifier.weight(1f))
            if (showThread) HorizontalDivider(color = RiftBorder)
        } else if (state.voice.phase != "idle" && state.voice.phase != "incoming") {
            RiftVoiceControlsPanel(
                state = state.voice, me = me,
                people = state.people.mapKeys { it.key as String? },
                onMute = viewModel::toggleVoiceMute, onSpeaker = viewModel::toggleVoiceSpeaker, onHangup = viewModel::hangupVoiceCall,
                onScreenStart = viewModel::startScreenShare, onScreenStop = viewModel::stopScreenShare,
                videoFor = viewModel::remoteScreen, egl = viewModel.screenEgl
            )
        }

        if (channel?.isVoice == true && !showThread) return@Column
        // Лента сообщений
        val list = rememberLazyListState()
        val atBottom by remember { derivedStateOf { list.firstVisibleItemIndex <= 1 } }
        // reverseLayout: индекс 0 — самое новое сообщение, клавиатура не сдвигает ленту вверх пустотой.
        val reversed = remember(rows) { rows.asReversed() }
        val nearTop by remember(reversed.size) { derivedStateOf {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            reversed.isNotEmpty() && last >= reversed.size - 4
        } }
        LaunchedEffect(nearTop, state.loading, state.historyEnd) {
            if (nearTop && !state.loading && !state.historyEnd && state.messages.size >= 20) viewModel.loadOlder()
        }
        val newest = state.messages.lastOrNull()?.id
        LaunchedEffect(newest) { if (atBottom || state.messages.lastOrNull()?.senderId == me?.id) list.animateScrollToItem(0) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.messages.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = RiftRed, strokeWidth = 2.5.dp)
                rows.isEmpty() -> EmptyState(
                    if (peer != null) "Начало переписки с ${peer.shownName}" else "Добро пожаловать в #$title",
                    "Сообщений пока нет — напишите первым.",
                    Modifier.align(Alignment.Center)
                )
                else -> LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
                    itemsIndexed(reversed, key = { _, r -> when (r) { is ChatRow.Msg -> r.message.id; is ChatRow.Day -> r.key; ChatRow.New -> "row_new" } }, contentType = { _, r -> r::class }) { _, row ->
                        when (row) {
                            is ChatRow.Day -> DaySeparator(row.label)
                            ChatRow.New -> NewSeparator()
                            is ChatRow.Msg -> MessageItem(
                                message = row.message, head = row.head, state = state, myNames = myNames, stickers = stickers,
                                onProfile = onOpenProfile,
                                onLongPress = { menuFor = row.message },
                                onReact = { e -> viewModel.react(row.message.id, e) },
                                gallery = row.gallery,
                                onOpenImage = { i -> viewGallery = (row.gallery ?: listOf(row.message)) to i },
                                onReplyClick = {},
                                onSwipeLeft = if (row.message.deleted) null else ({ viewModel.setReplyTo(row.message) }),
                                swipeRight = when {
                                    row.message.deleted -> null
                                    row.message.senderId != null && row.message.senderId == me?.id && !row.message.body.isNullOrBlank() &&
                                        !STICKER_RE.matches(row.message.body) -> "newchatV2/edit.svg" to {
                                            editing = row.message; field = TextFieldValue(row.message.body, TextRange(row.message.body.length))
                                        }
                                    row.message.senderId == me?.id -> null
                                    else -> "newchatV2/forward.svg" to { forwarding = row.message }
                                }
                            )
                        }
                    }
                    if (state.loadingOlder) item(key = "older") {
                        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), color = RiftMuted, strokeWidth = 2.dp) }
                    }
                }
            }
            if (!atBottom && rows.isNotEmpty()) {
                Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(36.dp).clip(CircleShape).background(RiftPanelRaised)
                    .clickable { scope.launch { list.animateScrollToItem(0) } }, contentAlignment = Alignment.Center) {
                    Text("↓", color = RiftText, fontSize = 16.sp)
                }
            }
        }

        // Кто печатает
        val now = System.currentTimeMillis()
        val typers = state.typing.filter { (id, t) -> id != me?.id && now - t < 6_000 }.keys.map { state.nameOf(it) }
        if (typers.isNotEmpty()) {
            Text(
                typers.take(3).joinToString(", ") + if (typers.size == 1) " печатает…" else " печатают…",
                color = RiftMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
        }

        // Композер
        Composer(
            state = state, viewModel = viewModel, canWrite = canWrite,
            placeholder = if (!canWrite) "У вас нет прав на отправку сообщений в этом канале" else if (peer != null) "Написать @${peer.shownName}" else "Написать в #$title",
            field = field, onField = { field = it; if (it.text.isNotBlank()) viewModel.notifyTyping() },
            editing = editing, onCancelEdit = { editing = null; field = TextFieldValue("") },
            onPlus = { showPlus = true }, onEmoji = { showEmoji = true }, onSticker = { if (state.myStickers.isEmpty()) viewModel.refreshStickerInventory(); showStickers = true },
            onLink = { showLink = true },
            onMic = { if (state.isRecording) viewModel.stopVoiceRecording(send = true) else micPermission.launch(Manifest.permission.RECORD_AUDIO) },
            onSend = {
                val text = field.text.trim()
                val e = editing
                if (text.isNotEmpty()) {
                    if (e != null) viewModel.editMessage(e.id, text) else viewModel.sendText(text, state.replyTo?.id)
                    field = TextFieldValue(""); editing = null; viewModel.setReplyTo(null)
                }
            }
        )
    }

    // Меню сообщения (долгое нажатие = ПКМ)
    menuFor?.let { m ->
        val mine = m.senderId == me?.id
        val admin = conversation.myRole in setOf("owner", "admin", "moderator")
        ActionSheet(
            onDismiss = { menuFor = null },
            header = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    QUICK_REACTIONS.forEach { e ->
                        Box(Modifier.size(44.dp).clip(CircleShape).background(RiftPanelRaised).clickable { viewModel.react(m.id, e); menuFor = null }, contentAlignment = Alignment.Center) {
                            Text(e, fontSize = 20.sp)
                        }
                    }
                }
                HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 4.dp))
            },
            actions = buildList {
                if (!m.deleted) {
                    add(SheetAction("Ответить", "newchatV2/reply.svg") { viewModel.setReplyTo(m) })
                    add(SheetAction("Добавить реакцию", "newchatV2/reaction.svg") { reactFor = m })
                    if (!m.body.isNullOrBlank()) add(SheetAction("Копировать текст", "newchatV2/copy.svg") {
                        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("text", m.body))) }
                    })
                    add(SheetAction("Переслать", "newchatV2/forward.svg") { forwarding = m })
                    if (admin || peer != null) add(SheetAction(if (m.pinned) "Открепить" else "Закрепить", "newchatV2/pin.svg") { viewModel.pinMessage(m.id, !m.pinned) })
                    if (mine && !m.body.isNullOrBlank() && STICKER_RE.matches(m.body).not()) add(SheetAction("Изменить", "newchatV2/edit.svg") {
                        editing = m; field = TextFieldValue(m.body, TextRange(m.body.length))
                    })
                    add(SheetAction(if (m.id in state.favorites) "Убрать из избранного" else "В избранное", "newchatV2/MenuIcons/add-favorite.svg") { viewModel.toggleFavorite(m.id) })
                }
                add(SheetAction("Копировать ID сообщения", "newchatV2/copyid.svg", dividerBefore = true) {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("id", m.id))) }
                })
                add(SheetAction("Скрыть у себя", "newchatV2/delete.svg") { viewModel.deleteForMe(m.id) })
                if ((mine || admin) && !m.deleted) add(SheetAction("Удалить для всех", "newchatV2/delete.svg", danger = true) { viewModel.deleteForEveryone(m.id) })
                if (!mine) add(SheetAction("Сообщить о нарушении", "newchatV2/report.svg", danger = true) { reporting = m })
            }
        )
    }

    reactFor?.let { m -> EmojiSheet(onDismiss = { reactFor = null }) { e -> viewModel.react(m.id, e); reactFor = null } }
    if (showEmoji) EmojiSheet(onDismiss = { showEmoji = false }) { e ->
        val t = field.text; val s = field.selection.start.coerceIn(0, t.length)
        field = TextFieldValue(t.substring(0, s) + e + t.substring(s), TextRange(s + e.length))
    }
    if (showStickers) StickerSheet(state, onDismiss = { showStickers = false }, onCatalogToggle = { p -> viewModel.toggleStickerPack(p, state.stickerCatalog.firstOrNull { it.pack == p }?.owned != true) }) { id -> viewModel.sendSticker(id); showStickers = false }
    if (showPlus) ActionSheet(onDismiss = { showPlus = false }, actions = listOf(
        SheetAction("Фото", "icons/upload.svg", subtitle = "Изображение из галереи") { picker.launch(arrayOf("image/*")) },
        SheetAction("Видео", "newStream/CameraIcon.svg", subtitle = "Видео до лимита сервера") { picker.launch(arrayOf("video/*")) },
        SheetAction("Файл", "newchatV2/addFile.svg", subtitle = "Любой документ") { picker.launch(arrayOf("*/*")) },
    ))
    if (showLink) {
        var link by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLink = false }, containerColor = RiftPanel,
            title = { Text("Вставить ссылку", color = RiftText) },
            text = { OutlinedTextField(link, { link = it }, singleLine = true, placeholder = { Text("https://") }) },
            confirmButton = { TextButton(onClick = {
                val v = link.trim()
                if (v.isNotEmpty()) field = TextFieldValue((field.text + " " + v).trim(), TextRange((field.text + " " + v).trim().length))
                showLink = false
            }) { Text("Вставить", color = RiftRed) } },
            dismissButton = { TextButton(onClick = { showLink = false }) { Text("Отмена", color = RiftMuted) } }
        )
    }
    if (showPins) {
        val pins = state.messages.filter { it.pinned && !it.deleted }
        ActionSheet(title = "Закреплённые сообщения", onDismiss = { showPins = false }, actions = emptyList()) {
            if (pins.isEmpty()) EmptyState("Нет закреплённых сообщений")
            pins.takeLast(30).reversed().forEach { m ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanelSoft).padding(10.dp)) {
                    Text(state.nameOf(m.senderId, m.senderUsername) + " · " + formatStamp(m.createdAt), color = RiftMuted, fontSize = 11.sp)
                    Text(m.body.orEmpty().ifBlank { m.attachment?.name ?: "Вложение" }, color = RiftText, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    forwarding?.let { m ->
        ForwardMessageDialog(friends = state.friends, message = m, onSelect = { viewModel.forwardMessage(m, it); forwarding = null }, onDismiss = { forwarding = null })
    }
    reporting?.let { m ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reporting = null }, containerColor = RiftPanel,
            title = { Text("Сообщить о нарушении", color = RiftText) },
            text = { OutlinedTextField(reason, { reason = it.take(500) }, placeholder = { Text("Опишите нарушение") }) },
            confirmButton = { TextButton(enabled = reason.isNotBlank(), onClick = { viewModel.reportMessage(m.id, reason.trim()); reporting = null }) { Text("Отправить", color = RiftRed) } },
            dismissButton = { TextButton(onClick = { reporting = null }) { Text("Отмена", color = RiftMuted) } }
        )
    }
    viewGallery?.let { (msgs, start) ->
        val admin = conversation.myRole in setOf("owner", "admin", "moderator")
        val items = msgs.mapNotNull { m ->
            val a = m.attachment ?: return@mapNotNull null
            GalleryItem(m.id, attachmentUrl(m, a), a.name, (m.senderId == me?.id || admin) && !m.deleted)
        }
        if (items.isNotEmpty()) GalleryViewer(items, start, onDelete = { ids -> ids.forEach(viewModel::deleteForEveryone) }) { viewGallery = null }
    }
}

internal fun channelIcon(channel: Channel?): String = when {
    channel == null -> "newchatV2/topic.svg"
    channel.isVoice -> "newchatV2/voice.svg"
    channel.channelKind == "rules" || channel.slug == "rules" -> "newchatV2/rules.svg"
    channel.channelKind == "news" || channel.channelKind == "announcement" -> "newchatV2/news.svg"
    else -> "newchatV2/topic.svg"
}

/** Красная черта «НОВОЕ», как граница непрочитанного в MC-Messenger. */
@Composable
private fun NewSeparator() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = RiftDnd.copy(alpha = 0.55f))
        Text(tr("НОВОЕ"), color = RiftDnd, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, modifier = Modifier.padding(horizontal = 10.dp))
        HorizontalDivider(Modifier.weight(1f), color = RiftDnd.copy(alpha = 0.55f))
    }
}

@Composable
private fun DaySeparator(label: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = RiftBorder)
        Text(label, color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp))
        HorizontalDivider(Modifier.weight(1f), color = RiftBorder)
    }
}

@Composable
private fun MessageItem(
    message: MessengerMessage,
    head: Boolean,
    state: RiftUiState,
    myNames: Set<String>,
    stickers: Map<Int, MessengerSticker>,
    onProfile: (String) -> Unit,
    onLongPress: () -> Unit,
    onReact: (String) -> Unit,
    onOpenImage: (Int) -> Unit,
    onReplyClick: () -> Unit,
    gallery: List<MessengerMessage>? = null,
    onSwipeLeft: (() -> Unit)? = null,
    swipeRight: Pair<String, () -> Unit>? = null,
) {
    val sender = state.person(message.senderId) ?: MessengerUser(id = message.senderId, username = message.senderUsername)
    val name = state.nameOf(message.senderId, message.senderUsername)
    // Сайт требует непустой body: при отправке файла туда кладётся имя файла — его не показываем.
    val body = visibleBody(message)
    val mentioned = !message.deleted && (body.contains("@everyone") || body.contains("@here") ||
        myNames.any { body.contains("@$it", ignoreCase = true) } || (message.replyTo?.senderId != null && message.replyTo.senderId == state.me?.id))
    val roleColor = remember(sender.roleIds, state.serverRoles) {
        state.serverRoles.filter { it.id in sender.roleIds }.maxByOrNull { it.position }?.let { parseColor(it.color) }
    }
    val uri = LocalUriHandler.current
    SwipeToAct(onSwipeLeft, swipeRight) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (mentioned) RiftMention.copy(alpha = 0.08f) else Color.Transparent)
            .then(if (mentioned) Modifier.border(width = 0.dp, color = Color.Transparent) else Modifier)
            .pressable(onClick = {}, onLongClick = onLongPress)
            .padding(start = if (mentioned) 0.dp else 0.dp)
    ) {
        if (mentioned) Box(Modifier.width(2.dp).heightIn(min = 24.dp).background(RiftMention).align(Alignment.CenterVertically))
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = if (head) 8.dp else 1.dp, bottom = 1.dp)) {
            message.replyTo?.let { r ->
                Row(Modifier.padding(start = 20.dp, bottom = 2.dp).clickable(onClick = onReplyClick), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(end = 6.dp).size(width = 14.dp, height = 8.dp).border(1.5.dp, RiftFaint, RoundedCornerShape(topStart = 6.dp)))
                    FaceAvatar(state.person(r.senderId) ?: MessengerUser(id = r.senderId, username = r.senderUsername), 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(state.nameOf(r.senderId, r.senderUsername), color = RiftText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.width(5.dp))
                    Text(if (r.deleted) "Сообщение удалено" else r.body?.takeIf { it.isNotBlank() } ?: r.attachmentName ?: "Вложение",
                        color = RiftMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row {
                if (head) {
                    FaceAvatar(sender, 38.dp, modifier = Modifier.clickable { message.senderId?.let(onProfile) })
                } else Spacer(Modifier.width(38.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    if (head) {
                        NameLine(sender, name, color = roleColor ?: RiftText, fontSize = 14.sp, modifier = Modifier.clickable { message.senderId?.let(onProfile) }) {
                            Spacer(Modifier.width(6.dp))
                            Text(formatStamp(message.createdAt), color = RiftFaint, fontSize = 11.sp, maxLines = 1)
                            if (message.pinned) { Spacer(Modifier.width(4.dp)); McIcon("newchatV2/pin.svg", 11.dp, tint = RiftIdle) }
                        }
                    }
                    val sticker = STICKER_RE.matchEntire(body)?.groupValues?.get(1)?.toIntOrNull()?.let { stickers[it] ?: MessengerSticker(it) }
                    when {
                        message.deleted -> Text("Сообщение удалено", color = RiftFaint, fontSize = 14.sp)
                        message.kind == "system" -> Text(body, color = RiftMuted, fontSize = 13.sp)
                        sticker != null -> StickerView(sticker, 140.dp)
                        body.isNotBlank() -> {
                            val annotated = remember(body, myNames) { richText(body, myNames) }
                            @Suppress("DEPRECATION")
                            ClickableText(annotated, style = TextStyle(color = if (message.pending) RiftMuted else RiftText, fontSize = 15.sp, lineHeight = 21.sp),
                                onClick = { off -> annotated.getStringAnnotations("url", off, off).firstOrNull()?.let { runCatching { uri.openUri(it.item) } } })
                        }
                    }
                    if (message.editedAt != null && !message.deleted) Text("(изменено)", color = RiftFaint, fontSize = 10.sp)
                    if (!message.deleted) {
                        if (gallery != null && gallery.size > 1) GalleryCarousel(gallery.mapNotNull { m -> m.attachment?.let { GalleryItem(m.id, attachmentUrl(m, it), it.name, false) } }, onOpenImage)
                        else message.attachment?.let { AttachmentView(message, it) { onOpenImage(0) } }
                    }
                    if (message.reactions.isNotEmpty()) {
                        Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            message.reactions.forEach { r ->
                                Row(Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(if (r.me) RiftRed.copy(alpha = 0.18f) else RiftPanelRaised)
                                    .border(1.dp, if (r.me) RiftRed.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(8.dp))
                                    .clickable { onReact(r.emoji) }.padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.emoji, fontSize = 14.sp)
                                    Spacer(Modifier.width(4.dp))
                                    Text(r.count.toString(), color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun StickerView(sticker: MessengerSticker, size: androidx.compose.ui.unit.Dp) {
    val url = resolveMessengerAssetUrl(sticker.url.ifBlank { "api/messenger/stickers/${sticker.id}" })
    if (sticker.kind == "lottie") {
        val composition by rememberLottieComposition(LottieCompositionSpec.Url(url))
        LottieAnimation(composition, iterations = LottieConstants.IterateForever, modifier = Modifier.size(size))
    } else AsyncImage(url, sticker.emoji.ifBlank { "Стикер" }, Modifier.size(size), contentScale = ContentScale.Fit)
}

private fun attachmentUrl(message: MessengerMessage, a: MessageAttachment): String =
    resolveMessengerAssetUrl(a.url).ifBlank { messageAttachmentUrl(message.id, TokenVault.currentToken()) }

@Composable
private fun AttachmentView(message: MessengerMessage, a: MessageAttachment, onOpenImage: () -> Unit) {
    val url = remember(message.id, a.url) { attachmentUrl(message, a) }
    val uri = LocalUriHandler.current
    Column(Modifier.padding(top = 6.dp)) {
        if (a.isImage) {
            AsyncImage(url, tr("Изображение"),
                Modifier.widthIn(max = 300.dp).heightIn(max = 300.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanel).clickable { onOpenImage() },
                contentScale = ContentScale.Fit)
        } else if (!a.isVideo && looksLikeVoice(a.name, a.mime) || a.name?.startsWith("voice-message") == true) {
            // Голосовое (voice-message.m4a, audio/mp4) — плеер прямо в ленте, а не ссылка на файл.
            VoicePlayer(message.id, url)
        } else {
            Row(Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(8.dp))
                .clickable { runCatching { uri.openUri(url) } }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                McIcon(if (a.isAudio) "newchatV2/MessageTypeBar/microphone.svg" else if (a.isVideo) "newStream/CameraIcon.svg" else "newchatV2/addFile.svg", 22.dp, tint = RiftBlue)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(a.name ?: if (a.isAudio) "Голосовое сообщение" else "Файл", color = RiftBlue, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    a.size?.let { Text(humanSize(it), color = RiftMuted, fontSize = 11.sp) }
                }
            }
        }
    }
}

internal fun humanSize(b: Long): String = when {
    b >= 1_048_576 -> "%.1f МБ".format(b / 1_048_576f)
    b >= 1024 -> "%.0f КБ".format(b / 1024f)
    else -> "$b Б"
}

@Composable
private fun Composer(
    state: RiftUiState,
    viewModel: RiftViewModel,
    canWrite: Boolean,
    placeholder: String,
    field: TextFieldValue,
    onField: (TextFieldValue) -> Unit,
    editing: MessengerMessage?,
    onCancelEdit: () -> Unit,
    onPlus: () -> Unit,
    onEmoji: () -> Unit,
    onSticker: () -> Unit,
    onLink: () -> Unit,
    onMic: () -> Unit,
    onSend: () -> Unit,
) {
    // @упоминания: ищем слово под курсором, начинающееся с @
    val caret = field.selection.start.coerceIn(0, field.text.length)
    val before = field.text.substring(0, caret)
    val token = Regex("(^|\\s)@([\\p{L}0-9_.\\-]{0,32})$").find(before)?.groupValues?.get(2)
    val candidates = remember(token, state.activeConversation, state.people) {
        if (token == null) emptyList() else {
            val members = (state.serverDetails?.conversation?.members ?: state.activeConversation?.members).orEmpty()
                .map { state.person(it.id) ?: it } + listOfNotNull(state.activeConversation?.peer)
            val special = if (state.activeConversation?.isDirect == false) listOf("everyone" to "Уведомить всех", "here" to "Уведомить тех, кто в сети") else emptyList()
            val users = members.distinctBy { it.id }.filter { it.username?.contains(token, true) == true || it.nickname?.contains(token, true) == true }.take(8)
            special.filter { it.first.startsWith(token, true) }.map { Triple<String, String, MessengerUser?>(it.first, it.second, null) } +
                users.map { Triple(it.username.orEmpty(), it.shownName, it) }
        }
    }
    Column(Modifier.fillMaxWidth().background(RiftBg).navigationBarsPadding().imePadding()) {
        if (candidates.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanel).heightIn(max = 220.dp).verticalScrollCompat()) {
                Text("УЧАСТНИКИ", color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp, 8.dp, 10.dp, 2.dp))
                candidates.forEach { (handle, label, user) ->
                    Row(Modifier.fillMaxWidth().clickable {
                        val start = before.lastIndexOf('@')
                        val insert = "@$handle "
                        val text = field.text.substring(0, start) + insert + field.text.substring(caret)
                        onField(TextFieldValue(text, TextRange(start + insert.length)))
                    }.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (user != null) FaceAvatar(user, 24.dp, showStatus = true) else Box(Modifier.size(24.dp).clip(CircleShape).background(RiftPanelRaised), contentAlignment = Alignment.Center) { Text("@", color = RiftText, fontSize = 12.sp) }
                        Spacer(Modifier.width(10.dp))
                        Text(label, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text("@$handle", color = RiftMuted, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        val reply = state.replyTo
        if (reply != null || editing != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 6.dp).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).background(RiftPanelSoft).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (editing != null) "Редактирование сообщения" else "Ответ ${state.nameOf(reply?.senderId, reply?.senderUsername)}",
                    color = RiftMuted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                McIcon("icons/close.svg", 14.dp, tint = RiftMuted, modifier = Modifier.clickable { if (editing != null) onCancelEdit() else viewModel.setReplyTo(null) })
            }
        }
        if (state.isRecording) {
            Row(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(RiftDnd))
                Spacer(Modifier.width(10.dp))
                Text("Запись %d:%02d".format(state.recordingSeconds / 60, state.recordingSeconds % 60), color = RiftText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Отмена", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.clickable { viewModel.stopVoiceRecording(send = false) }.padding(8.dp))
                Spacer(Modifier.width(6.dp))
                PillButton("Отправить", primary = true) { viewModel.stopVoiceRecording(send = true) }
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPlus, enabled = canWrite, modifier = Modifier.size(38.dp)) { McIcon("newchatV2/MessageTypeBar/addFile.svg", 20.dp, tint = if (canWrite) RiftMuted else RiftFaint, description = "Прикрепить") }
            BasicTextField(
                value = field, onValueChange = onField, enabled = canWrite,
                textStyle = TextStyle(color = RiftText, fontSize = 15.sp), cursorBrush = SolidColor(RiftRed),
                modifier = Modifier.weight(1f).heightIn(min = 40.dp, max = 140.dp).padding(vertical = 10.dp, horizontal = 4.dp),
                decorationBox = { inner -> Box { if (field.text.isEmpty()) Text(placeholder, color = RiftFaint, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() } }
            )
            if (field.text.isBlank()) {
                IconButton(onClick = onMic, enabled = canWrite, modifier = Modifier.size(36.dp)) { McIcon("newchatV2/MessageTypeBar/microphone.svg", 19.dp, tint = RiftMuted, description = "Голосовое") }
                IconButton(onClick = onSticker, enabled = canWrite, modifier = Modifier.size(36.dp)) { McIcon("newchatV2/MessageTypeBar/sticker.svg", 19.dp, tint = RiftMuted, description = "Стикеры") }
                IconButton(onClick = onEmoji, enabled = canWrite, modifier = Modifier.size(36.dp)) { McIcon("newchatV2/MessageTypeBar/emoji.svg", 19.dp, tint = RiftMuted, description = "Эмодзи") }
                IconButton(onClick = onLink, enabled = canWrite, modifier = Modifier.size(36.dp)) { McIcon("newchatV2/MessageTypeBar/link.svg", 19.dp, tint = RiftMuted, description = "Ссылка") }
            } else {
                IconButton(onClick = onEmoji, modifier = Modifier.size(36.dp)) { McIcon("newchatV2/MessageTypeBar/emoji.svg", 19.dp, tint = RiftMuted, description = "Эмодзи") }
                Box(Modifier.padding(start = 2.dp, end = 2.dp).size(36.dp).clip(CircleShape).background(RiftRed).clickable(onClick = onSend), contentAlignment = Alignment.Center) {
                    McIcon("messenger/send.svg", 17.dp, tint = Color.White, description = "Отправить")
                }
            }
        }
    }
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier = this.then(Modifier.verticalScroll(rememberScrollState()))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmojiSheet(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, contentWindowInsets = { WindowInsets.navigationBars }) {
        Text("Эмодзи", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(horizontal = 8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(EMOJI_SET) { e ->
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable { onPick(e) }, contentAlignment = Alignment.Center) { Text(e, fontSize = 24.sp) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StickerSheet(state: RiftUiState, onDismiss: () -> Unit, onCatalogToggle: (String) -> Unit, onPick: (Int) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, contentWindowInsets = { WindowInsets.navigationBars }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelSoft).padding(3.dp)) {
            listOf("Мои стикеры", "Каталог").forEachIndexed { i, label ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent).clickable { tab = i }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            if (state.myStickers.isEmpty()) EmptyState("Стикеров пока нет", "Добавьте наборы во вкладке «Каталог».")
            else LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(horizontal = 8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(state.myStickers, key = { it.id }) { s ->
                    Box(Modifier.padding(4.dp).clip(RoundedCornerShape(10.dp)).clickable { onPick(s.id) }.padding(4.dp), contentAlignment = Alignment.Center) { StickerView(s, 72.dp) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(state.stickerCatalog.size) { i ->
                    val pack = state.stickerCatalog[i]
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        pack.cover?.let { StickerView(it, 44.dp) } ?: Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pack.name.ifBlank { pack.pack }, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${pack.count} стикеров", color = RiftMuted, fontSize = 12.sp)
                        }
                        PillButton(if (pack.owned) "Убрать" else "Добавить", primary = !pack.owned) { onCatalogToggle(pack.pack) }
                    }
                }
            }
        }
    }
}

/**
 * Свайп по сообщению: влево — ответить, вправо — переслать чужое или изменить своё.
 * Сообщение едет за пальцем, за ним проявляется значок действия; после порога — щелчок и действие.
 */
@Composable
private fun SwipeToAct(onLeft: (() -> Unit)?, right: Pair<String, () -> Unit>?, content: @Composable () -> Unit) {
    if (onLeft == null && right == null) { content(); return }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val limit = with(density) { 84.dp.toPx() }
    val trigger = with(density) { 60.dp.toPx() }
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val leftAction by rememberUpdatedState(onLeft)
    val rightAction by rememberUpdatedState(right)
    Box(Modifier.fillMaxWidth().pointerInput(onLeft != null, right != null) {
        detectHorizontalDragGestures(
            onDragStart = { armed = false },
            onDragEnd = {
                val v = offset.value
                if (armed) {
                    if (v < 0) leftAction?.invoke() else rightAction?.second?.invoke()
                }
                armed = false
                scope.launch { offset.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 600f)) }
            },
            onDragCancel = { armed = false; scope.launch { offset.animateTo(0f) } }
        ) { change, delta ->
            val next = offset.value + delta
            val allowed = when {
                next < 0 && leftAction == null -> 0f
                next > 0 && rightAction == null -> 0f
                else -> next.coerceIn(-limit, limit)
            }
            if (allowed != offset.value) change.consume()
            scope.launch { offset.snapTo(allowed) }
            val nowArmed = kotlin.math.abs(allowed) >= trigger
            if (nowArmed && !armed) { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); Sounds.ui("select") }
            armed = nowArmed
        }
    }) {
        val v = offset.value
        if (v != 0f) {
            val progress = (kotlin.math.abs(v) / trigger).coerceIn(0f, 1f)
            val icon = if (v < 0) "newchatV2/reply.svg" else right?.first ?: "newchatV2/forward.svg"
            Box(Modifier.matchParentSize().padding(horizontal = 18.dp), contentAlignment = if (v < 0) Alignment.CenterEnd else Alignment.CenterStart) {
                Box(Modifier.size(32.dp).graphicsLayer { scaleX = 0.6f + 0.4f * progress; scaleY = scaleX; alpha = progress }
                    .clip(CircleShape).background(if (armed) RiftPanelRaised else RiftPanel), contentAlignment = Alignment.Center) {
                    McIcon(icon, 16.dp, tint = if (armed) RiftText else RiftMuted)
                }
            }
        }
        Box(Modifier.fillMaxWidth().graphicsLayer { translationX = offset.value }) { content() }
    }
}
