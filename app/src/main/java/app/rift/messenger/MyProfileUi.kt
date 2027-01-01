package app.rift.messenger

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** «Настроить свой профиль» из MC-Messenger: описание, ссылки, тег сервера и обложка. */
@Composable
internal fun ProfileEditorScreen(state: RiftUiState, onClose: () -> Unit) {
    val me = state.me ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val users by Social.users.collectAsState()
    val servers by Social.servers.collectAsState()
    LaunchedEffect(me.id) { me.id?.let { Social.loadUser(it) } }
    val social = me.id?.let { users[it] }
    var bio by remember(social) { mutableStateOf(social?.bio ?: me.bio.orEmpty()) }
    var youtube by remember(social) { mutableStateOf(social?.links?.get("youtube").orEmpty()) }
    var telegram by remember(social) { mutableStateOf(social?.links?.get("telegram").orEmpty()) }
    var namemc by remember(social) { mutableStateOf(social?.links?.get("namemc").orEmpty()) }
    var tagServer by remember(social) { mutableStateOf(social?.guildTag?.serverId.orEmpty()) }
    var banner by remember(social) { mutableStateOf(social?.bannerUrl) }
    var busy by remember { mutableStateOf(false) }
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
    BackHandler(onBack = onClose)

    // Для выбора подходят серверы, где уже есть тег, как в MC.
    val tagOptions = listOf("" to "Без тега сервера") + state.conversations.filter { it.isServer }.mapNotNull { c ->
        val t = servers[c.id]?.tag?.name ?: return@mapNotNull null
        c.id to "${c.title ?: "Сервер"} · $t"
    }
    LaunchedEffect(state.conversations.size) {
        state.conversations.filter { it.isServer && servers[it.id] == null }.take(20).forEach { runCatching { Social.loadServer(it.id) } }
    }
    val pickBanner = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val data = ServerAdmin.imageDataUrl(ctx, uri, 1280) ?: return@launch toast("Не удалось открыть изображение")
            ServerAdmin.setBanner(data)
                .onSuccess { banner = data; toast("Обложка сохранена"); me.id?.let { Social.loadUser(it) } }
                .onFailure { toast(it.message ?: "Обложка доступна с Prime") }
        }
    }

    Column(Modifier.fillMaxSize().background(RiftBg).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            Text("Настроить профиль", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = RiftBorder)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Превью как карточка профиля
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel)) {
                Column {
                    Box(Modifier.fillMaxWidth().height(96.dp).background(RiftPanelRaised)) {
                        val b = banner?.let { if (it.startsWith("data:")) it else resolveMessengerAssetUrl(it) }
                        if (!b.isNullOrBlank()) AsyncImage(b, "Обложка", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        FaceAvatar(me, 48.dp, showStatus = true)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(me.shownName, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("@" + (me.username ?: me.shownName), color = RiftMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
            FormLabel("Описание")
            FormField(bio, { bio = it }, placeholder = "До 500 символов", singleLine = false, maxLength = 500, minLines = 3)
            FormLabel("YouTube")
            FormField(youtube, { youtube = it }, maxLength = 200)
            FormLabel("Telegram")
            FormField(telegram, { telegram = it }, maxLength = 200)
            FormLabel("NameMC")
            FormField(namemc, { namemc = it }, maxLength = 200)
            FormLabel("Тег сервера")
            SelectField(tagOptions, tagServer, { tagServer = it })
            PillButton("Обложка", modifier = Modifier.fillMaxWidth()) { pickBanner.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            PillButton("Сохранить профиль", primary = true, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                busy = true
                scope.launch {
                    val links = mapOf("youtube" to youtube.trim(), "telegram" to telegram.trim(), "namemc" to namemc.trim())
                    val r = ServerAdmin.saveProfile(bio.trim(), links)
                        .mapCatching { ServerAdmin.setGuildTag(tagServer.ifBlank { null }).getOrThrow() }
                    r.onSuccess { toast("Профиль сохранён"); me.id?.let { Social.loadUser(it) }; onClose() }
                        .onFailure { toast(it.message ?: "Не удалось сохранить профиль") }
                    busy = false
                }
            }
            PillButton("Отмена", modifier = Modifier.fillMaxWidth()) { onClose() }
        }
    }
}

/** Настройки у профиля игрока (шестерёнка в нижней панели, как в MC-Messenger). */
@Composable
internal fun AppSettingsScreen(state: RiftUiState, viewModel: RiftViewModel, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    var editor by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var confirmOut by remember { mutableStateOf(false) }
    var notifSheet by remember { mutableStateOf(false) }
    val me = state.me
    if (editor) { ProfileEditorScreen(state, onClose = { editor = false }); return }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(RiftBg)) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            Text("Настройки", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = RiftBorder)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (me != null) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).clickable { me.id?.let(onOpenProfile) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    FaceAvatar(me, 52.dp, showStatus = true)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(me.shownName, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(presenceLabel(me), color = RiftText.copy(alpha = 0.62f), fontSize = 12.sp, style = TightStatus)
                    }
                    Text("›", color = RiftFaint, fontSize = 18.sp)
                }
                PillButton("Настроить профиль", primary = true, modifier = Modifier.fillMaxWidth()) { editor = true }
            }
            SectionLabel("Внешний вид", Modifier.padding(top = 8.dp))
            Text("Цвет акцента", color = RiftText, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(0xFFED4245, 0xFF5865F2, 0xFF3BA55D, 0xFFF0A020, 0xFFE662B7).map { Color(it) }.forEach { c ->
                    Box(Modifier.size(34.dp).clip(CircleShape).background(c)
                        .then(if (RiftPrefs.accent == c) Modifier.border(2.dp, RiftText, CircleShape) else Modifier)
                        .clickable { RiftPrefs.pickAccent(c) })
                }
                Box(Modifier.size(34.dp).clip(CircleShape).border(1.dp, RiftBorder, CircleShape).clickable { picker = true }, contentAlignment = Alignment.Center) {
                    Text("+", color = RiftMuted, fontSize = 18.sp)
                }
            }
            Text("Оформление клиента", color = RiftText, fontSize = 14.sp)
            SelectField(listOf("rift" to "Rift (как MC-Messenger)", "social" to "Undefined Social (нижние вкладки)"), RiftPrefs.uiMode,
                onChange = { RiftPrefs.pickUiMode(it) }, title = "Оформление клиента")
            ThemeAndWallpaper(onError = viewModel::showError)
            ToggleRow("Анимации интерфейса", "Плавные переходы между экранами", RiftPrefs.animations) { RiftPrefs.toggle("animations", it) }
            ToggleRow("Новогодний режим", "Снег поверх интерфейса", RiftPrefs.snow) { RiftPrefs.toggle("snow", it) }
            SectionLabel("Интерфейс клиента", Modifier.padding(top = 8.dp))
            SettingsCard("Язык интерфейса", "Вы можете помочь с переводом Rift Messenger: создайте PR с нужным языком в репозитории.") {
                Box(Modifier.width(140.dp)) { SelectField(L10n.languages, RiftPrefs.language, RiftPrefs::pickLanguage) }
            }
            SettingsCard("Масштаб интерфейса", "Размер текста и элементов на страницах") {}
            ScaleDots()
            SectionLabel("Подключение и регион", Modifier.padding(top = 8.dp))
            RouteCard()
            SectionLabel("Звуки", Modifier.padding(top = 8.dp))
            ToggleRow("Звуки интерфейса", "Тихий щелчок при нажатии на кнопки", RiftPrefs.uiSounds) { RiftPrefs.toggle("ui_sounds", it) }
            ToggleRow("Рингтоны звонков", "Входящий и исходящий звонок, вход и выход из голосового", RiftPrefs.callSounds) { RiftPrefs.toggle("call_sounds", it) }
            ToggleRow("Звуки сообщений", "Отправка и новые сообщения", RiftPrefs.messageSounds) { RiftPrefs.toggle("message_sounds", it) }
            SectionLabel("Уведомления", Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToggleRow("Уведомления", "Сообщения, упоминания и звонки", RiftPrefs.notifications, modifier = Modifier.weight(1f), onChange = { RiftPrefs.toggle("notifications", it) })
                // Шестерёнка: какие категории включать.
                IconButton(onClick = { Sounds.tap(); notifSheet = true }, modifier = Modifier.size(40.dp)) {
                    McIcon("newchatV2/MenuIcons/settings.svg", 18.dp, tint = if (RiftPrefs.notifications) RiftMuted else RiftFaint, description = "Категории уведомлений")
                }
            }
            SectionLabel("Аккаунты", Modifier.padding(top = 8.dp))
            AccountsSection(state, viewModel)
            PillButton("Выйти из аккаунта", danger = true, modifier = Modifier.fillMaxWidth()) { confirmOut = true }
            Text("Rift Messenger · MC-Messenger для Android", color = RiftFaint, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
    if (picker) AccentPicker { picker = false }
    if (confirmOut) ConfirmDialog("Выйти из аккаунта", "Понадобится снова войти через Microsoft или Ely.by.", "Выйти",
        onConfirm = { confirmOut = false; viewModel.signOut() }, onDismiss = { confirmOut = false })
    if (notifSheet) NotificationCategoriesSheet(onDismiss = { notifSheet = false })
}

/** Шестерёнка «Уведомлений»: включать категории по отдельности, как в настройках MC-Messenger. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun NotificationCategoriesSheet(onDismiss: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = RiftPanel,
        contentWindowInsets = { WindowInsets.navigationBars }
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Что присылать", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
            Text("Работают вместе с системными настройками уведомлений и с заглушёнными каналами.", color = RiftMuted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
            ToggleRow("Сообщения", "Личные чаты и приглашения в мир", RiftPrefs.notifMessages) { RiftPrefs.toggle("notif_messages", it) }
            ToggleRow("Упоминания", "@ник, @everyone и ответы на серверах", RiftPrefs.notifMentions) { RiftPrefs.toggle("notif_mentions", it) }
            ToggleRow("Новые посты", "Публикации в «Новостях» и ленте MC-Messenger", RiftPrefs.notifNews) { RiftPrefs.toggle("notif_news", it) }
            ToggleRow("Звонки", "Входящие звонки и сигналы связи", RiftPrefs.notifCalls) { RiftPrefs.toggle("notif_calls", it) }
            Spacer(Modifier.height(10.dp))
        }
    }
}


@Composable
private fun SettingsCard(title: String, hint: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (hint.isNotBlank()) Text(hint, color = RiftMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

/** Ползунок масштаба из точек, как в «Интерфейс клиента». */
@Composable
private fun ScaleDots() {
    val steps = listOf(0.85f, 0.9f, 0.95f, 1f, 1.05f, 1.1f, 1.15f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        steps.forEach { v ->
            val on = kotlin.math.abs(RiftPrefs.uiScale - v) < 0.01f
            val before = v < RiftPrefs.uiScale
            Box(Modifier.weight(1f).height(28.dp).clickable { RiftPrefs.pickScale(v) }, contentAlignment = Alignment.Center) {
                Box(Modifier.then(if (on) Modifier.size(16.dp) else Modifier.fillMaxWidth().height(6.dp))
                    .clip(if (on) CircleShape else RoundedCornerShape(3.dp))
                    .background(if (on || before) RiftPrefs.accent else RiftPanelRaised))
            }
        }
    }
    Text("${(RiftPrefs.uiScale * 100).toInt()}%", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp))
}

/** Маршрут к сервисам: «Через Россию» / «Через Европу» / авто, с пингом обоих входов. */
@Composable
private fun RouteCard() {
    val ping by produceState<Pair<Long?, Long?>>(null to null, app.rift.messenger.data.Edge.route) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.rift.messenger.data.Edge.probe("ru") to app.rift.messenger.data.Edge.probe("eu")
        }
    }
    val route = app.rift.messenger.data.Edge.route
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Text("Подключение к uprojects.site", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Россия идёт напрямую на московский сервер. Европа — через eu.uprojects.site. Выбор сохраняется и не зависит от VPN.",
            color = RiftMuted, fontSize = 12.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(8.dp))
        SelectField(
            listOf("AUTO" to "Автоматически", "RU" to "Через Россию", "EU" to "Через Европу"), route.name,
            { app.rift.messenger.data.Edge.choose(app.rift.messenger.data.Edge.Route.valueOf(it)) }
        )
        Spacer(Modifier.height(6.dp))
        fun ms(v: Long?) = v?.let { "$it мс" } ?: "…"
        Text("Москва ${ms(ping.first)} · Европа ${ms(ping.second)}", color = RiftFaint, fontSize = 12.sp)
    }
}
