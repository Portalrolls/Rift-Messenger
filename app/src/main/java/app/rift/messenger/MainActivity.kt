package app.rift.messenger

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Typography
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.border
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rift.messenger.auth.MicrosoftSignInManager
import app.rift.messenger.data.HeadTransformation
import app.rift.messenger.data.Conversation
import app.rift.messenger.data.MessengerMessage
import app.rift.messenger.data.MessengerVoiceUiState
import app.rift.messenger.data.ServerRole
import app.rift.messenger.data.MessengerUser
import app.rift.messenger.data.resolveMessengerAssetUrl
import app.rift.messenger.data.MessengerSticker
import app.rift.messenger.data.Channel
import app.rift.messenger.data.ChannelCategory
import coil3.compose.AsyncImage
import coil3.request.transformations
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: RiftViewModel by viewModels()
    private lateinit var microsoftSignIn: MicrosoftSignInManager
    private val openTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        microsoftSignIn = MicrosoftSignInManager()
        if (android.os.Build.VERSION.SDK_INT >= 33 && savedInstanceState == null) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        handleIntent(intent)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val baseDensity = androidx.compose.ui.platform.LocalDensity.current
            val scaled = androidx.compose.ui.unit.Density(baseDensity.density * RiftPrefs.uiScale, baseDensity.fontScale)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides scaled) {
            RiftApp(
                state = state,
                viewModel = viewModel,
                openTab = openTab.value,
                onTabConsumed = { openTab.value = null },
                onSignIn = {
                    microsoftSignIn.signIn(this) { result ->
                        result.onSuccess(viewModel::completeMicrosoftSignIn)
                            .onFailure { viewModel.showError(it.message ?: "Не удалось войти через Microsoft.") }
                    }
                }
            )
            }
        }
    }

    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private val slop by lazy { android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat() }
    private val longTap = Runnable { if (!moved) { moved = true; Sounds.longPress() } }

    /** Звуки интерфейса для всех кнопок: короткий тап — щелчок, удержание — звук открытия меню. */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downAt = ev.eventTime; downX = ev.x; downY = ev.y; moved = false
                window.decorView.removeCallbacks(longTap)
                window.decorView.postDelayed(longTap, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            android.view.MotionEvent.ACTION_MOVE ->
                if (!moved && (kotlin.math.abs(ev.x - downX) > slop || kotlin.math.abs(ev.y - downY) > slop)) {
                    moved = true; window.decorView.removeCallbacks(longTap)
                }
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_CANCEL -> {
                moved = true; window.decorView.removeCallbacks(longTap)
            }
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) {
            window.decorView.removeCallbacks(longTap)
            if (!moved && ev.eventTime - downAt < 450) Sounds.tap()
        }
        return handled
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppVisible(true)
        BackgroundSync.appVisible = true
        // Запускаем, пока приложение на экране: из фона Android не даёт стартовать службе.
        if (viewModel.state.value.authenticated) BackgroundSync.start(this) else BackgroundSync.stop(this)
    }

    override fun onPause() {
        viewModel.onAppVisible(false)
        BackgroundSync.snapshot = viewModel.backgroundSnapshot()
        BackgroundSync.appVisible = false
        super.onPause()
    }

    /** Нажатие на уведомление: открыть беседу или вкладку «Новости». */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(Notifications.EXTRA_CONVERSATION)?.let { viewModel.openConversationById(it) }
        intent.getStringExtra(Notifications.EXTRA_TAB)?.let { openTab.value = it }
        intent.removeExtra(Notifications.EXTRA_CONVERSATION)
        intent.removeExtra(Notifications.EXTRA_TAB)
    }
}

private enum class Section { CHATS, NEWS, AGENT, SETTINGS, SKINS, CATALOG, HOSTING }

@Composable
private fun RiftApp(
    state: RiftUiState,
    viewModel: RiftViewModel,
    openTab: String?,
    onTabConsumed: () -> Unit,
    onSignIn: () -> Unit
) {
    var section by rememberSaveable { mutableStateOf(Section.CHATS) }
    var homePage by rememberSaveable { mutableStateOf(HomePage.DMS) }
    var chatOpen by rememberSaveable { mutableStateOf(false) }
    var socialTab by rememberSaveable { mutableStateOf(SocialTab.FEED) }
    var showMembers by remember { mutableStateOf(false) }
    var profileCard by remember { mutableStateOf<String?>(null) }
    // Вопрос для Pixi из кнопки «Спросить у Агента» в каталоге модов.
    var agentQuestion by remember { mutableStateOf<String?>(null) }
    // Тип контента при открытии каталога из хостинга (mod/plugin).
    var catalogKind by remember { mutableStateOf<String?>(null) }
    val incomingCallPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.answerIncomingCall()
        else viewModel.declineIncomingCall()
    }

    LaunchedEffect(openTab) {
        if (openTab == "news") { section = Section.NEWS; onTabConsumed() }
    }
    val active = state.activeConversation
    // ЛС открываются сразу в чате; сервер — сначала список каналов.
    LaunchedEffect(active?.id) {
        if (active == null) chatOpen = false
        else if (!active.isServer) { chatOpen = true; section = Section.CHATS }
        else section = Section.CHATS
    }
    val inChat = active != null && chatOpen

    val social = RiftPrefs.uiMode == "social"
    BackHandler(enabled = state.profile != null || active != null || section != Section.CHATS || homePage != HomePage.DMS ||
        social && socialTab != SocialTab.FEED) {
        when {
            state.profile != null -> viewModel.closeProfile()
            inChat && active?.isServer == true -> chatOpen = false
            active != null -> viewModel.closeConversation()
            section != Section.CHATS -> section = Section.CHATS
            homePage != HomePage.DMS -> homePage = HomePage.DMS
            else -> socialTab = SocialTab.FEED
        }
    }

    val lightTheme = RiftPrefs.theme == "light"
    val hostView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(lightTheme) {
        (hostView.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, hostView).apply {
                isAppearanceLightStatusBars = lightTheme; isAppearanceLightNavigationBars = lightTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = if (lightTheme) lightColorScheme(
            primary = RiftRed,
            onPrimary = Color.White,
            background = RiftBg,
            onBackground = RiftText,
            surface = RiftPanel,
            onSurface = RiftText,
            surfaceContainerHigh = RiftPanelRaised,
            secondary = RiftBlue,
            outline = RiftBorder
        ) else darkColorScheme(
            primary = RiftRed,
            onPrimary = Color.White,
            background = RiftBg,
            onBackground = RiftText,
            surface = RiftPanel,
            onSurface = RiftText,
            surfaceContainerHigh = RiftPanelRaised,
            secondary = RiftBlue,
            outline = RiftBorder
        ),
        typography = RiftType,
        shapes = Shapes(
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(12.dp)
        )
    ) {
        Box(Modifier.fillMaxSize()) {
        // Фон лежит под всем интерфейсом; панели при нём полупрозрачные.
        WallpaperLayer()
        Surface(modifier = Modifier.fillMaxSize(), color = RiftBg) {
            if (!state.authenticated) {
                SignInView(
                    busy = state.busy,
                    error = state.error,
                    onMicrosoft = onSignIn,
                    onEly = viewModel::completeElySignIn,
                    onError = viewModel::showError,
                    onDismissError = viewModel::dismissError,
                    savedAccounts = { SavedAccountsOnSignIn(viewModel) }
                )
                return@Surface
            }
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        state.profile != null -> FullProfileScreen(
                            user = state.profile, state = state, viewModel = viewModel,
                            onBack = viewModel::closeProfile, onOpenProfile = { profileCard = it }
                        )
                        inChat -> ChatView(
                            state = state, viewModel = viewModel,
                            onBack = { if (active?.isServer == true) chatOpen = false else viewModel.closeConversation() },
                            onOpenProfile = { profileCard = it },
                            onShowMembers = { showMembers = true }
                        )
                        else -> androidx.compose.animation.Crossfade(section, animationSpec = androidx.compose.animation.core.tween(if (RiftPrefs.animations) 160 else 0), label = "section") { sec ->
                            when (sec) {
                                Section.CHATS -> if (RiftPrefs.uiMode == "social") Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f)) {
                                        when (socialTab) {
                                            SocialTab.FEED -> Column(Modifier.fillMaxSize()) {
                                                SocialFeedHeader()
                                                Box(Modifier.weight(1f)) { NewsScreen(me = state.me, onOpenProfile = { profileCard = it }) }
                                            }
                                            SocialTab.PIXI -> app.rift.messenger.agent.PixiAgentScreen(myName = state.me?.shownName.orEmpty(), onBack = { socialTab = SocialTab.FEED }, bridge = viewModel.pixiBridge, onOpenChat = { socialTab = SocialTab.CHATS; chatOpen = true }, initialQuestion = agentQuestion)
                                            SocialTab.MENU -> SocialMenu(state) { item ->
                                                when (item) {
                                                    "friends" -> { homePage = HomePage.FRIENDS; socialTab = SocialTab.CHATS }
                                                    "invites" -> { homePage = HomePage.INVITES; socialTab = SocialTab.CHATS }
                                                    "discover" -> { homePage = HomePage.DISCOVER; socialTab = SocialTab.CHATS }
                                                    "news" -> section = Section.NEWS
                                                    "skins" -> section = Section.SKINS
                                                    else -> section = Section.SETTINGS
                                                }
                                            }
                                            SocialTab.PROFILE -> AppSettingsScreen(state, viewModel, onBack = { socialTab = SocialTab.FEED }, onOpenProfile = { profileCard = it })
                                            else -> HomeScreen(
                                                state = state, viewModel = viewModel, page = homePage, onPage = { homePage = it },
                                                onOpenChannel = { id -> if (id != state.selectedChannelId) viewModel.selectChannel(id); chatOpen = true },
                                                onOpenChat = { conv -> viewModel.openConversation(conv) },
                                                onOpenProfile = { profileCard = it },
                                                onShowMembers = { showMembers = true },
                                                onOpenAgent = { socialTab = SocialTab.PIXI },
                                                onOpenCatalog = { app.rift.messenger.CatalogBridge.clear(); section = Section.CATALOG },
                                                onOpenHosting = { section = Section.HOSTING },
                                                onOpenNews = { socialTab = SocialTab.FEED },
                                                onOpenSkins = { section = Section.SKINS }
                                            )
                                        }
                                    }
                                    SocialBottomBar(socialTab, state.conversations.sumOf { it.unreadCount }, state) { t ->
                                        if (t == SocialTab.CHATS && socialTab == SocialTab.CHATS) homePage = HomePage.DMS
                                        socialTab = t
                                    }
                                } else Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f)) {
                                        HomeScreen(
                                            state = state, viewModel = viewModel, page = homePage, onPage = { homePage = it },
                                            onOpenChannel = { id -> if (id != state.selectedChannelId) viewModel.selectChannel(id); chatOpen = true },
                                            onOpenChat = { conv -> viewModel.openConversation(conv) },
                                            onOpenProfile = { profileCard = it },
                                            onShowMembers = { showMembers = true },
                                            onOpenAgent = { section = Section.AGENT },
                                            onOpenCatalog = { app.rift.messenger.CatalogBridge.clear(); section = Section.CATALOG },
                                            onOpenHosting = { section = Section.HOSTING },
                                            onOpenNews = { section = Section.NEWS },
                                            onOpenSkins = { section = Section.SKINS }
                                        )
                                    }
                                    UserBar(state, viewModel, onOpenProfile = { profileCard = it }, onSettings = { section = Section.SETTINGS })
                                }
                                Section.NEWS -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                                    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { section = Section.CHATS }) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
                                        McIcon("tabs/news.svg", 18.dp, tint = RiftText)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Новости", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                    androidx.compose.material3.HorizontalDivider(color = RiftBorder)
                                    Box(Modifier.weight(1f)) { NewsScreen(me = state.me, onOpenProfile = { profileCard = it }) }
                                }
                                Section.AGENT -> app.rift.messenger.agent.PixiAgentScreen(myName = state.me?.shownName.orEmpty(), onBack = { section = Section.CHATS }, bridge = viewModel.pixiBridge, onOpenChat = { section = Section.CHATS; chatOpen = true }, initialQuestion = agentQuestion)
                                Section.CATALOG -> Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                                    ModCatalogScreen(
                                        onBack = { section = Section.CHATS },
                                        onAskAgent = { question -> agentQuestion = question; section = Section.AGENT }
                                    )
                                }
                                Section.HOSTING -> Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                                    app.rift.messenger.hosting.HostingScreen(
                                        onBack = { section = Section.CHATS },
                                        onOpenCatalog = { kind ->
                                            app.rift.messenger.CatalogBridge.presetType = kind
                                            section = Section.CATALOG
                                        }
                                    )
                                }
                                Section.SKINS -> Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                                    SkinsScreen(state, viewModel, onBack = { section = Section.CHATS })
                                }
                                Section.SETTINGS -> Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                                    AppSettingsScreen(state, viewModel, onBack = { section = Section.CHATS }, onOpenProfile = { profileCard = it })
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showMembers) MembersSheet(state, viewModel, onDismiss = { showMembers = false }, onProfile = { showMembers = false; profileCard = it })
        profileCard?.let { id -> ProfileCardSheet(id, state, viewModel) { profileCard = null } }
        TagServerSheet(state, viewModel)

        if (state.error != null && state.authenticated) {
            AlertDialog(
                onDismissRequest = viewModel::dismissError,
                title = { Text("Не удалось выполнить действие", color = RiftText) },
                text = { Text(state.error, color = RiftMuted) },
                confirmButton = { TextButton(onClick = viewModel::dismissError) { Text("Понятно", color = RiftRed) } },
                containerColor = RiftPanel
            )
        }

        if (state.voice.phase == "incoming") {
            val caller = state.person(state.voice.peerId)
            AlertDialog(
                onDismissRequest = viewModel::declineIncomingCall,
                icon = { FaceAvatar(caller ?: MessengerUser(id = state.voice.peerId, username = state.voice.peerName), 56.dp) },
                title = { Text(caller?.shownName ?: state.voice.peerName.ifBlank { "Игрок MC-Messenger" }, color = RiftText) },
                text = { Text("Входящий звонок", color = RiftMuted, fontSize = 13.sp) },
                confirmButton = {
                    TextButton(onClick = { incomingCallPermission.launch(Manifest.permission.RECORD_AUDIO) }) {
                        McIcon("newchatV2/call.svg", 16.dp, tint = RiftOnline)
                        Spacer(Modifier.width(6.dp))
                        Text("Ответить", color = RiftOnline)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::declineIncomingCall) {
                        McIcon("icons/chats/voiceBar/call_end.svg", 16.dp, tint = RiftDnd)
                        Spacer(Modifier.width(6.dp))
                        Text("Отклонить", color = RiftDnd)
                    }
                },
                containerColor = RiftPanel
            )
        }
        // Снег поверх всего интерфейса; Canvas не перехватывает касания.
        if (RiftPrefs.snow) Snow()
        }
    }
}

@Composable
internal fun ForwardMessageDialog(
    friends: List<MessengerUser>,
    message: MessengerMessage,
    onSelect: (MessengerUser) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Переслать сообщение", color = RiftText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    message.body?.takeIf { it.isNotBlank() } ?: (message.attachment?.name ?: "Вложение"),
                    color = RiftMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (friends.isEmpty()) {
                    Text("Список друзей пока пуст.", color = RiftMuted, fontSize = 12.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(friends, key = { it.id ?: it.username.orEmpty() }) { friend ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelect(friend) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RiftAvatar(url = friend.avatarUrl ?: friend.skinUrl, label = friend.username ?: "?", size = 34.dp)
                                Spacer(Modifier.width(9.dp))
                                Text(friend.username ?: "Игрок", color = RiftText, fontSize = 12.sp)
                                Spacer(Modifier.weight(1f))
                                RiftSvgIcon(R.raw.upstream_forward, null, 16.dp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть", color = RiftRed) }
        },
        containerColor = RiftPanel
    )
}

@Composable
internal fun ChannelPickerDialog(
    channels: List<Channel>,
    categories: List<ChannelCategory>,
    selectedChannelId: String?,
    onSelect: (String) -> Unit,
    onJoinVoice: (String) -> Unit,
    onCreateChannel: (String, String) -> Unit,
    onCreateCategory: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val textChannels = channels.filter { it.kind == "text" }.sortedBy { it.position }
    val voiceChannels = channels.filter { it.kind == "voice" }.sortedBy { it.position }
    var creatingKind by remember { mutableStateOf<String?>(null) }
    var creatingCategory by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Каналы", color = RiftText) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (textChannels.isEmpty() && voiceChannels.isEmpty()) {
                    item { Text("В этом сообществе пока нет доступных каналов.", color = RiftMuted) }
                }

                val uncategorizedText = textChannels.filter { it.categoryId.isNullOrBlank() }
                if (uncategorizedText.isNotEmpty()) {
                    item { Text("Текстовые каналы", color = RiftMuted, fontSize = 9.sp) }
                    items(uncategorizedText, key = { it.id }) { channel ->
                        Surface(
                            color = if (channel.id == selectedChannelId) Color(0xFF34313A) else RiftPanel,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(channel.id) }
                        ) {
                            Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                                RiftSvgIcon(R.raw.upstream_topic, null, 16.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(channel.name, color = RiftText, fontSize = 13.sp)
                                Spacer(Modifier.weight(1f))
                                Text(channel.topic.orEmpty(), color = RiftMuted, fontSize = 9.sp, maxLines = 1)
                            }
                        }
                    }
                }

                categories.sortedBy { it.position }.forEach { category ->
                    val categoryText = textChannels.filter { it.categoryId == category.id }
                    val categoryVoice = voiceChannels.filter { it.categoryId == category.id }
                    if (categoryText.isNotEmpty() || categoryVoice.isNotEmpty()) {
                        item {
                            Text(
                                category.name,
                                color = RiftMuted,
                                fontSize = 9.sp,
                                modifier = Modifier.padding(top = 5.dp)
                            )
                        }
                        items(categoryText, key = { it.id }) { channel ->
                            Surface(
                                color = if (channel.id == selectedChannelId) Color(0xFF34313A) else RiftPanel,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().clickable { onSelect(channel.id) }
                            ) {
                                Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RiftSvgIcon(R.raw.upstream_topic, null, 16.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(channel.name, color = RiftText, fontSize = 13.sp)
                                }
                            }
                        }
                        items(categoryVoice, key = { it.id }) { channel ->
                            VoiceChannelRow(channel = channel, onJoin = onJoinVoice)
                        }
                    }
                }

                val uncategorizedVoice = voiceChannels.filter { it.categoryId.isNullOrBlank() }
                if (uncategorizedVoice.isNotEmpty()) {
                    item {
                        Text("Голосовые комнаты", color = RiftMuted, fontSize = 9.sp)
                    }
                    items(uncategorizedVoice, key = { it.id }) { channel ->
                        VoiceChannelRow(channel = channel, onJoin = onJoinVoice)
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                TextButton(onClick = { newName = ""; creatingKind = "text" }) {
                    RiftSvgIcon(R.raw.upstream_add_channel, null, 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("Канал", color = RiftRed, fontSize = 10.sp)
                }
                TextButton(onClick = { newName = ""; creatingKind = "voice" }) {
                    RiftSvgIcon(R.raw.upstream_voice_channel, null, 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("Голос", color = RiftRed, fontSize = 10.sp)
                }
                TextButton(onClick = { newName = ""; creatingCategory = true }) {
                    RiftSvgIcon(R.raw.upstream_add_category, null, 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("Категория", color = RiftRed, fontSize = 10.sp)
                }
                TextButton(onClick = onDismiss) { Text("Закрыть", color = RiftMuted, fontSize = 10.sp) }
            }
        },
        containerColor = RiftPanel
    )

    if (creatingKind != null) {
        AlertDialog(
            onDismissRequest = { creatingKind = null },
            title = { Text(if (creatingKind == "voice") "Создать голосовой канал" else "Создать текстовый канал", color = RiftText) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(64) },
                    singleLine = true,
                    label = { Text("Название канала") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = RiftText,
                        unfocusedTextColor = RiftText,
                        focusedBorderColor = RiftRed,
                        unfocusedBorderColor = RiftBorder
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        onCreateChannel(newName.trim(), creatingKind!!)
                        creatingKind = null
                        newName = ""
                    }
                ) { Text("Создать", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { creatingKind = null }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }

    if (creatingCategory) {
        AlertDialog(
            onDismissRequest = { creatingCategory = false },
            title = { Text("Создать категорию", color = RiftText) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(64) },
                    singleLine = true,
                    label = { Text("Название категории") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = RiftText,
                        unfocusedTextColor = RiftText,
                        focusedBorderColor = RiftRed,
                        unfocusedBorderColor = RiftBorder
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        onCreateCategory(newName.trim())
                        creatingCategory = false
                        newName = ""
                    }
                ) { Text("Создать", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { creatingCategory = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
private fun VoiceChannelRow(channel: Channel, onJoin: (String) -> Unit) {
    Surface(
        color = RiftPanel,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().clickable { onJoin(channel.id) }
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RiftSvgIcon(R.raw.upstream_voice_channel, null, 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(channel.name, color = RiftText, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("Подключиться", color = RiftRed, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun ServerRolesDialog(
    roles: List<ServerRole>,
    busy: Boolean,
    onCreateRole: (String, Map<String, Boolean>) -> Unit,
    onDeleteRole: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var creating by remember { mutableStateOf(false) }
    var roleName by remember { mutableStateOf("") }
    var permissions by remember {
        mutableStateOf(
            mapOf(
                "send_messages" to true,
                "add_reactions" to true,
                "attach_files" to true,
                "connect" to true,
                "speak" to true
            )
        )
    }
    var deletingRole by remember { mutableStateOf<ServerRole?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Роли и права", color = RiftText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Роли сообщества", color = RiftMuted, fontSize = 11.sp)
                if (roles.isEmpty()) {
                    Text("Роли пока не загружены или у вас нет права их просматривать.", color = RiftMuted, fontSize = 12.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 250.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(roles, key = { it.id }) { role ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(RiftPanelRaised)
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(9.dp).clip(CircleShape).background(
                                        runCatching { Color(android.graphics.Color.parseColor(role.color)) }
                                            .getOrDefault(RiftMuted)
                                    )
                                )
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(role.name, color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        role.permissions.filterValues { it }.keys.take(3).joinToString().ifBlank { "Без разрешений" },
                                        color = RiftMuted,
                                        fontSize = 9.sp,
                                        maxLines = 1
                                    )
                                }
                                IconButton(onClick = { deletingRole = role }, enabled = !busy) {
                                    RiftSvgIcon(R.raw.upstream_delete, "Удалить роль", 16.dp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { creating = true }, enabled = !busy) {
                Text("Создать роль", color = RiftRed)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Готово", color = RiftMuted) }
        },
        containerColor = RiftPanel
    )

    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("Новая роль", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    OutlinedTextField(
                        value = roleName,
                        onValueChange = { roleName = it.take(32) },
                        singleLine = true,
                        label = { Text("Название") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = RiftText,
                            unfocusedTextColor = RiftText,
                            focusedBorderColor = RiftRed,
                            unfocusedBorderColor = RiftBorder
                        )
                    )
                    Text("Разрешения", color = RiftMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    listOf(
                        "send_messages" to "Отправлять сообщения",
                        "add_reactions" to "Ставить реакции",
                        "attach_files" to "Прикреплять файлы",
                        "connect" to "Подключаться к голосу",
                        "speak" to "Говорить"
                    ).forEach { (key, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = permissions[key] == true,
                                onCheckedChange = { enabled -> permissions = permissions + (key to enabled) }
                            )
                            Text(label, color = RiftText, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = roleName.isNotBlank() && !busy,
                    onClick = {
                        onCreateRole(roleName.trim(), permissions)
                        creating = false
                        roleName = ""
                    }
                ) { Text("Создать", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }

    if (deletingRole != null) {
        AlertDialog(
            onDismissRequest = { deletingRole = null },
            title = { Text("Удалить роль?", color = RiftText) },
            text = { Text("Роль «${deletingRole?.name}» будет удалена на сервере.", color = RiftMuted) },
            confirmButton = {
                TextButton(onClick = {
                    deletingRole?.id?.let(onDeleteRole)
                    deletingRole = null
                }) { Text("Удалить", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { deletingRole = null }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
internal fun MemberListDialog(
    members: List<MessengerUser>,
    roles: List<ServerRole>,
    moderationBusyUserId: String?,
    onAssignRole: (String, String) -> Unit,
    onKickMember: (String) -> Unit,
    onBanMember: (String, String) -> Unit,
    onMuteMember: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var pendingMember by remember { mutableStateOf<MessengerUser?>(null) }
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Участники: ${members.size}", color = RiftText) },
        text = {
            if (members.isEmpty()) {
                Text("Список участников не был передан сервером.", color = RiftMuted)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(members, key = { it.id ?: it.username.orEmpty() }) { member ->
                        var menu by remember(member.id) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RiftAvatar(url = member.avatarUrl ?: member.skinUrl, label = member.username ?: "?", size = 34.dp)
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(member.username ?: "Игрок", color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(statusLabel(member.presenceStatus), color = RiftMuted, fontSize = 10.sp)
                            }
                            Box {
                                IconButton(
                                    onClick = { menu = true },
                                    enabled = member.id != null && moderationBusyUserId != member.id
                                ) {
                                    RiftSvgIcon(R.raw.upstream_more_options, "Действия участника", 18.dp)
                                }
                                DropdownMenu(
                                    expanded = menu,
                                    onDismissRequest = { menu = false },
                                    modifier = Modifier.background(RiftPanel)
                                ) {
                                    Text(
                                        "Назначить роль",
                                        color = RiftMuted,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                    roles.forEach { role ->
                                        DropdownMenuItem(
                                            text = { Text(role.name, color = RiftText, fontSize = 12.sp) },
                                            onClick = {
                                                member.id?.let { onAssignRole(it, role.id) }
                                                menu = false
                                            }
                                        )
                                    }
                                    Text(
                                        "Модерация",
                                        color = RiftMuted,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Выгнать с сервера", color = RiftRed, fontSize = 12.sp) },
                                        leadingIcon = { RiftSvgIcon(R.raw.upstream_delete, null, 16.dp) },
                                        onClick = {
                                            pendingMember = member
                                            pendingAction = "kick"
                                            reason = ""
                                            menu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Забанить", color = RiftRed, fontSize = 12.sp) },
                                        leadingIcon = { RiftSvgIcon(R.raw.upstream_report, null, 16.dp) },
                                        onClick = {
                                            pendingMember = member
                                            pendingAction = "ban"
                                            reason = ""
                                            menu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Заглушить на час", color = RiftText, fontSize = 12.sp) },
                                        leadingIcon = { RiftSvgIcon(R.raw.upstream_turn_off_notifications, null, 16.dp) },
                                        onClick = {
                                            pendingMember = member
                                            pendingAction = "mute"
                                            reason = ""
                                            menu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть", color = RiftRed) }
        },
        containerColor = RiftPanel
    )

    if (pendingMember != null && pendingAction != null) {
        val action = pendingAction
        val target = pendingMember
        val isKick = action == "kick"
        AlertDialog(
            onDismissRequest = { pendingAction = null; pendingMember = null },
            title = {
                Text(
                    when (action) {
                        "kick" -> "Выгнать участника?"
                        "ban" -> "Забанить участника?"
                        else -> "Заглушить на час?"
                    },
                    color = RiftText
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when (action) {
                            "kick" -> "Игрок покинет это сообщество. Для возвращения потребуется приглашение."
                            "ban" -> "Игрок потеряет доступ к сообществу."
                            else -> "Игрок временно не сможет отправлять сообщения или говорить, если сервер поддерживает это ограничение."
                        },
                        color = RiftMuted,
                        fontSize = 12.sp
                    )
                    if (!isKick) {
                        OutlinedTextField(
                            value = reason,
                            onValueChange = { reason = it.take(300) },
                            minLines = 2,
                            maxLines = 4,
                            label = { Text("Причина (необязательно)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = RiftText,
                                unfocusedTextColor = RiftText,
                                focusedBorderColor = RiftRed,
                                unfocusedBorderColor = RiftBorder
                            )
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val userId = target?.id
                    if (userId != null) {
                        when (action) {
                            "kick" -> onKickMember(userId)
                            "ban" -> onBanMember(userId, reason.trim())
                            "mute" -> onMuteMember(userId, reason.trim())
                        }
                    }
                    pendingAction = null
                    pendingMember = null
                }) {
                    Text(if (isKick || action == "ban") "Подтвердить" else "Заглушить", color = RiftRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null; pendingMember = null }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
private fun ProfileDetail(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = RiftMuted, fontSize = 10.sp)
        Text(value, color = RiftText, fontSize = 13.sp)
    }
}

@Composable
private fun RiftAvatar(url: String?, label: String, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(7.dp))
            .background(RiftPanelRaised),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label.firstOrNull()?.uppercase() ?: "?",
            color = RiftText,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp
        )
        val imageUrl = resolveMessengerAssetUrl(url)
        if (imageUrl.isNotBlank()) {
            AsyncImage(
                model = coil3.request.ImageRequest.Builder(LocalContext.current).data(imageUrl)
                    .size(coil3.size.Size.ORIGINAL)
                    .transformations(HeadTransformation()).build(),
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
internal fun RiftSvgIcon(resource: Int, description: String?, size: androidx.compose.ui.unit.Dp) {
    AsyncImage(
        model = resource,
        contentDescription = description,
        modifier = Modifier.size(size),
        contentScale = ContentScale.Fit
    )
}

@Composable
internal fun RiftVoiceControlsPanel(
    state: MessengerVoiceUiState,
    me: MessengerUser?,
    people: Map<String?, MessengerUser>,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onHangup: () -> Unit,
    onScreenStart: (android.content.Intent) -> Unit = {},
    onScreenStop: () -> Unit = {},
    videoFor: (String) -> org.webrtc.VideoTrack? = { null },
    egl: org.webrtc.EglBase.Context? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) onScreenStart(data)
    }
    val others = if (state.phase == "voice") {
        state.participants.filter { it.userId != me?.id }.map { it.userId to it.username }
    } else listOf(state.peerId.orEmpty() to state.peerName)
    val tiles = listOf(me?.id.orEmpty() to (me?.shownName ?: "")) + others
    var watching by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().background(Color(0xFF101114)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            when (state.phase) {
                "outgoing" -> "Вызываем…"
                "connecting" -> "Соединяемся…"
                "voice" -> if (state.sharingScreen) "Голосовой канал · вы показываете экран" else "Голосовой канал"
                else -> "Разговор"
            },
            color = RiftMuted, fontSize = 12.sp
        )
        Row(
            Modifier.padding(vertical = 10.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            tiles.forEach { (id, name) ->
                val user = people[id] ?: MessengerUser(id = id, username = name)
                val talking = id in state.speaking
                val live = id in state.screenSharers
                Column(
                    Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel)
                        .border(2.dp, if (talking) RiftOnline else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable(enabled = live && id != me?.id) { watching = id }
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    FaceAvatar(user, 52.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(user.shownName.ifBlank { "Игрок" }, color = RiftText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (live) Text(if (id == me?.id) "В ЭФИРЕ" else "Смотреть", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(4.dp)).background(RiftDnd).padding(horizontal = 5.dp, vertical = 1.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CallButton(if (state.muted) R.raw.upstream_voice_mic_muted else R.raw.upstream_voice_mic, "Микрофон", RiftPanelRaised, onMute)
            CallButton(if (state.speakerphone) R.raw.upstream_voice_sound else R.raw.upstream_voice_sound_muted, "Динамик", RiftPanelRaised, onSpeaker)
            // Показ экрана: в голосовом канале и в живом личном звонке (после соединения).
            if (state.phase == "voice" || state.connectedPeers > 0) Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(if (state.sharingScreen) RiftOnline else RiftPanelRaised)
                    .clickable {
                        if (state.sharingScreen) onScreenStop()
                        else {
                            val mpm = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                            projection.launch(mpm.createScreenCaptureIntent())
                        }
                    },
                contentAlignment = Alignment.Center
            ) { McIcon(if (state.sharingScreen) "newStream/StreamStop.svg" else "newStream/DisplayIcon.svg", 24.dp, tint = Color.White,
                description = if (state.sharingScreen) "Остановить показ" else "Показать экран") }
            CallButton(R.raw.upstream_voice_call_end, "Завершить", Color(0xFFC83234), onHangup)
        }
        state.error?.let { Text(it, color = RiftRed, fontSize = 11.sp) }
    }
    watching?.let { uid ->
        val track = videoFor(uid)
        androidx.compose.ui.window.Dialog(onDismissRequest = { watching = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (track != null && egl != null) ScreenVideo(track, egl, Modifier.fillMaxSize())
                else Text("Ожидаем видео…", color = RiftMuted, modifier = Modifier.align(Alignment.Center))
                IconButton(onClick = { watching = null }, modifier = Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart)
                    .clip(CircleShape).background(Color(0x66000000))) {
                    McIcon("icons/back.svg", 20.dp, tint = Color.White, description = "Закрыть")
                }
                Text(people[uid]?.shownName ?: "", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.statusBarsPadding().padding(top = 20.dp).align(Alignment.TopCenter))
            }
        }
    }
}

/** Показ экрана участника: SurfaceViewRenderer из WebRTC. */
@Composable
internal fun ScreenVideo(track: org.webrtc.VideoTrack, egl: org.webrtc.EglBase.Context, modifier: Modifier) {
    val renderer = remember { mutableStateOf<org.webrtc.SurfaceViewRenderer?>(null) }
    androidx.compose.ui.viewinterop.AndroidView(modifier = modifier, factory = { ctx ->
        org.webrtc.SurfaceViewRenderer(ctx).apply {
            init(egl, null)
            setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            setEnableHardwareScaler(true)
            renderer.value = this
        }
    })
    DisposableEffect(track, renderer.value) {
        val r = renderer.value
        if (r != null) runCatching { track.addSink(r) }
        onDispose {
            if (r != null) { runCatching { track.removeSink(r) } }
        }
    }
    DisposableEffect(Unit) { onDispose { runCatching { renderer.value?.release() } } }
}

@Composable
private fun CallButton(icon: Int, label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { RiftSvgIcon(icon, label, 24.dp) }
}

@Composable
private fun RiftDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(RiftBorder))
}

@Composable
private fun LoadingState(label: String) {
    Box(Modifier.fillMaxWidth().padding(35.dp), contentAlignment = Alignment.Center) {
        Text(label, color = RiftMuted, fontSize = 12.sp)
    }
}

@Composable
private fun EmptyPanel(title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 42.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, color = RiftText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = RiftMuted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

private fun statusLabel(status: String?): String = when (status?.lowercase()) {
    "online" -> "В сети"
    "busy" -> "Спит"
    "dnd" -> "Не беспокоить"
    "offline" -> "Не в сети"
    else -> "Статус неизвестен"
}
