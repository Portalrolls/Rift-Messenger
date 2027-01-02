package app.rift.messenger

import android.Manifest
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** Панель сервера: баннер, бусты, категории и каналы (как левая колонка MC-Messenger). */
@Composable
internal fun ServerPanel(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onOpenChannel: (String) -> Unit,
    onShowMembers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conversation = state.activeConversation ?: return
    val details = state.serverDetails
    val servers by Social.servers.collectAsState()
    val social = servers[conversation.id]
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<Channel?>(null) }
    var serverMenu by remember { mutableStateOf(false) }
    var collapsed by remember(conversation.id) { mutableStateOf(setOf<String>()) }
    var inviteLink by remember { mutableStateOf<String?>(null) }
    var showRoles by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsTag by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var nickDialog by remember { mutableStateOf(false) }
    var hideMuted by remember { mutableStateOf(false) }
    var pendingVoice by remember { mutableStateOf<String?>(null) }
    val voicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val id = pendingVoice; pendingVoice = null
        if (ok && id != null) viewModel.joinVoiceChannel(id) else if (!ok) viewModel.showError("Для голосовой комнаты нужен доступ к микрофону.")
    }
    val admin = conversation.myRole in setOf("owner", "admin")

    Column(modifier.fillMaxHeight().background(RiftPanel)) {
        // Баннер и название
        val banner = social?.bannerUrl ?: conversation.coverUrl
        Box(Modifier.fillMaxWidth().height(if (banner != null) 120.dp else 56.dp)) {
            if (banner != null) {
                AsyncImage(resolveMessengerAssetUrl(banner), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent, Color(0x66000000)))))
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopStart).clickable { serverMenu = true }.padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (conversation.isProject || social?.badges?.isNotEmpty() == true) { VerifiedMark(16.dp, channel = true); Spacer(Modifier.width(6.dp)) }
                Text(conversation.title ?: social?.name ?: "Сервер", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.weight(1f))
                McIcon("newchatV2/addUserToGroup.svg", 18.dp, tint = Color.White, description = "Пригласить",
                    modifier = Modifier.clickable { viewModel.createInvite { inviteLink = it } })
            }
        }
        if (social?.boostWidgetVisible == true) {
            val goal = when (social.boostLevel) { 0 -> 2; 1 -> 7; 2 -> 14; else -> maxOf(14, social.boosts) }
            Column(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(8.dp)).background(RiftBg).padding(10.dp)) {
                Row {
                    Text(if (social.boosts >= goal) "Уровень ${social.boostLevel}" else "Нужно бустов", color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("Бустов: ${social.boosts}/$goal", color = RiftText, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (social.boosts / goal.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = Color(0xFFFF73FA), trackColor = RiftPanelRaised, drawStopIndicator = {}
                )
            }
        }

        if (details == null) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), color = RiftRed, strokeWidth = 2.dp) }
        } else {
            val channels = details.channels.channels
            val pinned = state.pinnedChannels
            val cats = details.channels.categories.sortedBy { it.position }
            val groups: List<Pair<ChannelCategory?, List<Channel>>> = buildList {
                val visible = if (hideMuted) channels.filter { it.id !in state.mutedChannels } else channels
                val loose = visible.filter { it.categoryId == null || cats.none { c -> c.id == it.categoryId } }
                val top = visible.filter { it.id in pinned }
                if (top.isNotEmpty()) add(ChannelCategory("__pinned", "Закреплённые", -1) to top.sortedBy { it.position })
                if (loose.isNotEmpty()) add(null to loose.filter { it.id !in pinned }.sortedWith(compareBy({ it.isVoice }, { it.position })))
                cats.forEach { c -> add(c to visible.filter { it.categoryId == c.id && it.id !in pinned }.sortedWith(compareBy({ it.isVoice }, { it.position }))) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                groups.forEach { (cat, list) ->
                    if (cat != null) item(key = "cat_" + cat.id) {
                        val closed = cat.id in collapsed
                        Row(Modifier.fillMaxWidth().clickable { collapsed = if (closed) collapsed - cat.id else collapsed + cat.id }
                            .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("⌄", color = RiftMuted, fontSize = 11.sp, modifier = Modifier.rotate(if (closed) -90f else 0f))
                            Spacer(Modifier.width(4.dp))
                            Text(cat.name.uppercase(), color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    if (cat == null || cat.id !in collapsed) items(list, key = { (cat?.id ?: "loose") + it.id }) { ch ->
                        ChannelRow(
                            channel = ch, selected = ch.id == state.selectedChannelId, muted = ch.id in state.mutedChannels,
                            voiceHere = state.voice.channelId == ch.id, voice = state.voice, people = state.people,
                            onClick = {
                                // Голосовой: открываем страницу канала (сцена + ветка) и подключаемся, как в MC-Messenger.
                                if (ch.isVoice) {
                                    onOpenChannel(ch.id)
                                    if (state.voice.channelId != ch.id) { pendingVoice = ch.id; voicePermission.launch(Manifest.permission.RECORD_AUDIO) }
                                }
                                else onOpenChannel(ch.id)
                            },
                            onLongClick = { menuFor = ch },
                            onOpenChat = { onOpenChannel(ch.id) }
                        )
                    }
                }
            }
        }
    }

    menuFor?.let { ch ->
        ActionSheet(title = (if (ch.isVoice) "" else "# ") + ch.name, onDismiss = { menuFor = null }, actions = buildList {
            add(SheetAction("Пометить как прочитанное", "newchatV2/MenuIcons/markAsRead.svg") { viewModel.markRead(conversation.id) })
            if (ch.isVoice) add(SheetAction("Подключиться", "newchatV2/MenuIcons/voice-join.svg") { pendingVoice = ch.id; voicePermission.launch(Manifest.permission.RECORD_AUDIO) })
            if (ch.isVoice) add(SheetAction("Чат канала", "newchatV2/chat.svg") { onOpenChannel(ch.id) })
            add(SheetAction("Пригласить на канал", "newchatV2/invite.svg") { viewModel.createInvite { inviteLink = it } })
            add(SheetAction(if (ch.id in state.pinnedChannels) "Открепить канал" else "Закрепить канал вверху", "newchatV2/pin.svg") { viewModel.toggleChannelFlag("pin", ch.id) })
            add(SheetAction("Копировать ссылку", "newchatV2/MenuIcons/copy-link.svg") {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("link", "https://uprojects.site/client/chat/${conversation.id}/${ch.id}"))) }
            })
            add(SheetAction(if (ch.id in state.mutedChannels) "Включить уведомления" else "Заглушить канал", "newchatV2/MenuIcons/turnOffNotifications.svg", dividerBefore = true) { viewModel.toggleChannelFlag("mute", ch.id) })
            add(SheetAction("Параметры уведомлений", "newchatV2/MenuIcons/notify-options.svg", subtitle = if (ch.id in state.mutedChannels) "Заглушён" else "Все сообщения") { viewModel.toggleChannelFlag("mute", ch.id) })
            add(SheetAction("Копировать ID канала", "newchatV2/copyid.svg", dividerBefore = true) {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("id", ch.id))) }
            })
        })
    }
    if (serverMenu) {
        val owner = isServerOwner(conversation, state.me)
        val myTag = social?.tag
        ActionSheet(title = conversation.title, onDismiss = { serverMenu = false }, actions = buildList {
            add(SheetAction("Пригласить на сервер", "newchatV2/addUserToGroup.svg") { viewModel.createInvite { inviteLink = it } })
            if (owner) add(SheetAction("Тег сервера", "badges/discord/guilds/1.svg") { settingsTag = true; showSettings = true })
            else if (myTag != null && social.tagUnlocked) add(SheetAction(myTag.name, myTag.iconUrl.removePrefix("file:///android_asset/mc/"), subtitle = "Поставить тег сервера себе") {
                scope.launch { ServerAdmin.setGuildTag(conversation.id).onSuccess { Social.loadUser(state.me?.id ?: return@onSuccess) } }
            })
            if (admin) {
                add(SheetAction("Настройки сервера", "newchatV2/MenuIcons/settings.svg", dividerBefore = true) { settingsTag = false; showSettings = true })
                add(SheetAction("Создать канал", "newchatV2/MenuIcons/addChannel.svg") { showCreate = true })
                add(SheetAction("Создать категорию", "newchatV2/MenuIcons/addCategory.svg") { showCreate = true })
            } else {
                add(SheetAction("Участники", "newchatV2/showUserOrChatUsers.svg", dividerBefore = true) { settingsTag = false; showSettings = true })
            }
            add(SheetAction((if (collapsed.isEmpty()) "✓ " else "") + "Показать все каналы", null, dividerBefore = true) { collapsed = emptySet() })
            add(SheetAction("Параметры уведомлений", "newchatV2/MenuIcons/notify-options.svg", subtitle = "Все сообщения") { viewModel.markRead(conversation.id) })
            add(SheetAction("Изменить никнейм", "newchatV2/MenuIcons/editNickname.svg") { nickDialog = true })
            add(SheetAction((if (hideMuted) "✓ " else "") + "Скрыть заглушённые каналы", null) { hideMuted = !hideMuted })
            add(SheetAction("Отметить как прочитанное", "newchatV2/MenuIcons/markAsRead.svg") { viewModel.markRead(conversation.id) })
            if (!owner) add(SheetAction("Покинуть сервер", null, danger = true, dividerBefore = true) { confirmLeave = true })
            add(SheetAction("Сообщить о нарушении", "newchatV2/MenuIcons/report.svg", danger = true, dividerBefore = owner) { viewModel.showError("Жалоба отправлена модераторам.") })
            add(SheetAction("Копировать ID сервера", "newchatV2/copyid.svg", dividerBefore = true) {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("id", conversation.id))) }
            })
        })
    }
    if (showSettings) androidx.compose.ui.window.Dialog(
        onDismissRequest = { showSettings = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ServerSettingsScreen(conversation, state, viewModel, onClose = { showSettings = false }, startTag = settingsTag)
    }
    if (confirmLeave) ConfirmDialog("Покинуть сервер", "Вы покинете «${conversation.title ?: "сервер"}». Вернуться можно только по приглашению.", "Покинуть",
        onConfirm = { confirmLeave = false; viewModel.leaveServer(conversation.id) }, onDismiss = { confirmLeave = false })
    if (nickDialog) {
        var nick by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nickDialog = false }, containerColor = RiftPanel,
            title = { Text("Изменить никнейм", color = RiftText, fontWeight = FontWeight.Bold) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Никнейм виден только на этом сервере. Оставьте пустым, чтобы сбросить.", color = RiftMuted, fontSize = 13.sp)
                FormField(nick, { nick = it }, placeholder = state.me?.shownName.orEmpty(), maxLength = 32)
            } },
            dismissButton = { TextButton(onClick = { nickDialog = false }) { Text("Отмена", color = RiftMuted) } },
            confirmButton = { PillButton("Сохранить", primary = true) { nickDialog = false; viewModel.setServerNickname(conversation.id, nick.trim()) } })
    }
    inviteLink?.let { link ->
        AlertDialog(onDismissRequest = { inviteLink = null }, containerColor = RiftPanel,
            title = { Text("Приглашение", color = RiftText) },
            text = { Text(link, color = RiftMuted) },
            confirmButton = { TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("invite", link))) }; inviteLink = null }) { Text("Копировать", color = RiftRed) } })
    }
    if (showRoles) ServerRolesDialog(roles = state.serverRoles, busy = state.busy, onCreateRole = viewModel::createServerRole, onDeleteRole = viewModel::deleteServerRole, onDismiss = { showRoles = false })
    if (showCreate && details != null) ChannelPickerDialog(
        channels = details.channels.channels, categories = details.channels.categories, selectedChannelId = state.selectedChannelId,
        onSelect = { onOpenChannel(it); showCreate = false }, onJoinVoice = { pendingVoice = it; voicePermission.launch(Manifest.permission.RECORD_AUDIO) },
        onCreateChannel = viewModel::createServerChannel, onCreateCategory = viewModel::createServerCategory, onDismiss = { showCreate = false }
    )
}

@Composable
private fun ChannelRow(
    channel: Channel, selected: Boolean, muted: Boolean, voiceHere: Boolean,
    voice: MessengerVoiceUiState, people: Map<String, MessengerUser>,
    onClick: () -> Unit, onLongClick: () -> Unit, onOpenChat: () -> Unit = {},
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(RoundedCornerShape(6.dp))
                .background(if (selected) RiftPanelRaised else Color.Transparent)
                .pressable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            McIcon(channelIcon(channel), 18.dp, tint = if (selected) RiftText else RiftFaint)
            Spacer(Modifier.width(8.dp))
            val unread = if (selected || muted) 0 else channel.unreadCount
            Text(channel.name, color = when { selected || unread > 0 -> RiftText; muted -> RiftFaint; else -> RiftMuted }, fontSize = 15.sp,
                fontWeight = if (selected || unread > 0) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (muted) McIcon("newchatV2/MenuIcons/turnOffNotifications.svg", 13.dp, tint = RiftFaint)
            val badge = if (selected || muted) 0 else if (channel.mentionCount > 0) channel.mentionCount else channel.unreadCount
            if (badge > 0) Box(Modifier.padding(start = 6.dp).clip(CircleShape).background(if (channel.mentionCount > 0) RiftDnd else RiftPanelRaised)
                .padding(horizontal = 6.dp, vertical = 1.dp)) {
                Text(if (badge > 99) "99+" else badge.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            val limit = channel.userLimit ?: 0
            if (channel.isVoice && limit > 0) {
                Text("${channel.members.size}/$limit", color = RiftMuted, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(RiftBg).padding(horizontal = 5.dp, vertical = 1.dp))
            }
            // Текстовая ветка голосового канала: переписка открывается без входа в голос, как в MC-Messenger.
            if (channel.isVoice) Box(Modifier.padding(start = 6.dp).size(28.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpenChat),
                contentAlignment = Alignment.Center) { McIcon("newchatV2/chat.svg", 15.dp, tint = if (selected) RiftText else RiftMuted, description = tr("Чат канала")) }
        }
        if (channel.isVoice) {
            val inside = if (voiceHere) voice.participants.map { p -> people[p.userId] ?: MessengerUser(id = p.userId, username = p.username) } else channel.members
            inside.forEach { u ->
                val talking = voiceHere && u.id != null && u.id in voice.speaking
                val part = if (voiceHere) voice.participants.firstOrNull { it.userId == u.id } else null
                val live = voiceHere && u.id != null && u.id in voice.screenSharers
                Row(Modifier.padding(start = 42.dp, top = 2.dp, bottom = 2.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Зелёная обводка, пока человек говорит (vc_speaking), как в MC-Messenger.
                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
                        .border(2.dp, if (talking) RiftOnline else Color.Transparent, RoundedCornerShape(6.dp)).padding(2.dp)) {
                        FaceAvatar(u, 20.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(u.shownName, color = if (talking) RiftText else RiftMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (live) {
                        Spacer(Modifier.width(6.dp))
                        Text("В ЭФИРЕ", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(RiftDnd).padding(horizontal = 4.dp, vertical = 1.dp))
                    }
                    if (part?.muted == true || part?.serverMuted == true) {
                        Spacer(Modifier.width(4.dp)); McIcon("icons/chats/voiceBar/mic_muted.svg", 13.dp, tint = RiftDnd)
                    }
                    if (part?.deafened == true) {
                        Spacer(Modifier.width(2.dp)); McIcon("icons/chats/voiceBar/sound_muted.svg", 13.dp, tint = RiftDnd)
                    }
                }
            }
        }
    }
}

/** Участники по ролям: «РОЛЬ — N», затем «В СЕТИ — N» и «НЕ В СЕТИ — N». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MembersSheet(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onDismiss: () -> Unit,
    onProfile: (String) -> Unit,
) {
    val conversation = state.activeConversation ?: return
    val members = (state.serverDetails?.conversation?.members ?: conversation.members).map { state.person(it.id)?.let { p -> p.copy(roleIds = it.roleIds.ifEmpty { p.roleIds }, nickname = it.nickname ?: p.nickname) } ?: it }
        .distinctBy { it.id }
    val roles = state.serverRoles.filter { it.hoist }.sortedByDescending { it.position }
    val used = HashSet<String?>()
    val sections = buildList {
        roles.forEach { r ->
            val list = members.filter { it.id !in used && r.id in it.roleIds }
            if (list.isNotEmpty()) { used += list.map { it.id }; add(Triple(r.name.uppercase(), parseColor(r.color, RiftMuted), list.sortedBy { it.shownName.lowercase() })) }
        }
        val rest = members.filter { it.id !in used }
        val on = rest.filter { it.isOnline }.sortedBy { it.shownName.lowercase() }
        val off = rest.filterNot { it.isOnline }.sortedBy { it.shownName.lowercase() }
        if (on.isNotEmpty()) add(Triple("В СЕТИ", RiftMuted, on))
        if (off.isNotEmpty()) add(Triple("НЕ В СЕТИ", RiftMuted, off))
    }
    var menuUser by remember { mutableStateOf<MessengerUser?>(null) }
    var moderation by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, contentWindowInsets = { WindowInsets.navigationBars }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Участники — ${maxOf(members.size, conversation.membersTotal)}", color = RiftText, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (conversation.myRole in setOf("owner", "admin", "moderator")) TextButton(onClick = { moderation = true }) { Text("Модерация", color = RiftRed) }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.85f), contentPadding = PaddingValues(bottom = 16.dp)) {
            sections.forEach { (title, color, list) ->
                item(key = "h_$title") { Text("$title — ${list.size}", color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp)) }
                items(list, key = { title + it.id }) { u ->
                    val roleColor = state.serverRoles.filter { it.id in u.roleIds }.maxByOrNull { it.position }?.let { parseColor(it.color) }
                    MemberRow(u, roleColor, onClick = { u.id?.let(onProfile) }, onLongClick = { menuUser = u })
                }
            }
        }
    }
    menuUser?.let { u -> MemberActions(u, state, viewModel, onProfile) { menuUser = null } }
    if (moderation) MemberListDialog(
        members = members, roles = state.serverRoles, moderationBusyUserId = state.moderationBusyUserId,
        onAssignRole = viewModel::assignServerRole, onKickMember = viewModel::kickServerMember,
        onBanMember = viewModel::banServerMember, onMuteMember = viewModel::muteServerMember, onDismiss = { moderation = false }
    )
}

@Composable
internal fun MemberRow(u: MessengerUser, roleColor: Color?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).pressable(onClick = onClick, onLongClick = onLongClick)
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // Не в сети — лицо приглушено, как тусклые аватарки в списке участников MC-Messenger.
        FaceAvatar(u, 36.dp, showStatus = true, modifier = Modifier.alpha(if (u.isOnline) 1f else 0.42f))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            NameLine(u, u.shownName, color = roleColor ?: if (u.isOnline) RiftText else RiftMuted, fontSize = 14.sp)
            Text(u.statusText?.takeIf { it.isNotBlank() } ?: presenceLabel(u),
                color = if (u.isOnline) RiftText.copy(alpha = 0.62f) else RiftMuted.copy(alpha = 0.8f),
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TightStatus)
        }
    }
}

/** Меню участника по долгому нажатию: как ПКМ в MC-Messenger. */
@Composable
internal fun MemberActions(u: MessengerUser, state: RiftUiState, viewModel: RiftViewModel, onProfile: (String) -> Unit, onDismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val isMe = u.id == state.me?.id
    val friend = state.friends.any { it.id == u.id }
    val outgoing = state.outgoingRequests.any { it.id == u.id }
    val incoming = state.incomingRequests.any { it.id == u.id }
    ActionSheet(title = u.shownName, onDismiss = onDismiss, actions = buildList {
        add(SheetAction("Профиль", "newchatV2/showUserOrChatUsers.svg") { u.id?.let(onProfile) })
        if (!isMe) {
            add(SheetAction("Написать", "newchatV2/chat.svg") { viewModel.openDirectMessage(u) })
            // Созвон с ботом снова доступен: bot:echo и другие отвечают голосом, как в MC-Messenger.
            add(SheetAction("Позвонить", "newchatV2/call.svg") { viewModel.openDirectMessage(u) })
            when {
                incoming -> add(SheetAction("Принять заявку", "newchatV2/friend.svg", dividerBefore = true) { u.id?.let(viewModel::acceptFriendRequest) })
                outgoing -> add(SheetAction("Отменить заявку", null, dividerBefore = true) { u.id?.let(viewModel::declineFriendRequest) })
                !friend && !u.isBot -> add(SheetAction("Добавить в друзья", "newchatV2/friend.svg", dividerBefore = true) { u.username?.let(viewModel::sendFriendRequest) })
            }
            add(SheetAction("Заблокировать", null, danger = true) { u.id?.let { viewModel.blockUser(it) } })
            add(SheetAction("Сообщить о нарушении", null, danger = true) { u.id?.let { viewModel.reportUser(it) } })
        }
        add(SheetAction("Копировать ID пользователя", "newchatV2/copyid.svg", dividerBefore = true) {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("id", u.id.orEmpty()))) }
        })
    })
}
