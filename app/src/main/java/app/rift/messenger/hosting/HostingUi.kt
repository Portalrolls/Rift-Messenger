package app.rift.messenger.hosting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import app.rift.messenger.*
import java.io.File

/*
 * «Свои серверы» на телефоне — полный порт UI ПК-клиента (src/renderer/hostedServers.ts):
 * список серверов, страница с шапкой (значок, статус, адрес, питание/перезапуск) и вкладки
 * Дашборд / Консоль / Игроки / Плагины / Файлы / Настройки. Стиль — панели MC-Messenger.
 */

private val statusText = mapOf(
    RunStatus.STOPPED to "Остановлен",
    RunStatus.INSTALLING to "Установка ядра",
    RunStatus.STARTING to "Запуск",
    RunStatus.RUNNING to "Работает",
    RunStatus.STOPPING to "Остановка",
    RunStatus.ERROR to "Ошибка"
)

private fun statusColor(status: RunStatus): Color = when (status) {
    RunStatus.RUNNING -> RiftOnline
    RunStatus.STARTING, RunStatus.INSTALLING, RunStatus.STOPPING -> RiftIdle
    RunStatus.ERROR -> RiftDnd
    RunStatus.STOPPED -> RiftFaint
}

@Composable
internal fun HostingScreen(onBack: () -> Unit, onOpenCatalog: (String) -> Unit) {
    val manager = HostingManager.get(LocalContext.current)
    val servers by manager.servers.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }

    fun close() {
        openId = null
        manager.reload()
    }
    BackHandler(enabled = openId != null) { close() }

    val openServer = servers.firstOrNull { it.id == openId }
    if (openServer != null) {
        ServerPage(manager, openServer, onBack = { close() }, onOpenCatalog = onOpenCatalog)
        return
    }

    Column(Modifier.fillMaxSize().background(RiftBg)) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = onBack) { app.rift.messenger.McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            app.rift.messenger.McIcon("tabs/hosting.svg", 18.dp, tint = RiftText)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Свои серверы", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Minecraft-сервер прямо на этом устройстве", color = RiftMuted, fontSize = 11.sp)
            }
            app.rift.messenger.PillButton("Создать", primary = true) { creating = true }
        }
        HorizontalDivider(color = RiftBorder)

        if (servers.isEmpty()) {
            EmptyState(
                "Серверов пока нет",
                "Создайте сервер, выберите ядро и версию — друзья смогут зайти по адресу вида nick.uprojects.site.",
                Modifier.padding(top = 60.dp)
            )
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(servers, key = { it.id }) { server ->
                    val runtime = manager.runtime(server.id)
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel)
                        .border(1.dp, RiftBorder, RoundedCornerShape(12.dp))
                        .clickable { app.rift.messenger.Sounds.tap(); openId = server.id }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        ServerIcon(server, 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(server.name, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${server.software} · ${server.gameVersion} · порт ${server.port}",
                                color = RiftMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            StatusChip(runtime.status)
                            if (runtime.addressText.isNotBlank()) Text(runtime.addressText, color = RiftMuted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    if (creating) CreateServerDialog(onCreate = { name, software, version ->
        creating = false
        val fresh = manager.create(name, software, version)
        openId = fresh.id
    }, onDismiss = { creating = false })
}

@Composable
private fun StatusChip(status: RunStatus) {
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(statusColor(status).copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor(status)))
        Spacer(Modifier.width(5.dp))
        Text(statusText[status].orEmpty(), color = statusColor(status), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ServerIcon(server: HostedServer, size: androidx.compose.ui.unit.Dp) {
    val icon = File(HostingStore.serverDir(server.id), "server-icon.png")
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised), contentAlignment = Alignment.Center) {
        if (icon.isFile) AsyncImage(android.net.Uri.fromFile(icon), server.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(server.name.firstOrNull()?.uppercase() ?: "S", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CreateServerDialog(onCreate: (String, String, String) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("Мой сервер") }
    var software by remember { mutableStateOf("paper") }
    var version by remember { mutableStateOf("") }
    var versions by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(software) {
        loading = true
        versions = ServerSources.versions(software)
        version = versions.firstOrNull().orEmpty()
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = RiftPanel,
        title = { Text("Создать сервер", color = RiftText, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                app.rift.messenger.FormField(name, { name = it.take(48) }, placeholder = "Название сервера")
                Text("Ядро", color = RiftMuted, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CORE_IDS.take(12).forEach { core ->
                        val on = software == core
                        Text(core.replaceFirstChar { it.uppercase() }, color = if (on) Color.White else RiftText, fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftRed else RiftPanelRaised)
                                .clickable { app.rift.messenger.Sounds.tap(); software = core }.padding(horizontal = 9.dp, vertical = 6.dp))
                    }
                }
                Text("Версия", color = RiftMuted, fontSize = 12.sp)
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = RiftRed, strokeWidth = 2.dp)
                else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    versions.take(24).forEach { v ->
                        val on = version == v
                        Text(v, color = if (on) Color.White else RiftText, fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftRed else RiftPanelRaised)
                                .clickable { version = v }.padding(horizontal = 9.dp, vertical = 6.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = version.isNotBlank(), onClick = { app.rift.messenger.Sounds.tap(); onCreate(name, software, version) }) {
                Text("Создать", color = if (version.isNotBlank()) RiftRed else RiftFaint)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = RiftMuted) } }
    )
}

/** Страница сервера: шапка + вкладки, как detailShell() в ПК-клиенте. */
@Composable
private fun ServerPage(manager: HostingManager, server: HostedServer, onBack: () -> Unit, onOpenCatalog: (String) -> Unit) {
    val servers by manager.servers.collectAsState()
    val fresh = servers.firstOrNull { it.id == server.id } ?: server
    val runtimeState by manager.runtimes.collectAsState()
    val rt = runtimeState[fresh.id] ?: HostedRuntime()
    var tab by remember { mutableStateOf("dashboard") }
    val tabs = listOf(
        "dashboard" to "Дашборд", "console" to "Консоль", "players" to "Игроки",
        "plugins" to "Плагины", "files" to "Файлы", "settings" to "Настройки"
    )
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Column(Modifier.fillMaxSize().background(RiftBg)) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = onBack) { app.rift.messenger.McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            ServerIcon(fresh, 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(fresh.name, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${fresh.software} · ${fresh.gameVersion}", color = RiftMuted, fontSize = 12.sp, maxLines = 1)
            }
            // Перезапуск и питание, как в шапке ПК-клиента.
            androidx.compose.material3.IconButton(onClick = { app.rift.messenger.Sounds.tap(); manager.restart(fresh.id) }) {
                app.rift.messenger.McIcon("selfHosted/restart.svg", 18.dp, tint = RiftText, description = "Перезапустить")
            }
            androidx.compose.material3.IconButton(onClick = {
                app.rift.messenger.Sounds.tap()
                if (rt.status == RunStatus.RUNNING || rt.status == RunStatus.STARTING) manager.stop(fresh.id) else manager.start(fresh.id)
            }) {
                app.rift.messenger.McIcon("newStream/StreamStop.svg", 16.dp,
                    tint = if (rt.status == RunStatus.RUNNING) RiftDnd else RiftOnline,
                    description = if (rt.status == RunStatus.RUNNING) "Остановить" else "Запустить")
            }
        }
        HorizontalDivider(color = RiftBorder)

        // Шапка-карточка: статус и адрес для захода.
        Column(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel)
            .border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(rt.status)
                Spacer(Modifier.weight(1f))
                if (rt.cpuPercent > 0 || rt.ramUsedMb > 0) {
                    Text("CPU ${rt.cpuPercent}% · RAM ${rt.ramUsedMb} МБ", color = RiftMuted, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            val address = rt.addressText.ifBlank { if (fresh.publicHost.isNotBlank()) "${fresh.publicHost}:${fresh.publicPort}" else "" }
            if (address.isNotBlank()) {
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanelSoft).clickable {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(address))
                    app.rift.messenger.Sounds.tap()
                }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(address, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Нажмите, чтобы скопировать", color = RiftMuted, fontSize = 11.sp)
                }
            } else {
                Text(if (rt.relayError.isNotBlank()) rt.relayError else "Адрес появится при запуске сервера", color = RiftMuted, fontSize = 12.sp)
            }
            if (rt.error.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(rt.error, color = RiftDnd, fontSize = 12.sp)
            }
        }

        // Вкладки
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            tabs.forEach { (key, label) ->
                val on = tab == key
                Text(label, color = if (on) Color.White else RiftMuted, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftRed else RiftPanelSoft)
                        .clickable { app.rift.messenger.Sounds.tap(); tab = key }.padding(horizontal = 11.dp, vertical = 7.dp))
            }
        }
        HorizontalDivider(color = RiftBorder)

        Box(Modifier.weight(1f)) {
            when (tab) {
                "console" -> ConsoleTab(manager, fresh)
                "players" -> PlayersTab(manager, fresh)
                "plugins" -> AddonsTab(manager, fresh, onOpenCatalog)
                "files" -> FilesTab(manager, fresh)
                "settings" -> SettingsTab(manager, fresh, onDeleted = { onBack() })
                else -> DashboardTab(manager, fresh, rt)
            }
        }
    }
}

// ===== Дашборд =====

@Composable
private fun DashboardTab(manager: HostingManager, server: HostedServer, rt: HostedRuntime) {
    val device = remember { manager.deviceStats() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("Устройство") {
            InfoRow("Свободно RAM", "${device.freeRamMb} из ${device.totalRamMb} МБ")
            InfoRow("Ядра CPU", device.cpuCount.toString())
            InfoRow("Архитектура", device.abi)
            InfoRow("Сервер потребляет", "CPU ${rt.cpuPercent}% · RAM ${rt.ramUsedMb} МБ")
        }
        InfoCard("Сервер") {
            InfoRow("Ядро", "${server.software} ${server.gameVersion}")
            InfoRow("Порт", server.port.toString())
            InfoRow("Игроков", "до ${server.maxPlayers}")
            InfoRow("Режим", server.gamemode + (if (server.hardcore) " · hardcore" else "") + " · " + server.difficulty)
            InfoRow("EULA", if (server.eulaAccepted) "принята" else "не принята")
            InfoRow("Публичный адрес", if (server.publicHost.isNotBlank()) "${server.publicHost}:${server.publicPort}" else "— выдаётся при запуске")
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = RiftMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

// ===== Консоль =====

@Composable
private fun ConsoleTab(manager: HostingManager, server: HostedServer) {
    val logs by manager.logs.collectAsState()
    val rows = logs[server.id].orEmpty()
    val listState = rememberLazyListState()
    var command by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty()) listState.animateScrollToItem(rows.size - 1)
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (rows.isEmpty()) item { Text("Консоль пуста — запустите сервер.", color = RiftMuted, fontSize = 13.sp) }
            items(rows.size) { i ->
                val line = rows[i]
                Text(line, color = if (line.startsWith(">")) RiftIdle else RiftText, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        HorizontalDivider(color = RiftBorder)
        Row(Modifier.fillMaxWidth().background(RiftPanel).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = command, onValueChange = { command = it },
                textStyle = TextStyle(color = RiftText, fontSize = 14.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(RiftRed),
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(RiftBg).padding(horizontal = 10.dp, vertical = 10.dp),
                decorationBox = { inner -> Box { if (command.isEmpty()) Text("Команда, например say Привет", color = RiftFaint, fontSize = 14.sp); inner() } }
            )
            Spacer(Modifier.width(8.dp))
            val running = manager.runtime(server.id).status == RunStatus.RUNNING
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (command.isNotBlank() && running) RiftRed else RiftPanelRaised)
                .clickable(enabled = command.isNotBlank() && running) {
                    manager.sendCommand(server.id, command)
                    command = ""
                }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                app.rift.messenger.McIcon("messenger/send.svg", 16.dp, tint = if (command.isNotBlank() && running) Color.White else RiftFaint)
            }
        }
    }
}

// ===== Игроки =====

@Composable
private fun PlayersTab(manager: HostingManager, server: HostedServer) {
    val players by manager.players.collectAsState()
    val rows = players[server.id].orEmpty()
    var menuFor by remember { mutableStateOf<HostedPlayer?>(null) }
    val running = manager.runtime(server.id).status == RunStatus.RUNNING

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (running) "Онлайн по логу сервера; баны и OPS — по файлам сервера." else "Запустите сервер, чтобы видеть игроков.",
            color = RiftMuted, fontSize = 12.sp)
        if (rows.isEmpty()) EmptyState("Игроков пока нет", "Друзья появятся здесь, как только зайдут на сервер.")
        rows.forEach { player ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel)
                .border(1.dp, if (player.online) RiftOnline.copy(alpha = 0.4f) else RiftBorder, RoundedCornerShape(10.dp))
                .clickable { app.rift.messenger.Sounds.tap(); menuFor = player }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                // Голова игрока по нику — mc-heads.net, как в списке ПК-клиента.
                AsyncImage("https://mc-heads.net/avatar/${java.net.URLEncoder.encode(player.name, "UTF-8")}/32",
                    player.name, Modifier.size(34.dp).clip(RoundedCornerShape(7.dp)).background(RiftPanelRaised),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(player.name, color = if (player.online) RiftText else RiftMuted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(
                        if (player.online) "в сети" else "не в сети",
                        if (player.op) "оператор" else null,
                        if (player.banned) "забанен" else null,
                        if (player.whitelisted && server.whiteList) "в whitelist" else null
                    ).joinToString(" · "), color = RiftMuted, fontSize = 11.sp)
                }
                if (player.online) Box(Modifier.size(8.dp).clip(CircleShape).background(RiftOnline))
            }
        }
    }

    menuFor?.let { player ->
        app.rift.messenger.ActionSheet(
            title = player.name,
            onDismiss = { menuFor = null },
            actions = buildList {
                add(app.rift.messenger.SheetAction(if (player.op) "Снять оператора (deop)" else "Выдать оператора (op)", null) {
                    manager.sendCommand(server.id, (if (player.op) "deop " else "op ") + player.name)
                })
                add(app.rift.messenger.SheetAction("Кикнуть (kick)", null) { manager.sendCommand(server.id, "kick " + player.name) })
                if (!player.banned) add(app.rift.messenger.SheetAction("Забанить (ban)", null, danger = true) {
                    manager.sendCommand(server.id, "ban " + player.name)
                })
                else add(app.rift.messenger.SheetAction("Разбанить (pardon)", null) { manager.sendCommand(server.id, "pardon " + player.name) })
                add(app.rift.messenger.SheetAction(if (player.whitelisted) "Убрать из whitelist" else "Добавить в whitelist", null) {
                    manager.whitelistCommand(server, player, !player.whitelisted)
                })
            }
        )
    }
}

// ===== Плагины и моды =====

@Composable
private fun AddonsTab(manager: HostingManager, server: HostedServer, onOpenCatalog: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    val rows = remember(refresh) { manager.listAddons(server) }
    var installing by remember { mutableStateOf(false) }
    val pickPlugin = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { scope.launch { manager.importAddon(server, "plugin", it) }; refresh++ } }
    val pickMod = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { scope.launch { manager.importAddon(server, "mod", it) }; refresh++ } }
    val context = LocalContext.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Плагины и моды", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            app.rift.messenger.PillButton("Из каталога", primary = true) {
                CatalogBridge.install = { url, filename ->
                    scope.launch {
                        installing = true
                        manager.installAddon(server, if (supportsMods(server.software) && !supportsPlugins(server.software)) "mod" else "plugin", url, filename)
                        installing = false
                        refresh++
                    }
                }
                onOpenCatalog(if (supportsMods(server.software) && !supportsPlugins(server.software)) "mod" else "plugin")
            }
            Spacer(Modifier.width(6.dp))
            app.rift.messenger.PillButton("Файл") {
                if (supportsMods(server.software) && !supportsPlugins(server.software)) pickMod.launch(arrayOf("*/*")) else pickPlugin.launch(arrayOf("*/*"))
            }
        }
        Text("Установленный файл кладётся в папку ${if (supportsPlugins(server.software)) "plugins" else "mods"}; перезапустите сервер, чтобы он подхватился.",
            color = RiftMuted, fontSize = 12.sp)
        if (rows.isEmpty()) EmptyState("Пока пусто", "Установите плагины из каталога или файлом с устройства.")
        rows.forEach { addon ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(10.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(addon.name, color = if (addon.enabled) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${if (addon.kind == "mod") "мод" else "плагин"} · ${addon.size / 1024} КБ", color = RiftMuted, fontSize = 11.sp)
                }
                Switch(checked = addon.enabled, onCheckedChange = {
                    if (manager.toggleAddon(server, addon.file, it)) refresh++
                }, colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White, checkedTrackColor = RiftRed,
                    uncheckedThumbColor = RiftMuted, uncheckedTrackColor = RiftPanelRaised, uncheckedBorderColor = RiftBorder
                ))
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.IconButton(onClick = { manager.removeAddon(server, addon.file); refresh++ }, modifier = Modifier.size(34.dp)) {
                    app.rift.messenger.McIcon("newchatV2/delete.svg", 16.dp, tint = RiftDnd, description = "Удалить")
                }
            }
        }
    }
    if (installing) CircularProgressIndicator(Modifier.size(20.dp), color = RiftRed, strokeWidth = 2.dp)
}

// ===== Файлы =====

@Composable
private fun FilesTab(manager: HostingManager, server: HostedServer) {
    var rel by remember(server.id) { mutableStateOf("") }
    var viewFile by remember(server.id) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val rows = remember(rel, refresh) { manager.listFiles(server, rel).getOrDefault(emptyList()) }
    val importScope = rememberCoroutineScope()
    val importDir = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { u -> importScope.launch { manager.importFile(server, rel, u) } }; refresh++ }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(rel.ifBlank { "/" }, color = RiftMuted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            app.rift.messenger.PillButton("Загрузить файл") { importDir.launch(arrayOf("*/*")) }
        }
        HorizontalDivider(color = RiftBorder)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 6.dp)) {
            if (rel.isNotBlank()) item(key = "up") {
                FileRow(name = "..", subtitle = "Наверх", dir = true, onClick = {
                    val parent = rel.trim('/')
                    rel = if (parent.contains('/')) parent.substringBeforeLast('/') else ""
                })
            }
            items(rows, key = { it.name }) { entry ->
                FileRow(name = entry.name,
                    subtitle = if (entry.dir) "папка" else app.rift.messenger.humanSize(entry.size),
                    dir = entry.dir,
                    onClick = {
                        if (entry.dir) rel = (rel.trim('/') + "/" + entry.name).trim('/')
                        else viewFile = (rel.trim('/') + "/" + entry.name).trim('/')
                    },
                    onLongClick = {
                        manager.deleteFile(server, (rel.trim('/') + "/" + entry.name).trim('/'))
                        refresh++
                    })
            }
        }
    }

    viewFile?.let { fileRel ->
        TextEditorDialog(
            title = fileRel.substringAfterLast('/'),
            initial = manager.readFile(server, fileRel).getOrElse { "«Не удалось открыть: ${it.message}»" },
            onSave = { text -> manager.writeFile(server, fileRel, text) },
            onDismiss = { viewFile = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(name: String, subtitle: String, dir: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(RoundedCornerShape(8.dp))
        .combinedLongClick(onClick, onLongClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        app.rift.messenger.McIcon(if (dir) "selfHostedPage/filesIcons/folder.svg" else "selfHostedPage/filesIcons/file.svg", 18.dp, tint = if (dir) RiftIdle else RiftMuted)
        Spacer(Modifier.width(10.dp))
        Text(name, color = RiftText, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = RiftMuted, fontSize = 11.sp)
    }
}

@Composable
private fun Modifier.combinedLongClick(onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier =
    if (onLongClick != null) this.combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple(),
        onClick = onClick,
        onLongClick = onLongClick
    ) else this.clickable(onClick = onClick)

@Composable
private fun TextEditorDialog(title: String, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial)) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = RiftPanel,
        title = { Text(title, color = RiftText, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            BasicTextField(
                value = text, onValueChange = { text = it },
                textStyle = TextStyle(color = RiftText, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(RiftRed),
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).height(300.dp).clip(RoundedCornerShape(8.dp))
                    .background(RiftBg).verticalScroll(rememberScrollState()).padding(10.dp)
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text.text); onDismiss() }) { Text("Сохранить", color = RiftRed) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = RiftMuted) } }
    )
}

// ===== Настройки =====

@Composable
private fun SettingsTab(manager: HostingManager, server: HostedServer, onDeleted: () -> Unit) {
    val context = LocalContext.current
    var draft by remember(server.id) { mutableStateOf(server) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var installing by remember { mutableStateOf(false) }
    var reinstall by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingCard("Основное") {
            SettingText("Название", draft.name) { draft = draft.copy(name = it) }
            SettingText("Девиз (motd)", draft.motd) { draft = draft.copy(motd = it) }
            SettingSelect("Ядро", CORE_IDS, draft.software) { draft = draft.copy(software = it) }
            SettingVersions(draft) { draft = draft.copy(gameVersion = it) }
            SettingNumber("Порт", draft.port, 1, 65535) { draft = draft.copy(port = it) }
            SettingNumber("Память, МБ", draft.memoryMb, 512, 16384) { draft = draft.copy(memoryMb = it) }
            SettingText("Аргументы JVM", draft.jvmArgs) { draft = draft.copy(jvmArgs = it) }
        }
        SettingCard("Игра") {
            SettingSelect("Режим", GAMEMODES, draft.gamemode) { draft = draft.copy(gamemode = it) }
            SettingSelect("Сложность", DIFFICULTIES, draft.difficulty) { draft = draft.copy(difficulty = it) }
            SettingText("Мир (папка)", draft.levelName) { draft = draft.copy(levelName = it) }
            SettingText("Сид", draft.levelSeed) { draft = draft.copy(levelSeed = it) }
            SettingNumber("Макс. игроков", draft.maxPlayers, 1, 1000) { draft = draft.copy(maxPlayers = it) }
            SettingNumber("Прорисовка", draft.viewDistance, 3, 32) { draft = draft.copy(viewDistance = it) }
            SettingNumber("Симуляция", draft.simulationDistance, 3, 32) { draft = draft.copy(simulationDistance = it) }
            SettingNumber("Защита спавна", draft.spawnProtection, 0, 64) { draft = draft.copy(spawnProtection = it) }
            SettingNumber("Таймаут игрока, мин", draft.playerIdleTimeout, 0, 1440) { draft = draft.copy(playerIdleTimeout = it) }
            SettingToggle("PvP", draft.pvp) { draft = draft.copy(pvp = it) }
            SettingToggle("Hardcore", draft.hardcore) { draft = draft.copy(hardcore = it) }
            SettingToggle("Нижний мир", draft.allowNether) { draft = draft.copy(allowNether = it) }
            SettingToggle("Структуры", draft.generateStructures) { draft = draft.copy(generateStructures = it) }
            SettingToggle("Монстры", draft.spawnMonsters) { draft = draft.copy(spawnMonsters = it) }
            SettingToggle("Животные", draft.spawnAnimals) { draft = draft.copy(spawnAnimals = it) }
            SettingToggle("NPC", draft.spawnNpcs) { draft = draft.copy(spawnNpcs = it) }
            SettingToggle("Полёты", draft.allowFlight) { draft = draft.copy(allowFlight = it) }
            SettingToggle("Командные блоки", draft.commandBlocks) { draft = draft.copy(commandBlocks = it) }
            SettingToggle("Показывать в списке серверов", draft.enableStatus) { draft = draft.copy(enableStatus = it) }
            SettingToggle("Скрывать игроков", draft.hideOnlinePlayers) { draft = draft.copy(hideOnlinePlayers = it) }
            SettingToggle("Лицензионный вход (online-mode)", draft.onlineMode) { draft = draft.copy(onlineMode = it) }
        }
        SettingCard("Доступ") {
            SettingToggle("White list", draft.whiteList) { draft = draft.copy(whiteList = it) }
            SettingToggle("Только whitelist", draft.enforceWhitelist) { draft = draft.copy(enforceWhitelist = it) }
            SettingText("Никнеймы whitelist", draft.whitelistNames, singleLine = false) { draft = draft.copy(whitelistNames = it) }
            SettingToggle("Публичный адрес через реле", draft.publicRelay) { draft = draft.copy(publicRelay = it) }
        }
        SettingCard("EULA Mojang") {
            SettingToggle("Я принимаю EULA", draft.eulaAccepted) { draft = draft.copy(eulaAccepted = it) }
            Text("Без EULA сервер не запустится — требование Mojang.", color = RiftMuted, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.rift.messenger.PillButton("Сохранить", primary = true, modifier = Modifier.weight(1f)) {
                manager.update(draft)
                if (manager.runtime(draft.id).status == RunStatus.RUNNING || manager.runtime(draft.id).status == RunStatus.STARTING) {
                    manager.stop(draft.id)
                    manager.start(draft.id)
                }
            }
            app.rift.messenger.PillButton("Удалить сервер", danger = true) { confirmDelete = true }
        }
        Text("Управлять средой Java и папкой сервера можно из файлов: server.properties открывается во вкладке «Файлы».",
            color = RiftFaint, fontSize = 11.sp)
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, containerColor = RiftPanel,
        title = { Text("Удалить сервер?", color = RiftText) },
        text = { Text("Папка со миром, плагинами и настройками будет удалена с устройства.", color = RiftMuted, fontSize = 13.sp) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; manager.delete(server.id); onDeleted() }) { Text("Удалить", color = RiftDnd) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена", color = RiftMuted) } }
    )
}

@Composable
private fun SettingCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun SettingText(label: String, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Column {
        Text(label, color = RiftMuted, fontSize = 11.sp)
        BasicTextField(
            value = text, onValueChange = { text = it; onChange(it) },
            singleLine = singleLine,
            textStyle = TextStyle(color = RiftText, fontSize = 14.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(RiftRed),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanelSoft).padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun SettingNumber(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    Column {
        Text(label, color = RiftMuted, fontSize = 11.sp)
        BasicTextField(
            value = text, onValueChange = {
                text = it.filter { ch -> ch.isDigit() }.take(6)
                text.toIntOrNull()?.let { v -> onChange(v.coerceIn(min, max)) }
            },
            singleLine = true,
            textStyle = TextStyle(color = RiftText, fontSize = 14.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(RiftRed),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanelSoft).padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun SettingSelect(label: String, options: List<String>, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label, color = RiftMuted, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                val on = option == value
                Text(option, color = if (on) Color.White else RiftText, fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftRed else RiftPanelSoft)
                        .clickable { app.rift.messenger.Sounds.tap(); onChange(option) }.padding(horizontal = 9.dp, vertical = 5.dp))
            }
        }
    }
}

/** Выбор версии с живым списком от источников ядра. */
@Composable
private fun SettingVersions(server: HostedServer, onChange: (String) -> Unit) {
    var versions by remember(server.software) { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember(server.software) { mutableStateOf(true) }
    LaunchedEffect(server.software) {
        loading = true
        versions = ServerSources.versions(server.software)
        loading = false
    }
    Column {
        Text("Версия", color = RiftMuted, fontSize = 11.sp)
        if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = RiftRed, strokeWidth = 2.dp)
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val list = versions.ifEmpty { listOf(server.gameVersion) }
            list.forEach { v ->
                val on = v == server.gameVersion
                Text(v, color = if (on) Color.White else RiftText, fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) RiftRed else RiftPanelSoft)
                        .clickable { onChange(v) }.padding(horizontal = 9.dp, vertical = 5.dp))
            }
        }
    }
}

@Composable
private fun SettingToggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = RiftText, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = { app.rift.messenger.Sounds.ui(if (it) "toggle-on" else "toggle-off"); onChange(it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = RiftRed,
                uncheckedThumbColor = RiftMuted, uncheckedTrackColor = RiftPanelRaised, uncheckedBorderColor = RiftBorder
            ))
    }
}
