package app.rift.messenger

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import app.rift.messenger.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SrvTab(val title: String) {
    OVERVIEW("Обзор"), SAFETY("Безопасность"),
    PUBLIC("Публичность"), BOOSTS("Бусты сервера"), TAG("Тег сервера"),
    MEMBERS("Участники"), ROLES("Роли"), INVITES("Приглашения"),
    AUDIT("Журнал аудита"), BANS("Баны"), MUTES("Тайм-ауты"), DANGER("Опасная зона")
}

/** Права ролей — тот же список, что и PERMS в MC-Messenger. */
private val PERMS: List<Pair<String, List<Pair<String, String>>>> = listOf(
    "Общие права сервера" to listOf(
        "administrator" to "Администратор", "manage_channels" to "Управлять каналами",
        "manage_roles" to "Управлять ролями", "create_invite" to "Создавать приглашения"
    ),
    "Текстовые каналы" to listOf(
        "send_messages" to "Отправлять сообщения", "attach_files" to "Прикреплять файлы",
        "add_reactions" to "Добавлять реакции", "manage_messages" to "Управлять сообщениями"
    ),
    "Голосовые каналы" to listOf("connect" to "Подключаться", "speak" to "Говорить"),
    "Модерация" to listOf(
        "kick_members" to "Выгонять участников", "ban_members" to "Банить участников",
        "mute_members" to "Отключать микрофон участникам", "deafen_members" to "Отключать звук участникам",
        "move_members" to "Перемещать участников", "priority_speaker" to "Приоритетный режим"
    ),
    "Участники" to listOf(
        "change_nickname" to "Менять свой никнейм", "manage_nicknames" to "Менять чужие никнеймы",
        "mention_everyone" to "Упоминать @everyone", "view_audit_log" to "Смотреть журнал аудита",
        "read_message_history" to "Читать историю сообщений"
    )
)

private val AUDIT_LABELS = mapOf(
    "settings_update" to "Настройки", "role_create" to "Роль создана", "role_update" to "Роль изменена",
    "role_delete" to "Роль удалена", "role_assign" to "Роль выдана", "role_remove" to "Роль снята",
    "invite_create" to "Приглашение", "invite_delete" to "Приглашение удалено", "ban" to "Бан",
    "unban" to "Разбан", "mute" to "Тайм-аут", "unmute" to "Тайм-аут снят", "kick" to "Кик",
    "nickname" to "Никнейм", "transfer" to "Передача владения"
)

private fun fmt(ms: Long?): String = ms?.let { SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru")).format(Date(it)) } ?: "—"

internal fun isServerOwner(conversation: Conversation, me: MessengerUser?): Boolean =
    conversation.myRole == "owner" || (me?.id != null && conversation.createdBy == me.id)

/** «Настройки сервера» MC-Messenger: на телефоне — список разделов, затем раздел на весь экран. */
@Composable
internal fun ServerSettingsScreen(
    conversation: Conversation,
    state: RiftUiState,
    viewModel: RiftViewModel,
    onClose: () -> Unit,
    startTag: Boolean = false,
) {
    val owner = isServerOwner(conversation, state.me)
    val admin = owner || conversation.myRole == "admin"
    var tab by remember { mutableStateOf(if (startTag) SrvTab.TAG else null) }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler { if (tab != null) tab = null else onClose() }

    Column(Modifier.fillMaxSize().background(RiftBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (tab != null) tab = null else onClose() }) {
                McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад")
            }
            Column(Modifier.weight(1f)) {
                Text(tab?.title ?: "Настройки сервера", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(conversation.title ?: "Сервер", color = RiftMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = RiftBorder)
        val current = tab
        if (current == null) {
            val groups = listOf(
                (conversation.title ?: "Сервер") to listOfNotNull(SrvTab.OVERVIEW.takeIf { admin }, SrvTab.SAFETY.takeIf { admin }),
                "Сообщество" to listOfNotNull(SrvTab.PUBLIC.takeIf { admin }, SrvTab.BOOSTS.takeIf { admin }, SrvTab.TAG.takeIf { admin }),
                "Люди" to listOfNotNull(SrvTab.MEMBERS, SrvTab.ROLES.takeIf { admin }, SrvTab.INVITES.takeIf { admin }),
                "Модерация" to listOfNotNull(SrvTab.AUDIT.takeIf { admin }, SrvTab.BANS.takeIf { admin }, SrvTab.MUTES.takeIf { admin }, SrvTab.DANGER.takeIf { owner }),
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                groups.forEach { (title, items) ->
                    if (items.isEmpty()) return@forEach
                    item(key = "g_$title") { SectionLabel(title, Modifier.padding(top = 8.dp, start = 4.dp)) }
                    items(items, key = { it.name }) { t ->
                        Row(Modifier.fillMaxWidth().clickable { tab = t }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.title, color = RiftText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text("›", color = RiftFaint, fontSize = 18.sp)
                        }
                    }
                }
                if (owner) item(key = "delete") {
                    HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 8.dp))
                    Text("Удалить сервер", color = RiftDnd, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clickable { confirmDelete = true }.padding(horizontal = 16.dp, vertical = 13.dp))
                }
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                when (current) {
                    SrvTab.OVERVIEW -> OverviewTab(conversation, viewModel)
                    SrvTab.SAFETY -> SafetyTab(conversation, state)
                    SrvTab.PUBLIC -> PublicTab(conversation)
                    SrvTab.BOOSTS -> BoostsTab(conversation)
                    SrvTab.TAG -> TagTab(conversation)
                    SrvTab.MEMBERS -> MembersTab(conversation, state, owner || admin)
                    SrvTab.ROLES -> RolesTab(conversation)
                    SrvTab.INVITES -> InvitesTab(conversation, state)
                    SrvTab.AUDIT -> AuditTab(conversation)
                    SrvTab.BANS -> BansTab(conversation)
                    SrvTab.MUTES -> MutesTab(conversation, state)
                    SrvTab.DANGER -> DangerTab(conversation, state, viewModel, onDone = onClose)
                }
            }
        }
    }
    if (confirmDelete) ConfirmDialog(
        title = "Удалить сервер",
        text = "Сервер «${conversation.title ?: ""}» будет удалён вместе со всеми каналами и сообщениями. Это действие нельзя отменить.",
        confirm = "Удалить сервер",
        onConfirm = { confirmDelete = false; viewModel.deleteServer(conversation.id); onClose() },
        onDismiss = { confirmDelete = false }
    )
}

// ---------------------------------------------------------------- общие элементы формы

@Composable
private fun TabColumn(title: String, sub: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        sub?.let { Text(it, color = RiftMuted, fontSize = 13.sp) }
        content()
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun FormLabel(text: String) =
    Text(text.uppercase(), color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)

@Composable
internal fun FormField(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "",
    singleLine: Boolean = true, maxLength: Int = 200, number: Boolean = false, enabled: Boolean = true, minLines: Int = 1
) {
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 11.dp)) {
        if (value.isEmpty()) Text(placeholder, color = RiftFaint, fontSize = 14.sp)
        BasicTextField(
            value = value, onValueChange = { if (it.length <= maxLength) onChange(it) }, singleLine = singleLine, enabled = enabled,
            minLines = minLines, textStyle = TextStyle(color = if (enabled) RiftText else RiftMuted, fontSize = 14.sp), cursorBrush = SolidColor(RiftRed),
            keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun ToggleRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) RiftText else RiftMuted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, color = RiftMuted, fontSize = 12.sp) }
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = RiftRed, uncheckedThumbColor = RiftMuted,
            uncheckedTrackColor = RiftPanelRaised, uncheckedBorderColor = RiftBorder))
    }
}

/** Выбор из списка: на телефоне открывается отдельным листом снизу, а не поверх соседних полей. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectField(options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit, enabled: Boolean = true, title: String? = null) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).border(1.dp, if (open) RiftRed else RiftBorder, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled) { open = true }.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(options.firstOrNull { it.first == value }?.second ?: options.firstOrNull()?.second.orEmpty(), color = RiftText, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (open) "˄" else "˅", color = RiftMuted, fontSize = 13.sp)
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = RiftPanel, dragHandle = null,
        contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            if (title != null) Text(title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                options.forEach { (k, label) ->
                    val on = k == value
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(8.dp)).background(if (on) RiftPanelRaised else Color.Transparent)
                        .clickable { Sounds.ui("select"); open = false; onChange(k) }.padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = if (on) RiftRed else RiftText, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        if (on) Text("✓", color = RiftRed, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private val PALETTE = listOf("#FF3232", "#E662B7", "#9B59B6", "#3498DB", "#1ABC9C", "#2ECC71", "#F1C40F", "#E67E22", "#99AAB5", "#FFFFFF")

private fun hexColor(hex: String): Color = Color(Social.tagColor(hex).toInt())

@Composable
internal fun ColorField(label: String, value: String, onChange: (String) -> Unit, enabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FormLabel(label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(hexColor(value)))
            Spacer(Modifier.width(8.dp))
            FormField(value, { v -> onChange(v.uppercase().let { if (it.startsWith("#")) it else "#$it" }.take(7)) }, Modifier.weight(1f), "#FF3232", maxLength = 7, enabled = enabled)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PALETTE.forEach { c ->
                Box(Modifier.size(22.dp).clip(CircleShape).background(hexColor(c))
                    .then(if (c.equals(value, true)) Modifier.border(2.dp, RiftText, CircleShape) else Modifier)
                    .clickable(enabled = enabled) { onChange(c) })
            }
        }
    }
}

@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = RiftPanel,
        title = { Text(title, color = RiftText, fontWeight = FontWeight.Bold) },
        text = { Text(text, color = RiftMuted) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = RiftMuted) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = RiftDnd, fontWeight = FontWeight.SemiBold) } })
}

@Composable
private fun rememberToast(): (String) -> Unit {
    val ctx = LocalContext.current
    return remember(ctx) { { msg: String -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() } }
}

/** Загружает данные раздела: null — грузится, иначе результат. */
@Composable
private fun <T> rememberLoad(key: Any, load: suspend () -> Result<T>): Pair<Result<T>?, () -> Unit> {
    var version by remember(key) { mutableIntStateOf(0) }
    var value by remember(key) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(key, version) { value = load() }
    return value to { version++ }
}

@Composable
private fun Loading() = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(color = RiftRed, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
}

// ---------------------------------------------------------------- разделы

@Composable
private fun OverviewTab(conversation: Conversation, viewModel: RiftViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val servers by Social.servers.collectAsState()
    val social = servers[conversation.id]
    var title by remember { mutableStateOf(conversation.title.orEmpty()) }
    var desc by remember { mutableStateOf(conversation.description ?: social?.description.orEmpty()) }
    var cover by remember { mutableStateOf<String?>(social?.bannerUrl ?: conversation.coverUrl) }
    var avatar by remember { mutableStateOf<String?>(conversation.avatarUrl ?: social?.avatarUrl) }
    var busy by remember { mutableStateOf(false) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val data = ServerAdmin.imageDataUrl(ctx, uri, 1280) ?: return@launch toast("Не удалось открыть изображение")
            ServerAdmin.setCover(conversation.id, data).onSuccess { cover = data; toast("Обложка обновлена"); viewModel.reloadServer(conversation.id) }
                .onFailure { toast(it.message ?: "Ошибка") }
        }
    }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val data = ServerAdmin.imageDataUrl(ctx, uri, 512) ?: return@launch toast("Не удалось открыть изображение")
            ServerAdmin.setAvatar(conversation.id, data).onSuccess { avatar = data; toast("Значок обновлён"); viewModel.reloadServer(conversation.id) }
                .onFailure { toast(it.message ?: "Ошибка") }
        }
    }
    TabColumn("Обзор сервера") {
        FormLabel("Обложка")
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(RiftPanel)
            .border(1.dp, RiftBorder, RoundedCornerShape(10.dp))
            .clickable { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, contentAlignment = Alignment.Center) {
            val url = cover?.let { if (it.startsWith("data:")) it else resolveMessengerAssetUrl(it) }
            if (url != null) AsyncImage(url, "Обложка", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                McIcon("newchatV2/addFile.svg", 16.dp, tint = RiftMuted); Spacer(Modifier.width(6.dp)); Text("960×540", color = RiftMuted, fontSize = 13.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable { pickAvatar.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                val a = avatar
                if (a != null && a.startsWith("data:")) AsyncImage(a, null, Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop)
                else ImageAvatar(a, title.ifBlank { "С" }, 64.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Значок сервера", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Нажмите, чтобы выбрать изображение", color = RiftMuted, fontSize = 12.sp)
            }
        }
        FormLabel("Название сервера")
        FormField(title, { title = it }, maxLength = 64)
        FormLabel("Описание")
        FormField(desc, { desc = it }, singleLine = false, maxLength = 300, minLines = 3, placeholder = "О чём этот сервер?")
        PillButton("Сохранить", primary = true, enabled = !busy && title.isNotBlank()) {
            busy = true
            scope.launch {
                ServerAdmin.updateOverview(conversation.id, title.trim(), desc.trim())
                    .onSuccess { toast("Сохранено"); viewModel.reloadServer(conversation.id) }
                    .onFailure { toast(it.message ?: "Ошибка") }
                busy = false
            }
        }
    }
}

@Composable
private fun SafetyTab(conversation: Conversation, state: RiftUiState) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, _) = rememberLoad("safety" + conversation.id) { ServerAdmin.safety(conversation.id) }
    val channels = state.serverDetails?.channels?.channels.orEmpty().filter { !it.isVoice }
    val channelOptions = listOf("" to "Не выбран") + channels.map { it.id to "# " + it.name }
    TabColumn("Безопасность", "Проверка при входе, вложения и канал, куда пишутся системные сообщения.") {
        val base = loaded?.getOrNull()
        if (loaded == null) { Loading(); return@TabColumn }
        var s by remember(base) { mutableStateOf(base ?: ServerSafety()) }
        FormLabel("Уровень проверки")
        SelectField(listOf("0" to "Нет", "1" to "Аккаунт старше 10 минут", "2" to "Нужен аватар"), s.verificationLevel.toString(),
            { s = s.copy(verificationLevel = it.toInt()) })
        FormLabel("Вложения")
        SelectField(listOf("disabled" to "Все, у кого есть право канала", "all" to "Только администраторы"), s.explicitFilter, { s = s.copy(explicitFilter = it) })
        FormLabel("Уведомления по умолчанию")
        SelectField(listOf("all" to "Все сообщения", "mentions" to "Только упоминания"), s.notifyDefault, { s = s.copy(notifyDefault = it) })
        FormLabel("Системные сообщения")
        SelectField(channelOptions, s.systemChannelId.orEmpty(), { s = s.copy(systemChannelId = it) })
        FormLabel("Канал правил")
        SelectField(channelOptions, s.rulesChannelId.orEmpty(), { s = s.copy(rulesChannelId = it) })
        PillButton("Сохранить", primary = true) {
            scope.launch { ServerAdmin.saveSafety(conversation.id, s).onSuccess { toast("Настройки сохранены") }.onFailure { toast(it.message ?: "Ошибка") } }
        }
    }
}

@Composable
private fun PublicTab(conversation: Conversation) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val servers by Social.servers.collectAsState()
    LaunchedEffect(conversation.id) { Social.loadServer(conversation.id) }
    val server = servers[conversation.id]
    var isPublic by remember(server) { mutableStateOf(server?.isPublic ?: false) }
    var community by remember(server) { mutableStateOf(server?.community ?: false) }
    var desc by remember(server) { mutableStateOf(server?.description ?: conversation.description.orEmpty()) }
    var tags by remember(server) { mutableStateOf(server?.tags.orEmpty().joinToString(", ")) }
    TabColumn("Публичность", "В «Путешествие» попадают публичные серверы с бустами. Приватные и серверы без бустов туда не входят.") {
        ToggleRow("Публичный сервер", "Может попасть в каталог «Путешествие», если на сервере есть бусты", isPublic) { isPublic = it }
        ToggleRow("Сервер сообщества", "Открытый сервер с описанием и тегами", community) { community = it }
        FormLabel("Описание")
        FormField(desc, { desc = it }, singleLine = false, maxLength = 300, minLines = 3)
        FormLabel("Теги через запятую")
        FormField(tags, { tags = it }, placeholder = "общение, проект")
        PillButton("Сохранить видимость", primary = true) {
            scope.launch {
                ServerAdmin.saveSocial(conversation.id, mapOf(
                    "public" to isPublic, "community" to community, "description" to desc.trim(),
                    "tags" to tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                )).onSuccess { toast("Настройки видимости сохранены") }.onFailure { toast(it.message ?: "Ошибка") }
            }
        }
    }
}

@Composable
private fun BoostsTab(conversation: Conversation) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val servers by Social.servers.collectAsState()
    LaunchedEffect(conversation.id) { Social.loadServer(conversation.id) }
    val server = servers[conversation.id]
    var collect by remember(server) { mutableStateOf(server?.boostCollectEnabled ?: false) }
    var widget by remember(server) { mutableStateOf(server?.boostWidgetVisible ?: false) }
    TabColumn("Бусты сервера", "Сбор бустов открывает функции сервера. Показ шкалы включает виджет «Нужно бустов» в списке каналов.") {
        ToggleRow("Собирать бусты", "Если выключено, прогресс и функции буста на этом сервере не работают", collect) { collect = it; if (!it) widget = false }
        ToggleRow("Показывать шкалу бустов", "Виджет в списке каналов. По умолчанию скрыт", widget, enabled = collect) { widget = it }
        Text("Сейчас бустов: ${server?.boosts ?: 0} · уровень ${server?.boostLevel ?: 0}", color = RiftMuted, fontSize = 13.sp)
        PillButton("Сохранить настройки бустов", primary = true) {
            scope.launch {
                ServerAdmin.saveSocial(conversation.id, mapOf("boostCollectEnabled" to collect, "boostWidgetVisible" to (collect && widget)))
                    .onSuccess { toast("Настройки бустов сохранены") }.onFailure { toast(it.message ?: "Ошибка") }
            }
        }
    }
}

@Composable
private fun TagTab(conversation: Conversation) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val servers by Social.servers.collectAsState()
    LaunchedEffect(conversation.id) { Social.loadServer(conversation.id) }
    val server = servers[conversation.id]
    val unlocked = server?.tagUnlocked == true
    var name by remember(server) { mutableStateOf(server?.tag?.name.orEmpty()) }
    var icon by remember(server) { mutableStateOf(server?.tag?.icon ?: "tag_1") }
    var color by remember(server) { mutableStateOf(server?.tag?.color?.takeIf { it.startsWith("#") } ?: "#FF3232") }
    val note = when {
        server?.boostCollectEnabled != true -> ". Сбор бустов выключен"
        unlocked -> ""
        else -> ". Тег откроется после буста"
    }
    TabColumn("Тег сервера", "Короткий тег участник ставит себе сам. Бусты: ${server?.boosts ?: 0} · уровень ${server?.boostLevel ?: 0}$note.") {
        FormLabel("Короткий тег")
        FormField(name, { name = it }, maxLength = 8, enabled = unlocked)
        FormLabel("Значок")
        // 41 значок из assets/badges/discord/guilds — как tagIcons() в MC.
        val icons = (1..41).map { "tag_$it" to "badges/discord/guilds/$it.svg" }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            icons.chunked(8).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (id, asset) ->
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(if (id == icon) RiftPanelRaised else RiftPanel)
                            .then(if (id == icon) Modifier.border(1.dp, RiftRed, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable(enabled = unlocked) { icon = id }, contentAlignment = Alignment.Center) {
                            TagIcon(asset, 20.dp, tone = hexColor(color))
                        }
                    }
                }
            }
        }
        ColorField("Цвет", color, { color = it }, enabled = unlocked)
        Row(Modifier.clip(RoundedCornerShape(6.dp)).background(RiftPanelRaised).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TagIcon(icons.firstOrNull { it.first == icon }?.second ?: "badges/discord/guilds/1.svg", 16.dp, tone = hexColor(color))
            Spacer(Modifier.width(5.dp))
            Text(name.ifBlank { "ТЕГ" }, color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        PillButton("Сохранить тег", primary = true, enabled = unlocked && name.isNotBlank()) {
            scope.launch {
                ServerAdmin.saveTag(conversation.id, name.trim(), icon, color).onSuccess { toast("Тег сервера сохранён") }.onFailure { toast(it.message ?: "Ошибка") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MembersTab(conversation: Conversation, state: RiftUiState, canManage: Boolean) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, reload) = rememberLoad("members" + conversation.id) { ServerAdmin.members(conversation.id) }
    val (rolesLoaded, _) = rememberLoad("mroles" + conversation.id) { ServerAdmin.roles(conversation.id) }
    val roles = rolesLoaded?.getOrNull().orEmpty()
    var q by remember { mutableStateOf("") }
    val list = loaded?.getOrNull() ?: conversation.members.map { ServerMember(it) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Text("Участники — ${list.size}", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        RiftSearchBox(q, { q = it }, "Поиск участников")
        Spacer(Modifier.height(8.dp))
        if (loaded == null && list.isEmpty()) Loading()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list.filter { q.isBlank() || (it.user.shownName).contains(q, true) }, key = { it.user.id ?: it.hashCode().toString() }) { m ->
                val person = state.person(m.user.id) ?: m.user
                var nick by remember(m) { mutableStateOf(m.nickname.orEmpty()) }
                var rolePick by remember { mutableStateOf(false) }
                val isOwner = m.user.id != null && m.user.id == conversation.createdBy
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FaceAvatar(person, 36.dp, showStatus = true)
                        Spacer(Modifier.width(10.dp))
                        Text(person.shownName, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (isOwner) { Spacer(Modifier.width(4.dp)); McIcon("badges/discord/server/crown.svg", 14.dp, tint = RiftIdle, description = "Владелец") }
                        Spacer(Modifier.weight(1f))
                    }
                    if (canManage) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FormField(nick, { nick = it }, Modifier.weight(1f), "Никнейм на сервере", maxLength = 32)
                            if (nick != m.nickname.orEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                PillButton("OK", primary = true) {
                                    val uid = m.user.id ?: return@PillButton
                                    scope.launch { ServerAdmin.setNickname(conversation.id, uid, nick.trim()).onSuccess { toast("Никнейм сохранён"); reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                                }
                            }
                        }
                    }
                    val mine = roles.filter { it.id in m.roleIds }
                    if (mine.isNotEmpty() || (canManage && roles.isNotEmpty())) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            mine.forEach { r ->
                                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(RiftPanelRaised)
                                    .clickable(enabled = canManage) {
                                        val uid = m.user.id ?: return@clickable
                                        scope.launch { ServerAdmin.removeRole(conversation.id, uid, r.id).onSuccess { reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                                    }.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(hexColor(r.color)))
                                    Spacer(Modifier.width(5.dp))
                                    Text(r.name + if (canManage) "  ×" else "", color = RiftText, fontSize = 12.sp)
                                }
                            }
                            if (canManage && roles.any { it.id !in m.roleIds }) Box {
                                Text("+ роль", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).clickable { rolePick = true }.padding(horizontal = 8.dp, vertical = 3.dp))
                                DropdownMenu(expanded = rolePick, onDismissRequest = { rolePick = false }, containerColor = RiftPanelRaised) {
                                    roles.filter { it.id !in m.roleIds }.forEach { r ->
                                        DropdownMenuItem(text = { Text(r.name, color = hexColor(r.color)) }, onClick = {
                                            rolePick = false
                                            val uid = m.user.id ?: return@DropdownMenuItem
                                            scope.launch { ServerAdmin.assignRole(conversation.id, uid, r.id).onSuccess { reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = RiftBorder)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RolesTab(conversation: Conversation) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, reload) = rememberLoad("roles" + conversation.id) { ServerAdmin.roles(conversation.id) }
    var selected by remember { mutableStateOf<String?>(null) }
    val roles = loaded?.getOrNull().orEmpty()
    val role = roles.firstOrNull { it.id == selected } ?: roles.firstOrNull()
    TabColumn("Роли", "Роли объединяют участников и выдают им права. Цвет старшей роли окрашивает имя.") {
        PillButton("+ Создать роль", primary = true) {
            scope.launch { ServerAdmin.createRole(conversation.id).onSuccess { selected = it?.id; reload() }.onFailure { toast(it.message ?: "Ошибка") } }
        }
        if (loaded == null) { Loading(); return@TabColumn }
        if (roles.isEmpty()) { EmptyState("Ролей пока нет. Создайте первую."); return@TabColumn }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            roles.forEach { r ->
                val on = r.id == role?.id
                Row(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftPanelRaised else RiftPanel)
                    .clickable { selected = r.id }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(hexColor(r.color)))
                    Spacer(Modifier.width(6.dp))
                    Text(r.name, color = RiftText, fontSize = 13.sp)
                }
            }
        }
        if (role != null) {
            var name by remember(role) { mutableStateOf(role.name) }
            var color by remember(role) { mutableStateOf(role.color.takeIf { it.startsWith("#") } ?: "#99AAB5") }
            var perms by remember(role) { mutableStateOf(role.permissions) }
            FormLabel("Название роли")
            FormField(name, { name = it }, maxLength = 40)
            ColorField("Цвет", color, { color = it })
            PERMS.forEach { (title, list) ->
                Spacer(Modifier.height(4.dp))
                FormLabel(title)
                list.forEach { (key, label) ->
                    ToggleRow(label, null, perms[key] == true) { perms = perms + (key to it) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Удалить роль", danger = true) {
                    scope.launch { ServerAdmin.deleteRole(conversation.id, role.id).onSuccess { selected = null; reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                }
                PillButton("Сохранить", primary = true) {
                    val all = PERMS.flatMap { it.second }.associate { it.first to (perms[it.first] == true) }
                    scope.launch {
                        ServerAdmin.updateRole(conversation.id, role.id, name.trim().ifBlank { role.name }, color, all)
                            .onSuccess { toast("Роль сохранена"); reload() }.onFailure { toast(it.message ?: "Ошибка") }
                    }
                }
            }
        }
    }
}

@Composable
private fun InvitesTab(conversation: Conversation, state: RiftUiState) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val (loaded, reload) = rememberLoad("invites" + conversation.id) { ServerAdmin.invites(conversation.id) }
    var uses by remember { mutableStateOf("0") }
    var exp by remember { mutableStateOf("0") }
    fun copy(code: String) = scope.launch {
        clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("invite", code)))
        toast("Код приглашения скопирован")
    }
    TabColumn("Приглашения") {
        FormLabel("Сколько раз можно войти")
        FormField(uses, { uses = it.filter(Char::isDigit).take(3) }, placeholder = "0 — без лимита", number = true)
        FormLabel("Истекает")
        SelectField(listOf("0" to "Никогда", "1800" to "30 минут", "3600" to "1 час", "86400" to "1 день", "604800" to "7 дней"), exp, { exp = it })
        PillButton("Создать приглашение", primary = true) {
            scope.launch {
                ServerAdmin.createInvite(conversation.id, uses.toIntOrNull()?.coerceIn(0, 100) ?: 0, exp.toLong())
                    .onSuccess { copy(it); reload() }.onFailure { toast(it.message ?: "Ошибка") }
            }
        }
        val list = loaded?.getOrNull()
        when {
            loaded == null -> Loading()
            list.isNullOrEmpty() -> EmptyState("Активных приглашений нет.")
            else -> list.forEach { i ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(i.code, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        val who = i.creatorId?.let { state.nameOf(it) } ?: "—"
                        Text("$who · ${i.uses}${i.maxUses?.let { " / $it" } ?: ""} · ${if (i.expiresAt != null) "до " + fmt(i.expiresAt) else "Никогда"}",
                            color = RiftMuted, fontSize = 12.sp)
                    }
                    IconButton(onClick = { copy(i.code) }) { McIcon("newchatV2/copy.svg", 16.dp, tint = RiftMuted, description = "Копировать") }
                    IconButton(onClick = { scope.launch { ServerAdmin.deleteInvite(conversation.id, i.code).onSuccess { reload() }.onFailure { toast(it.message ?: "Ошибка") } } }) {
                        McIcon("newchatV2/delete.svg", 16.dp, tint = RiftDnd, description = "Удалить")
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditTab(conversation: Conversation) {
    val (loaded, _) = rememberLoad("audit" + conversation.id) { ServerAdmin.audit(conversation.id) }
    TabColumn("Журнал аудита", "Кто менял роли, банил, кикал и правил настройки сервера.") {
        val list = loaded?.getOrNull()
        when {
            loaded == null -> Loading()
            list.isNullOrEmpty() -> EmptyState("Записей пока нет.")
            else -> list.forEach { a ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).padding(10.dp)) {
                    Row {
                        Text(a.actor, color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(fmt(a.createdAt), color = RiftFaint, fontSize = 11.sp)
                    }
                    Text(AUDIT_LABELS[a.action] ?: a.action, color = RiftRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(a.detail, color = RiftMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun BansTab(conversation: Conversation) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, reload) = rememberLoad("bans" + conversation.id) { ServerAdmin.bans(conversation.id) }
    val list = loaded?.getOrNull()
    TabColumn("Баны — ${list?.size ?: 0}") {
        when {
            loaded == null -> Loading()
            list.isNullOrEmpty() -> EmptyState("Забаненных пользователей нет.")
            else -> list.forEach { b ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.username, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text((b.reason?.ifBlank { null } ?: "—") + " · " + if (b.permanent) "Навсегда" else b.expiresAt?.let { "до " + fmt(it) } ?: "—",
                            color = RiftMuted, fontSize = 12.sp)
                    }
                    PillButton("Разбанить") {
                        scope.launch { ServerAdmin.unban(conversation.id, b.userId).onSuccess { reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                    }
                }
            }
        }
    }
}

@Composable
private fun MutesTab(conversation: Conversation, state: RiftUiState) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, reload) = rememberLoad("mutes" + conversation.id) { ServerAdmin.mutes(conversation.id) }
    val list = loaded?.getOrNull()
    TabColumn("Тайм-ауты — ${list?.size ?: 0}", "Заглушенные участники не могут писать, пока срок не кончится.") {
        when {
            loaded == null -> Loading()
            list.isNullOrEmpty() -> EmptyState("Тайм-аутов нет.")
            else -> list.forEach { m ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanel).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.username ?: state.nameOf(m.userId), color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text((m.reason?.ifBlank { null } ?: "—") + " · " + (m.expiresAt?.let { "до " + fmt(it) } ?: "—"), color = RiftMuted, fontSize = 12.sp)
                    }
                    PillButton("Снять") {
                        scope.launch { ServerAdmin.unmute(conversation.id, m.userId).onSuccess { reload() }.onFailure { toast(it.message ?: "Ошибка") } }
                    }
                }
            }
        }
    }
}

@Composable
private fun DangerTab(conversation: Conversation, state: RiftUiState, viewModel: RiftViewModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val (loaded, _) = rememberLoad("danger" + conversation.id) { ServerAdmin.members(conversation.id) }
    val list = (loaded?.getOrNull() ?: conversation.members.map { ServerMember(it) }).filter { it.user.id != null && it.user.id != state.me?.id }
    var pick by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    TabColumn("Опасная зона", "Передача владения необратима: новый владелец сможет удалить сервер.") {
        FormLabel("Новый владелец")
        SelectField(listOf("" to "Выберите участника") + list.map { it.user.id!! to (state.person(it.user.id)?.shownName ?: it.user.shownName) }, pick, { pick = it })
        PillButton("Передать владение", danger = true, enabled = pick.isNotBlank()) { confirm = true }
    }
    if (confirm) ConfirmDialog("Передать сервер", "Владельцем станет ${state.nameOf(pick)}. Вы останетесь участником.", "Передать",
        onConfirm = {
            confirm = false
            scope.launch {
                ServerAdmin.transfer(conversation.id, pick).onSuccess { toast("Владение передано"); viewModel.reloadServer(conversation.id); onDone() }
                    .onFailure { toast(it.message ?: "Ошибка") }
            }
        }, onDismiss = { confirm = false })
}

// ---------------------------------------------------------------- создание и вход

/** «Создайте свой сервер» — окно из MC-Messenger. */
@Composable
internal fun CreateServerDialog(defaultName: String, onCreate: (String, String, Uri?) -> Unit, onJoinInstead: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    var desc by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) image = it }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = RiftPanel,
        title = { Text("Создайте свой сервер", color = RiftText, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Сервер — место, где вы с друзьями общаетесь в каналах и голосе. Название можно изменить позже.", color = RiftMuted, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(80.dp).clip(CircleShape).clickable { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        contentAlignment = Alignment.Center) {
                        if (image != null) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else {
                            val dash = RiftMuted
                            Canvas(Modifier.fillMaxSize()) {
                                drawCircle(dash, style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                McIcon("newchatV2/addFile.svg", 20.dp, tint = RiftMuted)
                                Text("Загрузить", color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                FormLabel("Название сервера")
                FormField(name, { name = it }, maxLength = 64)
                FormLabel("Описание (необязательно)")
                FormField(desc, { desc = it }, placeholder = "О чём этот сервер?", singleLine = false, maxLength = 300, minLines = 2)
                Row {
                    Text("Уже есть приглашение? ", color = RiftMuted, fontSize = 13.sp)
                    Text("Присоединиться к серверу", color = RiftBlue, fontSize = 13.sp, modifier = Modifier.clickable { onJoinInstead() })
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = RiftMuted) } },
        confirmButton = { PillButton("Создать", primary = true, enabled = name.isNotBlank()) { onCreate(name.trim(), desc.trim(), image) } }
    )
}

@Composable
internal fun JoinServerDialog(onJoin: (String) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = RiftPanel,
        title = { Text("Присоединиться к серверу", color = RiftText, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Введите приглашение, чтобы присоединиться к существующему серверу.", color = RiftMuted, fontSize = 13.sp)
                FormLabel("Ссылка-приглашение")
                FormField(code, { code = it }, placeholder = "Код или ссылка приглашения", maxLength = 200)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = RiftMuted) } },
        confirmButton = { PillButton("Присоединиться", primary = true, enabled = code.isNotBlank()) { onJoin(code.trim()) } }
    )
}
