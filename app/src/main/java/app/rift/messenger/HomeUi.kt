package app.rift.messenger

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.*
import coil3.compose.AsyncImage

internal enum class HomePage { DMS, FRIENDS, INVITES, WORLDS, PRIME, DISCOVER }

/** Левая колонка серверов + панель (ЛС / сервер), как в MC-Messenger, но под телефон. */
@Composable
internal fun HomeScreen(
    state: RiftUiState,
    viewModel: RiftViewModel,
    page: HomePage,
    onPage: (HomePage) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenChat: (Conversation) -> Unit,
    onOpenProfile: (String) -> Unit,
    onShowMembers: () -> Unit,
    onOpenAgent: () -> Unit,
    onOpenCatalog: () -> Unit = {},
    onOpenHosting: () -> Unit = {},
    onOpenNews: () -> Unit = {},
    onOpenSkins: () -> Unit = {},
) {
    val active = state.activeConversation?.takeIf { it.isServer }
    var createDialog by remember { mutableStateOf(false) }
    var joinDialog by remember { mutableStateOf(false) }
    if (createDialog) CreateServerDialog(
        defaultName = "Сервер " + (state.me?.shownName ?: ""),
        onCreate = { t, d, img -> createDialog = false; viewModel.createServer(t, d, img) },
        onJoinInstead = { createDialog = false; joinDialog = true },
        onDismiss = { createDialog = false })
    if (joinDialog) JoinServerDialog(onJoin = { joinDialog = false; viewModel.joinInvite(it) }, onDismiss = { joinDialog = false })
    Row(Modifier.fillMaxSize()) {
        ServerRail(
            state = state,
            selectedServer = active?.id,
            homeSelected = active == null && page != HomePage.DISCOVER,
            discoverSelected = active == null && page == HomePage.DISCOVER,
            onHome = { if (active != null) viewModel.closeConversation(); onPage(HomePage.DMS) },
            onServer = { conv -> if (active?.id != conv.id) viewModel.openConversation(conv) },
            onDiscover = { if (active != null) viewModel.closeConversation(); onPage(HomePage.DISCOVER) },
            onAgent = onOpenAgent,
            onJoin = { joinDialog = true },
            onCreate = { createDialog = true },
            onCatalog = onOpenCatalog,
            onHosting = onOpenHosting,
            onNews = onOpenNews,
            onSkins = onOpenSkins,
        )
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 12.dp)).background(RiftPanel)) {
            if (active != null) ServerPanel(state, viewModel, onOpenChannel = onOpenChannel, onShowMembers = onShowMembers, modifier = Modifier.fillMaxSize())
            else Crossfade(page, animationSpec = tween(if (RiftPrefs.animations) 160 else 0), label = "home") { p ->
                when (p) {
                    HomePage.DMS -> DirectPanel(state, viewModel, onPage, onOpenChat, onOpenProfile)
                    HomePage.FRIENDS -> FriendsPage(state, viewModel, onBack = { onPage(HomePage.DMS) }, onOpenProfile = onOpenProfile)
                    HomePage.INVITES -> InvitesPage(state, viewModel, onBack = { onPage(HomePage.DMS) }, onOpenProfile = onOpenProfile)
                    HomePage.WORLDS -> WorldsPage(state, onBack = { onPage(HomePage.DMS) }, onOpenProfile = onOpenProfile)
                    HomePage.PRIME -> PrimePage(state, onBack = { onPage(HomePage.DMS) })
                    HomePage.DISCOVER -> DiscoverPage(state, viewModel, onOpen = { conv -> viewModel.openConversation(conv) })
                }
            }
        }
    }
}

@Composable
private fun ServerRail(
    state: RiftUiState,
    selectedServer: String?,
    homeSelected: Boolean,
    discoverSelected: Boolean,
    onHome: () -> Unit,
    onServer: (Conversation) -> Unit,
    onDiscover: () -> Unit,
    onAgent: () -> Unit,
    onJoin: () -> Unit,
    onCreate: () -> Unit,
    onCatalog: () -> Unit = {},
    onHosting: () -> Unit = {},
    onNews: () -> Unit,
    onSkins: () -> Unit = {},
) {
    val servers = state.conversations.filter { it.isServer }
    val social by Social.servers.collectAsState()
    val dmUnread = state.conversations.filter { it.isDirect || !it.isServer }.sumOf { it.unreadCount }
    Column(
        Modifier.width(68.dp).fillMaxHeight().background(RiftBg).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RailItem(selected = homeSelected, badge = dmUnread, onClick = onHome) {
            Box(Modifier.fillMaxSize().background(if (homeSelected) RiftRed else RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/home.svg", 22.dp, tint = Color.White, description = "Главная")
            }
        }
        // Непрочитанные ЛС и группы — отдельными иконками под «Главной», со счётчиком, как в Discord.
        state.conversations.filter { !it.isServer && it.unreadCount > 0 }
            .sortedByDescending { it.lastMessage?.createdAt ?: 0L }.take(6).forEach { conv ->
                val peer = conv.peer?.let { state.person(it.id) ?: it }
                RailItem(selected = false, badge = conv.unreadCount, onClick = { onServer(conv) }) {
                    if (peer != null) FaceAvatar(peer, 46.dp)
                    else ImageAvatar(resolveMessengerAssetUrl(conv.avatarUrl), conv.title ?: "Группа", 46.dp, shape = RoundedCornerShape(0.dp))
                }
            }
        HorizontalDivider(Modifier.width(30.dp).padding(vertical = 6.dp), color = RiftPanelRaised, thickness = 2.dp)
        servers.forEach { conv ->
            // Счётчик: упоминания, а если их нет — все непрочитанные.
            RailItem(selected = conv.id == selectedServer, badge = if (conv.mentionCount > 0) conv.mentionCount else conv.unreadCount, dot = conv.unreadCount > 0, onClick = { onServer(conv) }) {
                val url = resolveMessengerAssetUrl(conv.avatarUrl ?: social[conv.id]?.avatarUrl)
                if (url.isNotBlank()) AsyncImage(url, conv.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                    Text(conv.title.orEmpty().split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase().ifBlank { "#" },
                        color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Порядок как в rail.ts MC-Messenger: вход по приглашению, свой сервер, «Путешествие».
        RailItem(selected = false, onClick = onJoin) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("newchatV2/join-server.svg", 22.dp, tint = null, description = "Присоединиться к серверу")
            }
        }
        RailItem(selected = false, onClick = onCreate) {
            // Просто зелёный «+» по центру, без обводки и подложки-круга.
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
                    val w = size.width
                    val stroke = 2.6.dp.toPx()
                    drawLine(RiftOnline, androidx.compose.ui.geometry.Offset(w / 2, stroke), androidx.compose.ui.geometry.Offset(w / 2, w - stroke), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(RiftOnline, androidx.compose.ui.geometry.Offset(stroke, w / 2), androidx.compose.ui.geometry.Offset(w - stroke, w / 2), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        RailItem(selected = discoverSelected, onClick = onDiscover) {
            Box(Modifier.fillMaxSize().background(if (discoverSelected) RiftOnline else RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("newchatV2/explore-servers.svg", 22.dp, tint = if (discoverSelected) Color.White else RiftOnline, description = "Путешествие")
            }
        }
        HorizontalDivider(Modifier.width(30.dp).padding(vertical = 6.dp), color = RiftPanelRaised, thickness = 2.dp)
        RailItem(selected = false, onClick = onCatalog) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/modscatalog.svg", 22.dp, tint = RiftText, description = "Каталог модов")
            }
        }
        RailItem(selected = false, onClick = onHosting) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/hosting.svg", 22.dp, tint = RiftText, description = "Свои серверы")
            }
        }
        RailItem(selected = false, onClick = onSkins) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/skins.svg", 22.dp, tint = RiftText, description = "Скины")
            }
        }
        RailItem(selected = false, onClick = onNews) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/news.svg", 22.dp, tint = RiftText, description = "Новости")
            }
        }
        RailItem(selected = false, onClick = onAgent) {
            Box(Modifier.fillMaxSize().background(RiftPanelRaised), contentAlignment = Alignment.Center) {
                McIcon("tabs/ai.svg", 22.dp, tint = RiftText, description = "Pixi Agent")
            }
        }
    }
}

@Composable
private fun RailItem(selected: Boolean, badge: Int = 0, dot: Boolean = false, onClick: () -> Unit, content: @Composable () -> Unit) {
    val radius by animateDpAsState(if (selected) 14.dp else 24.dp, tween(if (RiftPrefs.animations) 160 else 0), label = "r")
    val pill by animateDpAsState(if (selected) 36.dp else if (dot) 8.dp else 0.dp, tween(if (RiftPrefs.animations) 160 else 0), label = "p")
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.align(Alignment.CenterStart).width(4.dp).height(pill).clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)).background(RiftText))
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(radius)).clickable { Sounds.tap(); onClick() }) { content() }
        if (badge > 0) Box(
            Modifier.align(Alignment.BottomEnd).padding(end = 8.dp).border(3.dp, RiftBg, CircleShape).clip(CircleShape).background(RiftDnd)
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) { Text(if (badge > 99) "99+" else badge.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun DirectPanel(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onPage: (HomePage) -> Unit,
    onOpenChat: (Conversation) -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var menuUser by remember { mutableStateOf<MessengerUser?>(null) }
    val dms = state.conversations.filter { !it.isServer }
        .filter { query.isBlank() || (it.peer?.shownName ?: it.title.orEmpty()).contains(query, true) }
        .sortedByDescending { it.lastMessage?.createdAt ?: 0L }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item { RiftSearchBox(query, { query = it }, "Найти или начать беседу", Modifier.padding(10.dp)) }
        item {
            NavEntry("newchatV2/friend.svg", "Друзья", state.incomingRequests.size) { onPage(HomePage.FRIENDS) }
            NavEntry("newchatV2/invites.svg", "Приглашения", 0) { onPage(HomePage.INVITES) }
            NavEntry("newchatV2/worlds.svg", "Миры по сети", state.friends.count { it.activity?.hosting == true || it.activity?.worldShare == true }) { onPage(HomePage.WORLDS) }
            NavEntry("badges/uclient/prime_subscribtion.svg", "Prime", 0, tint = null) { onPage(HomePage.PRIME) }
            SectionLabel("ЛИЧНЫЕ СООБЩЕНИЯ", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
        }
        if (state.loading && dms.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = RiftRed, strokeWidth = 2.dp) } }
        if (!state.loading && dms.isEmpty()) item { EmptyState("Личных сообщений пока нет", "Откройте «Друзья», чтобы начать беседу.") }
        items(dms, key = { it.id }) { conv ->
            val peer = conv.peer?.let { state.person(it.id) ?: it }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(RoundedCornerShape(8.dp))
                    .pressable(onClick = { onOpenChat(conv) }, onLongClick = { menuUser = peer })
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (peer != null) FaceAvatar(peer, 36.dp, showStatus = true)
                else ImageAvatar(resolveMessengerAssetUrl(conv.avatarUrl), conv.title ?: "Группа", 36.dp, shape = CircleShape)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    NameLine(peer, peer?.shownName ?: conv.title ?: "Группа", color = if (conv.unreadCount > 0) RiftText else RiftText.copy(alpha = 0.9f), fontSize = 14.sp)
                    val sub = peer?.statusText?.takeIf { it.isNotBlank() } ?: peer?.let { presenceLabel(it) } ?: "${conv.members.size} участников"
                    Text(sub, color = RiftText.copy(alpha = 0.62f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TightStatus)
                }
                if (conv.unreadCount > 0) Box(Modifier.clip(CircleShape).background(RiftDnd).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text(conv.unreadCount.coerceAtMost(99).toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    menuUser?.let { u -> MemberActions(u, state, viewModel, onOpenProfile) { menuUser = null } }
}

@Composable
private fun NavEntry(icon: String, label: String, count: Int, tint: Color? = RiftMuted, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        McIcon(icon, 20.dp, tint = tint)
        Spacer(Modifier.width(12.dp))
        Text(label, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (count > 0) Box(Modifier.clip(CircleShape).background(RiftDnd).padding(horizontal = 6.dp, vertical = 1.dp)) {
            Text(count.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun PageHeader(title: String, onBack: (() -> Unit)?, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
        else Spacer(Modifier.width(12.dp))
        Text(title, color = RiftText, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
        trailing()
    }
}

@Composable
private fun FriendsPage(state: RiftUiState, viewModel: RiftViewModel, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var add by remember { mutableStateOf("") }
    var menuUser by remember { mutableStateOf<MessengerUser?>(null) }
    val friends = state.friends.map { state.person(it.id) ?: it }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Друзья", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("В сети", "Все", "Ожидание", "Добавить").forEachIndexed { i, label ->
                val n = if (i == 2) state.incomingRequests.size else 0
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent).clickable { tab = i }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(if (n > 0) "$label · $n" else label, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        when (tab) {
            3 -> Column(Modifier.padding(12.dp)) {
                Text("Добавить в друзья", color = RiftText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Введите ник игрока MC-Messenger.", color = RiftMuted, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                RiftSearchBox(add, { add = it }, "Ник игрока")
                Spacer(Modifier.height(10.dp))
                PillButton("Отправить заявку", primary = true, enabled = add.isNotBlank() && !state.busy, modifier = Modifier.fillMaxWidth()) { viewModel.sendFriendRequest(add.trim()); add = "" }
            }
            2 -> LazyColumn(Modifier.fillMaxSize()) {
                if (state.incomingRequests.isEmpty() && state.outgoingRequests.isEmpty()) item { EmptyState("Нет заявок") }
                if (state.incomingRequests.isNotEmpty()) item { SectionLabel("ВХОДЯЩИЕ — ${state.incomingRequests.size}", Modifier.padding(start = 16.dp, top = 8.dp)) }
                items(state.incomingRequests, key = { "in" + it.id }) { u ->
                    RequestRow(u, onProfile = { u.id?.let(onOpenProfile) }) {
                        PillButton("Принять", primary = true) { u.id?.let(viewModel::acceptFriendRequest) }
                        Spacer(Modifier.width(6.dp))
                        PillButton("Отклонить") { u.id?.let(viewModel::declineFriendRequest) }
                    }
                }
                if (state.outgoingRequests.isNotEmpty()) item { SectionLabel("ИСХОДЯЩИЕ — ${state.outgoingRequests.size}", Modifier.padding(start = 16.dp, top = 8.dp)) }
                items(state.outgoingRequests, key = { "out" + it.id }) { u ->
                    RequestRow(u, onProfile = { u.id?.let(onOpenProfile) }) { PillButton("Отменить") { u.id?.let(viewModel::declineFriendRequest) } }
                }
            }
            else -> {
                val list = if (tab == 0) friends.filter { it.isOnline } else friends
                LazyColumn(Modifier.fillMaxSize()) {
                    item { SectionLabel((if (tab == 0) "В СЕТИ" else "ВСЕ ДРУЗЬЯ") + " — ${list.size}", Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp)) }
                    if (list.isEmpty()) item { EmptyState(if (tab == 0) "Никого нет в сети" else "Друзей пока нет") }
                    items(list.sortedBy { it.shownName.lowercase() }, key = { it.id ?: it.shownName }) { u ->
                        MemberRow(u, null, onClick = { viewModel.openDirectMessage(u) }, onLongClick = { menuUser = u })
                    }
                }
            }
        }
    }
    menuUser?.let { u -> MemberActions(u, state, viewModel, onOpenProfile) { menuUser = null } }
}

@Composable
private fun RequestRow(u: MessengerUser, onProfile: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FaceAvatar(u, 36.dp, showStatus = true, modifier = Modifier.clickable(onClick = onProfile))
        Spacer(Modifier.width(10.dp))
        NameLine(u, u.shownName, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
private fun InvitesPage(state: RiftUiState, viewModel: RiftViewModel, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("Приглашения", onBack)
        Column(Modifier.padding(12.dp)) {
            Text("Присоединиться к серверу", color = RiftText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Вставьте ссылку-приглашение или код.", color = RiftMuted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            RiftSearchBox(code, { code = it }, "https://uprojects.site/client/invite/…")
            Spacer(Modifier.height(10.dp))
            PillButton("Присоединиться", primary = true, enabled = code.isNotBlank() && !state.busy, modifier = Modifier.fillMaxWidth()) { viewModel.joinInvite(code.trim()); code = "" }
        }
        if (state.incomingRequests.isNotEmpty()) {
            SectionLabel("ЗАЯВКИ В ДРУЗЬЯ — ${state.incomingRequests.size}", Modifier.padding(start = 16.dp, top = 10.dp))
            state.incomingRequests.forEach { u ->
                RequestRow(u, onProfile = { u.id?.let(onOpenProfile) }) {
                    PillButton("Принять", primary = true) { u.id?.let(viewModel::acceptFriendRequest) }
                }
            }
        }
    }
}

@Composable
private fun WorldsPage(state: RiftUiState, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    val hosts = state.friends.map { state.person(it.id) ?: it }.filter { it.activity?.hosting == true || it.activity?.worldShare == true || !it.activity?.server.isNullOrBlank() }
    // Свои работающие серверы: адрес для захода виден здесь же, как в ПК-клиенте.
    val hostingManager = app.rift.messenger.hosting.HostingManager.get(androidx.compose.ui.platform.LocalContext.current)
    val hostedServers by hostingManager.servers.collectAsState()
    val hostedRuntimes by hostingManager.runtimes.collectAsState()
    val mine = hostedServers.map { it to hostedRuntimes[it.id] }.filter { (_, rt) -> rt?.status == app.rift.messenger.hosting.RunStatus.RUNNING }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Миры по сети", onBack)
        if (mine.isNotEmpty()) {
            mine.forEach { (server, rt) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelSoft)
                    .border(1.dp, RiftOnline.copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(RiftOnline)); Spacer(Modifier.width(6.dp))
                        Text("Мой сервер · ${server.name}", color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(4.dp))
                    val address = rt?.addressText.orEmpty().ifBlank { "${server.publicHost}:${server.publicPort}" }
                    Text(address.ifBlank { "Адрес выдаётся при запуске" }, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("${server.software} ${server.gameVersion} · порт ${server.port}", color = RiftMuted, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if (hosts.isEmpty() && mine.isEmpty()) EmptyState("Сейчас никто из друзей не открыл мир", "Когда друг откроет мир по сети в MC-Messenger, он появится здесь.")
        LazyColumn {
            items(hosts, key = { it.id ?: it.shownName }) { u ->
                val a = u.activity
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelSoft)
                    .clickable { u.id?.let(onOpenProfile) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FaceAvatar(u, 40.dp, showStatus = true)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        NameLine(u, u.shownName)
                        Text(listOfNotNull(a?.server ?: if (a?.hosting == true) "Мир по сети" else null, a?.build, a?.version, a?.loader).joinToString(" · "), color = RiftMuted, fontSize = 12.sp, maxLines = 2)
                    }
                    McIcon("icons/gamepad.svg", 20.dp, tint = RiftOnline)
                }
            }
        }
    }
}

@Composable
private fun PrimePage(state: RiftUiState, onBack: () -> Unit) {
    val users by Social.users.collectAsState()
    val active = users[state.me?.id]?.hasPrime == true || !state.me?.subscription.isNullOrBlank()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        PageHeader("Prime", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanelSoft).padding(12.dp)) {
            AsyncImage(mcAsset("prime/prime-sub.jpg"), null, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Подписка Undefined Client", color = RiftMuted, fontSize = 11.sp)
                Text("Prime", color = RiftText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Обложка профиля, значок подписчика и два буста любимого сервера. Новые возможности появятся позже.", color = RiftText, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text("Подписку сейчас нельзя купить. Можно попросить администрацию предоставить Prime для теста.", color = Color(0xFFF0B232), fontSize = 12.sp)
                if (active) { Spacer(Modifier.height(4.dp)); Text("Prime уже активен на этом аккаунте.", color = RiftText, fontSize = 12.sp) }
            }
        }
        SectionLabel("ЧТО НОВОГО", Modifier.padding(start = 14.dp, top = 14.dp, bottom = 6.dp))
        listOf(
            Triple("Свой профиль", "Обложка карточки и оформление профиля.", "prime/custom-profiles.jpg"),
            Triple("Теги серверов", "Короткий тег рядом с именем в чатах и списках.", "prime/server-tags.jpg"),
            Triple("Трансляции", "Без Prime показ экрана до 720p и 30 кадров в секунду. С Prime — высокое качество.", "prime/streams-prime.jpg"),
        ).forEach { (title, text, image) ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanelSoft)) {
                AsyncImage(mcAsset(image), null, Modifier.fillMaxWidth().height(130.dp), contentScale = ContentScale.Crop)
                Column(Modifier.padding(12.dp)) {
                    Text(title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(text, color = RiftMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DiscoverPage(state: RiftUiState, viewModel: RiftViewModel, onOpen: (Conversation) -> Unit) {
    var query by remember { mutableStateOf("") }
    val list by produceState<List<ServerSocial>?>(null) { value = runCatching { Social.discover() }.getOrDefault(emptyList()) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("Найдите сообщество себе по душе", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Публичные серверы MC-Messenger", color = RiftMuted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            RiftSearchBox(query, { query = it }, "Поиск серверов")
        }
        val shown = list.orEmpty().filter { query.isBlank() || it.name.orEmpty().contains(query, true) || it.description.orEmpty().contains(query, true) }
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), color = RiftRed, strokeWidth = 2.dp) }
            shown.isEmpty() -> EmptyState("Ничего не найдено")
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(shown, key = { it.id }) { s ->
                val joined = state.conversations.firstOrNull { it.id == s.id }
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanelSoft)
                    .clickable { if (joined != null) onOpen(joined) else viewModel.joinPublicServer(s.id) }) {
                    Box(Modifier.fillMaxWidth().height(96.dp).background(RiftPanelRaised)) {
                        s.bannerUrl?.let { AsyncImage(resolveMessengerAssetUrl(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        Box(Modifier.offset(y = (-22).dp).size(48.dp).clip(RoundedCornerShape(14.dp)).background(RiftPanelSoft).padding(3.dp)) {
                            ImageAvatar(resolveMessengerAssetUrl(s.avatarUrl), s.name ?: "", 42.dp)
                        }
                        Row(Modifier.offset(y = (-14).dp), verticalAlignment = Alignment.CenterVertically) {
                            if (s.badges.isNotEmpty()) { VerifiedMark(15.dp, channel = true); Spacer(Modifier.width(5.dp)) }
                            Text(s.name ?: "Сервер", color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        if (!s.description.isNullOrBlank()) Text(s.description, color = RiftMuted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(y = (-10).dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(RiftOnline)); Spacer(Modifier.width(5.dp))
                            Text("${s.membersOnline} в сети", color = RiftMuted, fontSize = 12.sp)
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.size(8.dp).clip(CircleShape).background(RiftFaint)); Spacer(Modifier.width(5.dp))
                            Text("${s.membersTotal} участников", color = RiftMuted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text(if (joined != null) "Открыть" else "Вступить", color = RiftRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** Нижняя плашка текущего пользователя: лицо, ник, статус. */
@Composable
internal fun UserBar(state: RiftUiState, viewModel: RiftViewModel, onOpenProfile: (String) -> Unit, onSettings: () -> Unit) {
    val me = state.me ?: return
    var menu by remember { mutableStateOf(false) }
    val inVoice = state.voice.phase != "idle"
    val invisible = me.presenceStatus == "offline"
    Row(Modifier.fillMaxWidth().background(RiftBg).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).pressable(onClick = { menu = true }, onLongClick = { me.id?.let(onOpenProfile) }).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FaceAvatar(me, 34.dp, showStatus = true)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(me.shownName, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TightName)
                Spacer(Modifier.height(1.dp))
                Text(if (invisible) "Невидимый" else presenceLabel(me), color = RiftText.copy(alpha = 0.62f), fontSize = 12.sp, maxLines = 1, style = TightStatus)
            }
        }
        // Работают всегда: в звонке сразу, вне звонка — применятся при входе в голосовой.
        val micOff = state.voice.muted || state.voice.deafened
        IconButton(onClick = { Sounds.tap(); viewModel.toggleVoiceMute() }, modifier = Modifier.size(36.dp)) {
            McIcon(if (micOff) "icons/chats/voiceBar/mic_muted.svg" else "icons/chats/voiceBar/mic.svg", 18.dp,
                tint = if (micOff) RiftDnd else if (inVoice) RiftText else RiftMuted, description = if (micOff) "Включить микрофон" else "Выключить микрофон")
        }
        IconButton(onClick = { Sounds.tap(); viewModel.toggleVoiceDeafen() }, modifier = Modifier.size(36.dp)) {
            McIcon(if (state.voice.deafened) "icons/chats/voiceBar/sound_muted.svg" else "icons/chats/voiceBar/sound.svg", 18.dp,
                tint = if (state.voice.deafened) RiftDnd else if (inVoice) RiftText else RiftMuted, description = if (state.voice.deafened) "Включить звук" else "Заглушить звук")
        }
        IconButton(onClick = onSettings, modifier = Modifier.size(36.dp)) {
            McIcon("icons/chats/groupControls/settings.svg", 18.dp, tint = RiftMuted, description = "Настройки")
        }
    }
    if (menu) StatusSheet(me, onProfile = { menu = false; me.id?.let(onOpenProfile) }, onPick = { menu = false; viewModel.setPresence(it) }, onDismiss = { menu = false })
}

/** Выбор статуса как в MC-Messenger: В сети, Спит, Не беспокоить, Невидимый. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusSheet(me: MessengerUser, onProfile: () -> Unit, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, dragHandle = null, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onProfile).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceAvatar(me, 40.dp, showStatus = true)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(me.shownName, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Открыть профиль", color = RiftMuted, fontSize = 12.sp)
                }
            }
            HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 4.dp))
            val current = me.presenceStatus ?: "online"
            listOf(
                Triple("online", "В сети", null as String?) to RiftOnline,
                Triple("busy", "Спит", null) to RiftIdle,
                Triple("dnd", "Не беспокоить", "Уведомления не приходят") to RiftDnd,
                Triple("offline", "Невидимый", "Для всех вы не в сети") to RiftFaint,
            ).forEach { (item, color) ->
                Row(Modifier.fillMaxWidth().clickable { onPick(item.first) }.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.second, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        item.third?.let { Text(it, color = RiftMuted, fontSize = 12.sp) }
                    }
                    if (current == item.first) Text("✓", color = RiftText, fontSize = 14.sp)
                }
            }
        }
    }
}

