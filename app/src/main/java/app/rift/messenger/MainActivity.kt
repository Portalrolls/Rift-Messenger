package app.rift.messenger

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

private val RiftBg = Color(0xFF121316)
private val RiftPanel = Color(0xFF1C1D21)
private val RiftPanelRaised = Color(0xFF2B2D32)
private val RiftPanelSoft = Color(0xFF232428)
private val RiftText = Color(0xFFF2F3F5)
private val RiftMuted = Color(0xFF949BA4)
private val RiftRed get() = RiftPrefs.accent
private val RiftBlue = Color(0xFF3BA5EC)
private val RiftOnline = Color(0xFF3BA55D)
private val RiftBorder = Color(0xFF26272C)

private val Nekst = FontFamily(
    Font(R.font.nekst_regular, FontWeight.Normal),
    Font(R.font.nekst_medium, FontWeight.Medium),
    Font(R.font.nekst_semibold, FontWeight.SemiBold),
    Font(R.font.nekst_bold, FontWeight.Bold)
)

private val RiftType = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontFamily = Nekst),
        titleMedium = titleMedium.copy(fontFamily = Nekst),
        bodyLarge = bodyLarge.copy(fontFamily = Nekst),
        bodyMedium = bodyMedium.copy(fontFamily = Nekst),
        bodySmall = bodySmall.copy(fontFamily = Nekst),
        labelLarge = labelLarge.copy(fontFamily = Nekst)
    )
}

private enum class RiftTab(val title: String) {
    CHATS("Сообщения"),
    FRIENDS("Друзья"),
    SERVERS("Приглашения"),
    PRIME("Prime"),
    WORLDS("Миры по сети")
}

class MainActivity : ComponentActivity() {
    private val viewModel: RiftViewModel by viewModels()
    private lateinit var microsoftSignIn: MicrosoftSignInManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        microsoftSignIn = MicrosoftSignInManager()
        RiftPrefs.init(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 && savedInstanceState == null) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            RiftApp(
                state = state,
                viewModel = viewModel,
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

@Composable
private fun RiftApp(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onSignIn: () -> Unit
) {
    var tab by remember { mutableStateOf(RiftTab.CHATS) }
    val incomingCallPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.answerIncomingCall()
        else viewModel.declineIncomingCall()
    }

    BackHandler(enabled = state.profile != null || state.activeConversation != null) {
        when {
            state.profile != null -> viewModel.closeProfile()
            state.activeConversation != null -> viewModel.closeConversation()
        }
    }

    BackHandler(
        enabled = state.profile == null && state.activeConversation == null && tab != RiftTab.CHATS
    ) { tab = RiftTab.CHATS }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RiftRed,
            onPrimary = Color.White,
            background = RiftBg,
            onBackground = RiftText,
            surface = RiftPanel,
            onSurface = RiftText,
            secondary = RiftBlue,
            outline = RiftBorder
        ),
        typography = RiftType,
        shapes = Shapes(
            small = RoundedCornerShape(5.dp),
            medium = RoundedCornerShape(7.dp),
            large = RoundedCornerShape(9.dp)
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = RiftBg) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) { when {
                !state.authenticated -> SignInScreen(
                    busy = state.busy,
                    error = state.error,
                    onSignIn = onSignIn,
                    onDismissError = viewModel::dismissError
                )
                state.profile != null -> ProfileScreen(
                    user = state.profile,
                    isOwnProfile = state.profile.id == state.me?.id,
                    onBack = viewModel::closeProfile,
                    onMessage = {
                        viewModel.closeProfile()
                        viewModel.openDirectMessage(state.profile)
                    },
                    onSignOut = viewModel::signOut,
                    onAddFriend = viewModel::sendFriendRequest
                )
                state.activeConversation != null -> ChatScreen(
                    state = state,
                    viewModel = viewModel,
                    onBack = viewModel::closeConversation,
                    onOpenProfile = { viewModel.openProfile(it) }
                )
                else -> MainShell {
                    ScaffoldHome(
                    state = state,
                    viewModel = viewModel,
                    tab = tab,
                    onSetPresence = viewModel::setPresence,
                    onTabChange = { next ->
                        tab = next
                    }
                )
                    }
            }
            if (RiftPrefs.snow) Snow()
            }
        }
    }

    if (state.error != null && state.authenticated) {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text("Не удалось выполнить действие", color = RiftText) },
            text = { Text(state.error, color = RiftMuted) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text("Понятно", color = RiftRed)
                }
            },
            containerColor = RiftPanel
        )
    }

    if (state.voice.phase == "incoming") {
        AlertDialog(
            onDismissRequest = viewModel::declineIncomingCall,
            title = { Text("Входящий звонок", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(state.voice.peerName.ifBlank { "Игрок MC-Messenger" }, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Пытается связаться с вами по голосовой связи.", color = RiftMuted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    incomingCallPermission.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    RiftSvgIcon(R.raw.upstream_call, null, 16.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("Ответить", color = RiftOnline)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::declineIncomingCall) {
                    Text("Отклонить", color = RiftRed)
                }
            },
            containerColor = RiftPanel
        )
    }

}

@Composable
private fun MainShell(chat: @Composable () -> Unit) {
    var section by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    BackHandler(enabled = section != 0) { section = 0 }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            androidx.compose.animation.Crossfade(
                targetState = section,
                animationSpec = androidx.compose.animation.core.tween(if (RiftPrefs.animations) 180 else 0),
                label = "section"
            ) {
                when (it) { 0 -> chat(); 1 -> NewsScreen(); else -> SettingsScreen() }
            }
        }
        NavigationBar(containerColor = RiftPanel, windowInsets = WindowInsets(0, 0, 0, 0)) {
            listOf("Чат", "Новости", "Настройки").forEachIndexed { index, label ->
                NavigationBarItem(
                    selected = section == index,
                    onClick = { section = index },
                    icon = {
                        if (index == 2) Icon(Icons.Default.Settings, null, Modifier.size(20.dp))
                        else RiftSvgIcon(if (index == 0) R.raw.upstream_chat else R.raw.upstream_news, null, 20.dp)
                    },
                    label = { Text(label) },
                    colors = androidx.compose.material3.NavigationBarItemDefaults.colors(indicatorColor = RiftRed.copy(alpha = 0.35f))
                )
            }
        }
    }
}

@Composable
private fun SignInScreen(
    busy: Boolean,
    error: String?,
    onSignIn: () -> Unit,
    onDismissError: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RiftBg)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Rift",
                color = RiftText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black
            )
            Text("Messenger", color = RiftMuted, fontSize = 13.sp)
        }

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "MC-Messenger",
                color = RiftText,
                fontSize = 34.sp,
                lineHeight = 39.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Личные сообщения, друзья, сообщества и голосовые комнаты.",
                color = RiftMuted,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(RiftBorder))
            Spacer(Modifier.height(4.dp))
            Text("Продолжить с Microsoft", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Нужен аккаунт Microsoft с Minecraft. Вход откроется в окне приложения.",
                color = RiftMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Button(
                onClick = onSignIn,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(7.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RiftRed,
                    disabledContainerColor = Color(0xFF552A30)
                )
            ) {
                Text(
                    if (busy) "Подключение…" else "Войти через Microsoft",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = onDismissError,
            title = { Text("Ошибка авторизации", color = RiftText) },
            text = { Text(error, color = RiftMuted) },
            confirmButton = {
                TextButton(onClick = onDismissError) { Text("Закрыть", color = RiftRed) }
            },
            containerColor = RiftPanel
        )
    }
}



@Composable
private fun ScaffoldHome(
    state: RiftUiState,
    viewModel: RiftViewModel,
    tab: RiftTab,
    onTabChange: (RiftTab) -> Unit,
    onSetPresence: (String) -> Unit
) {
    val servers = state.conversations.filter { it.type != "dm" && it.peer == null }
    Row(Modifier.fillMaxSize().background(RiftBg)) {
        LazyColumn(
            modifier = Modifier.width(60.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
        ) {
            item {
                RailButton(R.raw.upstream_home, "Главная", tab == RiftTab.CHATS) { onTabChange(RiftTab.CHATS) }
            }
            item { Box(Modifier.width(32.dp).height(1.dp).background(RiftBorder)) }
            items(servers, key = { it.id }) { server ->
                Box(Modifier.clickable { viewModel.openConversation(server) }) {
                    RiftAvatar(url = server.avatarUrl, label = server.title ?: "С", size = 44.dp)
                }
            }
            item {
                RailButton(R.raw.upstream_join_server, "Вступить по приглашению", tab == RiftTab.SERVERS) {
                    onTabChange(RiftTab.SERVERS)
                }
            }
            item {
                IconButton(onClick = { viewModel.refreshAll() }) {
                    Icon(Icons.Default.Refresh, "Обновить список", tint = RiftMuted)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp, end = 6.dp)
                    .clip(RoundedCornerShape(12.dp)).background(RiftPanel)
            ) {
                SearchField(state.search, viewModel::setSearch, "Найти или начать беседу")
                if (tab == RiftTab.CHATS) {
                    NavRow(R.raw.upstream_friend, "Друзья", state.incomingRequests.size) { onTabChange(RiftTab.FRIENDS) }
                    NavRow(R.raw.upstream_invites, "Приглашения", 0) { onTabChange(RiftTab.SERVERS) }
                    NavRow(R.raw.upstream_worlds, "Миры по сети", 0) { onTabChange(RiftTab.WORLDS) }
                    NavRow(R.raw.upstream_add_favorite, "Prime", 0) { onTabChange(RiftTab.PRIME) }
                    RiftDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                } else {
                    NavRow(R.raw.upstream_chat, "Назад к сообщениям", 0) { onTabChange(RiftTab.CHATS) }
                }
                when (tab) {
                    RiftTab.CHATS -> ChatsScreen(state, viewModel::openConversation)
                    RiftTab.FRIENDS -> FriendsScreen(
                        state = state,
                        onOpenProfile = { viewModel.openProfile(it) },
                        onMessage = viewModel::openDirectMessage,
                        onAccept = viewModel::acceptFriendRequest,
                        onDecline = viewModel::declineFriendRequest,
                        onAddFriend = viewModel::sendFriendRequest
                    )
                    RiftTab.SERVERS -> ServersScreen(state, viewModel::openConversation, viewModel::joinInvite)
                    RiftTab.PRIME -> PrimeScreen(state.me)
                    RiftTab.WORLDS -> WorldsScreen(state.friends)
                }
            }
            UserBar(state.me, viewModel, onSetPresence)
        }
    }
}

@Composable
private fun WorldsScreen(friends: List<MessengerUser>) {
    val open = friends.filter { it.activity?.hosting == true && it.activity.worldShare != false }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        item { Text("Зайти в мир можно только с компьютера.", color = RiftMuted, fontSize = 12.sp) }
        if (open.isEmpty()) item { EmptyPanel("Никто не открыл мир", "Миры друзей появятся здесь.") }
        items(open, key = { it.id ?: it.username.orEmpty() }) { friend ->
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RiftAvatar(friend.avatarUrl ?: friend.skinUrl, friend.username ?: "?", 40.dp)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(friend.username ?: "Игрок", color = RiftText)
                    val a = friend.activity
                    Text(listOfNotNull(a?.server ?: a?.build, a?.version, a?.loader).joinToString(", "), color = RiftMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RailButton(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) RiftRed else RiftPanel)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { RiftSvgIcon(icon, label, 20.dp) }
}

@Composable
private fun NavRow(icon: Int, label: String, count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RiftSvgIcon(icon, null, 18.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f), color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (count > 0) Badge(containerColor = RiftRed) { Text("$count") }
    }
}

@Composable
private fun UserBar(user: MessengerUser?, viewModel: RiftViewModel, onSetPresence: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, end = 6.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).clickable { user?.id?.let { viewModel.openProfile(it) } },
            verticalAlignment = Alignment.CenterVertically
        ) {
            RiftAvatar(url = user?.avatarUrl ?: user?.skinUrl, label = user?.username ?: "?", size = 34.dp)
            Spacer(Modifier.width(9.dp))
            Column {
                Text(user?.username ?: "Профиль", color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(statusLabel(user?.presenceStatus), color = RiftMuted, fontSize = 11.sp)
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { RiftSvgIcon(R.raw.upstream_menu_settings, "Статус и выход", 18.dp) }
            DropdownMenu(menu, { menu = false }, Modifier.background(RiftPanelRaised)) {
                listOf("online", "busy", "dnd", "offline").forEach { value ->
                    DropdownMenuItem(
                        text = { Text(statusLabel(value), color = RiftText) },
                        onClick = { menu = false; onSetPresence(value) }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Выйти", color = RiftRed) },
                    onClick = { menu = false; viewModel.signOut() }
                )
            }
        }
    }
}

@Composable
private fun PrimeScreen(user: MessengerUser?) {
    val cards = listOf(
        Triple("Свой профиль", "Обложка карточки и оформление профиля.", R.drawable.prime_profiles),
        Triple("Трансляции", "Без Prime показ экрана до 720p и 30 кадров в секунду.", R.drawable.prime_streams)
    )
    LazyColumn(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Prime", color = RiftText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                if (user?.subscription.isNullOrBlank()) "Подписку сейчас нельзя купить в приложении."
                else "Подписка: ${user?.subscription}",
                color = RiftMuted, fontSize = 13.sp
            )
        }
        items(cards) { (title, text, image) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanelSoft).padding(12.dp)) {
                Image(painterResource(image), null, Modifier.fillMaxWidth().height(120.dp))
                Text(title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(text, color = RiftMuted, fontSize = 12.sp)
            }
        }
    }
}



@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(RiftPanel)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, contentDescription = "Поиск", tint = RiftMuted, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(9.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = RiftText, fontSize = 13.sp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, color = RiftMuted, fontSize = 13.sp)
                    inner()
                }
            }
        )
        if (value.isNotEmpty()) {
            TextButton(
                onClick = { onValueChange("") },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) {
                Text("Очистить", color = RiftMuted, fontSize = 10.sp)
            }
        }
    }
}



@Composable
private fun ChatsScreen(
    state: RiftUiState,
    onOpen: (Conversation) -> Unit
) {
    var favoritesOnly by remember { mutableStateOf(false) }
    val chats = state.conversations.filter { it.type == "dm" || it.peer != null }
        .filter {
            val name = it.peer?.username ?: it.title.orEmpty()
            name.contains(state.search, ignoreCase = true)
        }
        .filter { conversation ->
            if (!favoritesOnly) true
            else state.favorites.any { id -> id.startsWith(conversation.id + ":") }
        }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (favoritesOnly) "Избранные сообщения" else "Недавние беседы",
                color = RiftMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { favoritesOnly = !favoritesOnly },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) {
                Icon(
                    Icons.Default.Star,
                    contentDescription = null,
                    tint = if (favoritesOnly) RiftRed else RiftMuted,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (favoritesOnly) "Все беседы" else "Избранное", color = RiftMuted, fontSize = 11.sp)
            }
        }

        when {
            state.loading && chats.isEmpty() -> LoadingState("Загружаем переписки…")
            chats.isEmpty() -> EmptyPanel(
                title = if (favoritesOnly) "Избранного пока нет" else "Нет бесед",
                subtitle = if (favoritesOnly) "Добавляйте сообщения в избранное из меню сообщения."
                else "Когда MC-Messenger вернёт ваши диалоги, они появятся здесь."
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)
            ) {
                items(chats, key = { it.id }) { conversation ->
                    ConversationRow(conversation = conversation, onClick = { onOpen(conversation) })
                }
            }
        }
    }
}



@Composable
private fun FriendsScreen(
    state: RiftUiState,
    onOpenProfile: (String) -> Unit,
    onMessage: (MessengerUser) -> Unit,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onAddFriend: (String) -> Unit
) {
    var filter by remember { mutableStateOf("Все") }
    var addDialog by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }

    val friends = state.friends
        .filter { (it.username ?: "").contains(state.search, ignoreCase = true) }
        .filter { filter != "В сети" || it.presenceStatus == "online" }
    val incoming = state.incomingRequests.filter {
        (it.username ?: "").contains(state.search, ignoreCase = true)
    }
    val outgoing = state.outgoingRequests.filter {
        (it.username ?: "").contains(state.search, ignoreCase = true)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("В сети", "Все", "Ожидание").forEach { item ->
                Column(
                    modifier = Modifier
                        .clickable { filter = item }
                        .padding(end = 15.dp, top = 5.dp, bottom = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        item,
                        color = if (filter == item) RiftText else RiftMuted,
                        fontSize = 12.sp,
                        fontWeight = if (filter == item) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Box(
                        Modifier.fillMaxWidth().height(2.dp)
                            .background(if (filter == item) RiftRed else Color.Transparent)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { addDialog = true },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_invite, null, 15.dp)
                Spacer(Modifier.width(5.dp))
                Text("Добавить", color = RiftRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (filter == "Ожидание") {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 18.dp)
            ) {
                item {
                    Text(
                        "Входящие: ${incoming.size}",
                        color = RiftMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
                if (incoming.isEmpty()) {
                    item { Text("Новых заявок нет.", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 5.dp)) }
                }
                items(incoming, key = { "in:" + (it.id ?: it.username.orEmpty()) }) { user ->
                    FriendRequestRow(
                        user = user,
                        incoming = true,
                        onProfile = { user.id?.let(onOpenProfile) },
                        onMessage = { onMessage(user) },
                        onAccept = { user.id?.let(onAccept) },
                        onDecline = { user.id?.let(onDecline) }
                    )
                }
                item {
                    Text(
                        "Отправленные: ${outgoing.size}",
                        color = RiftMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    )
                }
                if (outgoing.isEmpty()) {
                    item { Text("Отправленных заявок нет.", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 5.dp)) }
                }
                items(outgoing, key = { "out:" + (it.id ?: it.username.orEmpty()) }) { user ->
                    FriendRequestRow(
                        user = user,
                        incoming = false,
                        onProfile = { user.id?.let(onOpenProfile) },
                        onMessage = { onMessage(user) },
                        onAccept = {},
                        onDecline = { user.id?.let(onDecline) }
                    )
                }
            }
        } else if (friends.isEmpty()) {
            EmptyPanel(
                title = "Друзья",
                subtitle = if (state.loading) "Загружаем список…" else if (filter == "В сети") "Сейчас никто из друзей не в сети." else "Список друзей MC-Messenger пока пуст."
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 18.dp)
            ) {
                item {
                    Text(
                        (if (filter == "В сети") "Друзья в сети" else "Все друзья") + ": " + friends.size,
                        color = RiftMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    )
                }
                items(friends, key = { it.id ?: it.username.orEmpty() }) { friend ->
                    FriendRow(
                        user = friend,
                        onProfile = { friend.id?.let(onOpenProfile) },
                        onMessage = { onMessage(friend) }
                    )
                }
            }
        }
    }

    if (addDialog) {
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text("Добавить в друзья", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введи точный никнейм игрока MC-Messenger.", color = RiftMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        singleLine = true,
                        placeholder = { Text("Никнейм", color = RiftMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = RiftText,
                            unfocusedTextColor = RiftText,
                            focusedBorderColor = RiftRed,
                            unfocusedBorderColor = RiftBorder
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = username.isNotBlank() && !state.busy,
                    onClick = {
                        onAddFriend(username.trim())
                        username = ""
                        addDialog = false
                    }
                ) { Text("Отправить заявку", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { addDialog = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
private fun FriendRequestRow(
    user: MessengerUser,
    incoming: Boolean,
    onProfile: () -> Unit,
    onMessage: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RiftAvatar(url = user.avatarUrl ?: user.skinUrl, label = user.username ?: "?", size = 42.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(user.username ?: "Игрок", color = RiftText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(if (incoming) "Хочет добавить вас" else "Ожидает ответа", color = RiftMuted, fontSize = 10.sp)
        }
        if (incoming) {
            IconButton(onClick = onAccept) {
                Icon(Icons.Default.CheckCircle, contentDescription = "Принять", tint = RiftOnline, modifier = Modifier.size(20.dp))
            }
        }
        IconButton(onClick = onDecline) {
            Icon(Icons.Default.Close, contentDescription = "Отклонить", tint = RiftMuted, modifier = Modifier.size(19.dp))
        }
        IconButton(onClick = onProfile) {
            Icon(Icons.Default.Person, contentDescription = "Профиль", tint = RiftMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ServersScreen(
    state: RiftUiState,
    onOpen: (Conversation) -> Unit,
    onJoinInvite: (String) -> Unit
) {
    var joinDialog by remember { mutableStateOf(false) }
    var inviteInput by remember { mutableStateOf("") }
    val servers = state.conversations.filter { it.type != "dm" && it.peer == null }
        .filter { (it.title ?: "").contains(state.search, ignoreCase = true) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Сообщества", color = RiftMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { joinDialog = true },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_join_server, null, 15.dp)
                Spacer(Modifier.width(5.dp))
                Text("По приглашению", color = RiftRed, fontSize = 12.sp)
            }
        }
        if (servers.isEmpty()) {
            EmptyPanel(
                title = "Сообщества",
                subtitle = if (state.loading) "Загружаем сообщества…" else "Серверы и группы, доступные аккаунту, появятся здесь."
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 18.dp)
            ) {
                items(servers, key = { it.id }) { server ->
                    ConversationRow(conversation = server, onClick = { onOpen(server) })
                }
            }
        }
    }

    if (joinDialog) {
        AlertDialog(
            onDismissRequest = { joinDialog = false },
            title = { Text("Присоединиться к серверу", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Вставь ссылку или код приглашения MC-Messenger.", color = RiftMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = inviteInput,
                        onValueChange = { inviteInput = it },
                        singleLine = true,
                        placeholder = { Text("https://… или код", color = RiftMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = RiftText,
                            unfocusedTextColor = RiftText,
                            focusedBorderColor = RiftRed,
                            unfocusedBorderColor = RiftBorder
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = inviteInput.isNotBlank() && !state.busy,
                    onClick = {
                        onJoinInvite(inviteInput)
                        inviteInput = ""
                        joinDialog = false
                    }
                ) { Text("Присоединиться", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { joinDialog = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
private fun ConversationRow(
    conversation: Conversation,
    onClick: () -> Unit
) {
    val name = conversation.peer?.username ?: conversation.title ?: "Беседа"
    val avatar = conversation.peer?.avatarUrl ?: conversation.avatarUrl ?: conversation.peer?.skinUrl
    val subtitle = conversation.lastMessage?.body
        ?: if (conversation.type == "dm") "Личные сообщения" else conversation.description ?: "Сообщество"

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (avatar.isNullOrBlank() && conversation.type != "dm") {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(7.dp)).background(RiftPanelRaised),
                    contentAlignment = Alignment.Center
                ) {
                    RiftSvgIcon(R.raw.upstream_worlds, "Сообщество", 20.dp)
                }
            } else {
                RiftAvatar(url = avatar, label = name, size = 42.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    name,
                    color = RiftText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    subtitle,
                    color = RiftMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            when {
                conversation.unreadCount > 0 -> {
                    Text(
                        conversation.unreadCount.toString(),
                        color = RiftRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                conversation.peer?.presenceStatus == "online" -> {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(RiftOnline))
                }
            }
        }
        RiftDivider(Modifier.padding(start = 72.dp))
    }
}



@Composable
private fun FriendRow(
    user: MessengerUser,
    onProfile: () -> Unit,
    onMessage: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onMessage).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RiftAvatar(url = user.avatarUrl ?: user.skinUrl, label = user.username ?: "?", size = 38.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(user.username ?: "Игрок", color = RiftText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (user.verified) {
                        Spacer(Modifier.width(5.dp))
                        Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF62B7FF), modifier = Modifier.size(13.dp))
                    }
                }
                Text(statusLabel(user.presenceStatus), color = RiftMuted, fontSize = 11.sp)
            }
            IconButton(onClick = onProfile) {
                RiftSvgIcon(R.raw.upstream_more_options, "Профиль и действия", 17.dp)
            }
        }
        RiftDivider(Modifier.padding(start = 67.dp))
    }
}



@Composable
private fun ChatScreen(
    state: RiftUiState,
    viewModel: RiftViewModel,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    val conversation = state.activeConversation ?: return
    val name = conversation.peer?.username ?: conversation.title ?: "Чат"
    var draft by remember(conversation.id) { mutableStateOf("") }
    var replyTo by remember(conversation.id) { mutableStateOf<String?>(null) }
    var replyPreview by remember(conversation.id) { mutableStateOf<String?>(null) }
    var plusExpanded by remember { mutableStateOf(false) }
    var emojiExpanded by remember { mutableStateOf(false) }
    var stickerExpanded by remember { mutableStateOf(false) }
    var stickerCatalogExpanded by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var linkValue by remember(conversation.id) { mutableStateOf("") }
    var showChannels by remember { mutableStateOf(false) }
    var showMembers by remember { mutableStateOf(false) }
    var showServerRoles by remember { mutableStateOf(false) }
    var inviteValue by remember { mutableStateOf<String?>(null) }
    var forwardingMessage by remember { mutableStateOf<MessengerMessage?>(null) }
    val clipboard = LocalClipboardManager.current

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::sendAttachment)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::sendAttachment)
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::sendAttachment)
    }
    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceRecording()
        else viewModel.showError("Для записи голосового сообщения нужен доступ к микрофону.")
    }
    val callPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startDirectCall()
        else viewModel.showError("Для звонка нужен доступ к микрофону.")
    }
    var pendingVoiceChannelId by remember { mutableStateOf<String?>(null) }
    val voicePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val channelId = pendingVoiceChannelId
        pendingVoiceChannelId = null
        if (granted && channelId != null) viewModel.joinVoiceChannel(channelId)
        else if (!granted) viewModel.showError("Для голосовой комнаты нужен доступ к микрофону.")
    }

    Column(Modifier.fillMaxSize().background(RiftBg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(RiftBg).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = RiftText)
            }
            RiftAvatar(
                url = conversation.peer?.avatarUrl ?: conversation.avatarUrl ?: conversation.peer?.skinUrl,
                label = name,
                size = 37.dp
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    if (conversation.peer != null) statusLabel(conversation.peer.presenceStatus) else "Сообщество",
                    color = RiftMuted,
                    fontSize = 10.sp
                )
            }
            IconButton(
                onClick = { conversation.peer?.id?.let(onOpenProfile) },
                enabled = conversation.peer?.id != null
            ) {
                RiftSvgIcon(R.raw.upstream_show_users, "Профиль", 18.dp)
            }
            if (state.serverDetails != null) {
                IconButton(
                    onClick = { viewModel.createInvite { inviteValue = it } },
                    enabled = !state.busy
                ) {
                    RiftSvgIcon(R.raw.upstream_invite, "Пригласить", 18.dp)
                }
                IconButton(onClick = { showChannels = true }) {
                    RiftSvgIcon(R.raw.upstream_topic, "Каналы", 18.dp)
                }
                IconButton(onClick = {
                    viewModel.loadServerRoles()
                    showServerRoles = true
                }) {
                    RiftSvgIcon(R.raw.upstream_channel_settings, "Роли и права", 18.dp)
                }
                IconButton(onClick = {
                    viewModel.loadServerRoles()
                    showMembers = true
                }) {
                    RiftSvgIcon(R.raw.upstream_show_users, "Участники", 18.dp)
                }
            } else if (conversation.peer?.id != null) {
                IconButton(onClick = { callPermission.launch(Manifest.permission.RECORD_AUDIO) }) {
                    RiftSvgIcon(R.raw.upstream_call, "Позвонить", 18.dp)
                }
            }
        }
        RiftDivider()

        if (state.voice.conversationId == conversation.id && state.voice.phase != "idle") {
            RiftVoiceControlsPanel(
                state = state.voice,
                me = state.me,
                people = (state.serverDetails?.conversation?.members.orEmpty() + state.friends +
                    listOfNotNull(conversation.peer, state.me)).associateBy { it.id },
                onMute = viewModel::toggleVoiceMute,
                onSpeaker = viewModel::toggleVoiceSpeaker,
                onHangup = viewModel::hangupVoiceCall
            )
        }

        val visibleMessages = state.messages.filterNot { state.hiddenMessages.contains(it.id) }
        if (state.loading && visibleMessages.isEmpty()) {
            LoadingState("Загружаем историю…")
        } else if (visibleMessages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Начните разговор", color = RiftMuted, fontSize = 14.sp)
            }
        } else {
            val listState = rememberLazyListState()
            LaunchedEffect(conversation.id, visibleMessages.lastOrNull()?.id, visibleMessages.size) {
                if (visibleMessages.isNotEmpty()) listState.scrollToItem(visibleMessages.lastIndex)
            }
            val people = (conversation.members + state.serverDetails?.conversation?.members.orEmpty() +
                state.friends + listOfNotNull(conversation.peer, state.me))
                .distinctBy { it.id ?: it.username }
                .associateBy { it.id }
            val byId = visibleMessages.associateBy { it.id }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(visibleMessages, key = { index, message -> "${message.id}#${index}" }) { _, message ->
                    MessageRow(
                        message = message,
                        avatarUrl = people[message.senderId]?.let { it.avatarUrl ?: it.skinUrl },
                        quoted = message.replyToId?.let { byId[it] },
                        isOwn = message.senderId != null && message.senderId == state.me?.id,
                        isFavorite = state.favorites.contains(conversation.id + ":" + message.id),
                        stickers = state.stickers,
                        onFavorite = { viewModel.toggleFavorite(conversation.id + ":" + message.id) },
                        onPin = { viewModel.pinMessage(message.id, it) },
                        onDeleteForMe = { viewModel.deleteForMe(message.id) },
                        onDeleteForEveryone = { viewModel.deleteForEveryone(message.id) },
                        onForward = { forwardingMessage = message },
                        onReport = { viewModel.reportMessage(message.id, it) },
                        onReply = {
                            replyTo = message.id
                            replyPreview = message.body ?: message.attachment?.name ?: "Вложение"
                        },
                        onEdit = { viewModel.editMessage(message.id, it) },
                        onReact = { viewModel.react(message.id, it) },
                        canDeleteForEveryone = message.senderId == state.me?.id
                    )
                }
            }
        }

        if (state.isRecording) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(RiftRed))
                Spacer(Modifier.width(8.dp))
                Text("Идёт запись…", color = RiftRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                val minutes = state.recordingSeconds / 60
                val seconds = state.recordingSeconds % 60
                Text("%02d:%02d".format(minutes, seconds), color = RiftText, fontSize = 11.sp)
            }
        }

        if (replyPreview != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp)).background(RiftPanel)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(3.dp).height(30.dp).clip(CircleShape).background(RiftRed))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text("Ответ на сообщение", color = RiftRed, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(replyPreview.orEmpty(), color = RiftMuted, fontSize = 11.sp, maxLines = 1)
                }
                IconButton(onClick = { replyTo = null; replyPreview = null }) {
                    Icon(Icons.Default.Close, null, tint = RiftMuted, modifier = Modifier.size(16.dp))
                }
            }
        }

        val mentionToken = draft.substringAfterLast(' ').takeIf { it.startsWith("@") }
        val mentionQuery = mentionToken?.drop(1).orEmpty()
        val mentionCandidates = if (mentionToken == null) emptyList() else {
            (conversation.members + state.serverDetails?.conversation?.members.orEmpty() +
                state.friends + listOfNotNull(conversation.peer, state.me))
                .distinctBy { it.id ?: it.username }
                .filter { it.username?.contains(mentionQuery, ignoreCase = true) == true }
                .take(5)
        }
        if (mentionCandidates.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(6.dp)
            ) {
                Text("Упоминание", color = RiftMuted, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                mentionCandidates.forEach { user ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp))
                            .clickable {
                                val username = user.username.orEmpty()
                                draft = draft.dropLast(mentionToken?.length ?: 0) + "@$username "
                            }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RiftAvatar(user.avatarUrl ?: user.skinUrl, user.username ?: "?", 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(user.username ?: "Игрок", color = RiftText, fontSize = 12.sp)
                    }
                }
            }
        }
        if (plusExpanded || emojiExpanded || stickerExpanded) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            plusExpanded -> "Вложения"
                            emojiExpanded -> "Эмодзи"
                            else -> "Стикеры"
                        },
                        color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        plusExpanded = false; emojiExpanded = false; stickerExpanded = false
                    }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, "Закрыть", tint = RiftMuted, modifier = Modifier.size(16.dp))
                    }
                }
                when {
                    plusExpanded -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { plusExpanded = false; filePicker.launch(arrayOf("*/*")) }) { Text("Файл", color = RiftText) }
                        TextButton(onClick = { plusExpanded = false; imagePicker.launch(arrayOf("image/*")) }) { Text("Фото", color = RiftText) }
                        TextButton(onClick = { plusExpanded = false; videoPicker.launch(arrayOf("video/*")) }) { Text("Видео", color = RiftText) }
                    }
                    emojiExpanded -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("😀", "😂", "❤️", "👍", "🔥", "😎", "🎉").forEach { emoji ->
                            Text(emoji, Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable { draft += emoji; emojiExpanded = false }.padding(7.dp), fontSize = 22.sp)
                        }
                    }
                    stickerExpanded -> {
                        if (state.myStickers.isEmpty()) {
                            Text("Стикеры не найдены. Обновите каталог.", color = RiftMuted, fontSize = 12.sp)
                            TextButton(onClick = viewModel::refreshStickerInventory) { Text("Обновить", color = RiftRed) }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                state.myStickers.take(6).forEach { sticker ->
                                    Column(
                                        Modifier.clip(RoundedCornerShape(8.dp))
                                            .clickable { viewModel.sendSticker(sticker.id); stickerExpanded = false }
                                            .padding(5.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        AsyncImage(
                                            model = resolveMessengerAssetUrl(sticker.url),
                                            contentDescription = sticker.emoji,
                                            modifier = Modifier.size(42.dp),
                                            contentScale = ContentScale.Fit
                                        )
                                        Text(sticker.emoji.ifBlank { "#${sticker.id}" }, color = RiftMuted, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                        TextButton(onClick = {
                            stickerExpanded = false
                            stickerCatalogExpanded = true
                            viewModel.refreshStickerInventory()
                        }) { Text("Управление наборами…", color = RiftRed, fontSize = 12.sp) }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(RiftPanel)
                .padding(horizontal = 7.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    plusExpanded = !plusExpanded
                    emojiExpanded = false
                    stickerExpanded = false
                },
                modifier = Modifier.size(38.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_add_file, "Вложения", 20.dp)
            }

            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp),
                enabled = !state.isRecording,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = RiftText, fontSize = 14.sp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) {
                            Text(
                                "Написать $name",
                                color = RiftMuted,
                                fontSize = 13.sp
                            )
                        }
                        inner()
                    }
                }
            )

            IconButton(
                onClick = {
                    emojiExpanded = !emojiExpanded
                    plusExpanded = false
                    stickerExpanded = false
                },
                modifier = Modifier.size(36.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_composer_emoji, "Эмодзи", 19.dp)
            }
            IconButton(
                onClick = {
                    stickerExpanded = !stickerExpanded
                    plusExpanded = false
                    emojiExpanded = false
                    if (state.myStickers.isEmpty()) viewModel.refreshStickerInventory()
                },
                modifier = Modifier.size(36.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_composer_sticker, "Стикеры", 19.dp)
            }

            IconButton(
                enabled = !state.busy,
                onClick = {
                    if (state.isRecording) {
                        viewModel.stopVoiceRecording(send = true)
                    } else {
                        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.size(36.dp)
            ) {
                RiftSvgIcon(
                    R.raw.upstream_composer_microphone,
                    if (state.isRecording) "Остановить и отправить запись" else "Записать голосовое сообщение",
                    19.dp
                )
            }

            IconButton(
                onClick = { linkDialog = true },
                modifier = Modifier.size(34.dp)
            ) {
                RiftSvgIcon(R.raw.upstream_composer_link, "Добавить ссылку", 18.dp)
            }

            if (draft.isNotBlank()) IconButton(
                enabled = !state.busy && !state.isRecording,
                onClick = {
                    viewModel.sendText(draft, replyTo)
                    draft = ""
                    replyTo = null
                    replyPreview = null
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(Icons.Default.Send, contentDescription = "Отправить", tint = if (draft.isBlank()) RiftMuted else RiftRed)
            }
        }
    }

    if (showChannels) {
        ChannelPickerDialog(
            channels = state.serverDetails?.channels?.channels.orEmpty(),
            categories = state.serverDetails?.channels?.categories.orEmpty(),
            selectedChannelId = state.selectedChannelId,
            onSelect = {
                viewModel.selectChannel(it)
                showChannels = false
            },
            onJoinVoice = {
                pendingVoiceChannelId = it
                voicePermission.launch(Manifest.permission.RECORD_AUDIO)
                showChannels = false
            },
            onCreateChannel = viewModel::createServerChannel,
            onCreateCategory = viewModel::createServerCategory,
            onDismiss = { showChannels = false }
        )
    }

    if (showMembers) {
        MemberListDialog(
            members = state.serverDetails?.conversation?.members.orEmpty(),
            roles = state.serverRoles,
            moderationBusyUserId = state.moderationBusyUserId,
            onAssignRole = viewModel::assignServerRole,
            onKickMember = viewModel::kickServerMember,
            onBanMember = viewModel::banServerMember,
            onMuteMember = viewModel::muteServerMember,
            onDismiss = { showMembers = false }
        )
    }

    if (showServerRoles) {
        ServerRolesDialog(
            roles = state.serverRoles,
            busy = state.busy,
            onCreateRole = viewModel::createServerRole,
            onDeleteRole = viewModel::deleteServerRole,
            onDismiss = { showServerRoles = false }
        )
    }

    if (forwardingMessage != null) {
        ForwardMessageDialog(
            friends = state.friends,
            message = forwardingMessage!!,
            onSelect = { user ->
                forwardingMessage?.let { viewModel.forwardMessage(it, user) }
                forwardingMessage = null
            },
            onDismiss = { forwardingMessage = null }
        )
    }

    if (inviteValue != null) {
        AlertDialog(
            onDismissRequest = { inviteValue = null },
            title = { Text("Приглашение создано", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ссылка или код для приглашения на сервер:", color = RiftMuted, fontSize = 12.sp)
                    Text(inviteValue.orEmpty(), color = RiftText, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(inviteValue.orEmpty()))
                    inviteValue = null
                }) { Text("Копировать", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { inviteValue = null }) { Text("Закрыть", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }

    if (stickerCatalogExpanded) {
        AlertDialog(
            onDismissRequest = { stickerCatalogExpanded = false },
            title = { Text("Наборы стикеров", color = RiftText) },
            text = {
                if (state.stickerCatalog.isEmpty()) {
                    Text("Каталог пока недоступен или в нём нет наборов.", color = RiftMuted, fontSize = 12.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(state.stickerCatalog, key = { it.pack }) { pack ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(RiftPanelRaised)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (pack.cover?.url?.isNotBlank() == true) {
                                    AsyncImage(
                                        model = pack.cover.url,
                                        contentDescription = pack.name,
                                        modifier = Modifier.size(36.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                } else {
                                    RiftSvgIcon(R.raw.upstream_sticker, null, 28.dp)
                                }
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(pack.name.ifBlank { pack.pack }, color = RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${pack.count} стикеров", color = RiftMuted, fontSize = 10.sp)
                                }
                                TextButton(
                                    onClick = { viewModel.toggleStickerPack(pack.pack, !pack.owned) },
                                    enabled = !state.busy
                                ) {
                                    Text(if (pack.owned) "Убрать" else "Добавить", color = if (pack.owned) RiftMuted else RiftRed, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { stickerCatalogExpanded = false }) {
                    Text("Готово", color = RiftRed)
                }
            },
            containerColor = RiftPanel
        )
    }

    if (linkDialog) {
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text("Добавить ссылку", color = RiftText) },
            text = {
                OutlinedTextField(
                    value = linkValue,
                    onValueChange = { linkValue = it },
                    singleLine = true,
                    placeholder = { Text("https://…", color = RiftMuted) },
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
                    enabled = linkValue.isNotBlank(),
                    onClick = {
                        val value = linkValue.trim()
                        draft = if (draft.isBlank()) value else draft.trimEnd() + " " + value
                        linkValue = ""
                        linkDialog = false
                    }
                ) { Text("Вставить", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { linkDialog = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: MessengerMessage,
    avatarUrl: String?,
    quoted: MessengerMessage?,
    isOwn: Boolean,
    isFavorite: Boolean,
    stickers: List<MessengerSticker>,
    onFavorite: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: () -> Unit,
    onForward: () -> Unit,
    onReport: (String) -> Unit,
    onReply: () -> Unit,
    onPin: (Boolean) -> Unit,
    onEdit: (String) -> Unit,
    onReact: (String) -> Unit,
    canDeleteForEveryone: Boolean
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var editDialog by remember { mutableStateOf(false) }
    var reportDialog by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }
    var editText by remember(message.id) { mutableStateOf(message.body.orEmpty()) }
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val stickerId = Regex("^\\[\\[sticker:(\\d+)]]$").matchEntire(message.body.orEmpty())
        ?.groupValues?.getOrNull(1)?.toIntOrNull()
    val sticker = stickerId?.let { id -> stickers.firstOrNull { it.id == id } }
    val time = message.createdAt?.let {
        runCatching { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(it)) }.getOrNull()
    }.orEmpty()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = { }, onLongClick = { menuExpanded = true })
            .padding(vertical = 6.dp)
    ) {
    RiftAvatar(url = avatarUrl, label = message.senderUsername ?: "?", size = 40.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        if (quoted != null) {
            Text(
                (quoted.senderUsername ?: "Игрок") + ": " + quoted.body.orEmpty(),
                color = RiftMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                message.senderUsername ?: if (isOwn) "Вы" else "Игрок",
                color = RiftText,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            Spacer(Modifier.width(7.dp))
            Text(time, color = RiftMuted, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            if (message.pinned) {
                RiftSvgIcon(R.raw.upstream_pin, "Закреплено", 14.dp)
                Spacer(Modifier.width(5.dp))
            }
            if (isFavorite) {
                Box(
                    Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(RiftBlue),
                    contentAlignment = Alignment.Center
                ) {
                    RiftSvgIcon(R.raw.upstream_forward, null, 13.dp)
                }
            }
        }

        if (message.deleted) {
            Text("Сообщение удалено", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        } else if (sticker != null) {
            if (sticker.kind == "lottie") {
                val composition by rememberLottieComposition(LottieCompositionSpec.Url(resolveMessengerAssetUrl(sticker.url)))
                LottieAnimation(
                    composition = composition,
                    iterations = LottieConstants.IterateForever,
                    modifier = Modifier.padding(top = 6.dp).size(148.dp)
                )
            } else {
                AsyncImage(
                    model = resolveMessengerAssetUrl(sticker.url),
                    contentDescription = sticker.emoji.ifBlank { "Стикер" },
                    modifier = Modifier.padding(top = 6.dp).size(148.dp),
                    contentScale = ContentScale.Fit
                )
            }
        } else if (!message.body.isNullOrBlank()) {
            Text(
                message.body.orEmpty(),
                color = RiftText,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }

        message.attachment?.let { attachment ->
            val attachmentUrl = resolveMessengerAssetUrl(attachment.url)
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (attachment.mime?.startsWith("image/") == true && attachmentUrl.isNotBlank()) {
                    AsyncImage(
                        model = attachmentUrl,
                        contentDescription = attachment.name ?: "Изображение",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { runCatching { uriHandler.openUri(attachmentUrl) } },
                        contentScale = ContentScale.Fit
                    )
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised)
                        .clickable(enabled = attachmentUrl.isNotBlank()) {
                            runCatching { uriHandler.openUri(attachmentUrl) }
                        }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RiftSvgIcon(R.raw.upstream_add_file, null, 20.dp)
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(attachment.name ?: "Вложение", color = RiftText, fontSize = 12.sp, maxLines = 1)
                        Text(attachment.mime ?: "Файл", color = RiftMuted, fontSize = 10.sp)
                    }
                }
            }
        }

        if (message.reactions.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                message.reactions.forEach { reaction ->
                    Surface(
                        color = if (reaction.me) Color(0xFF343A4A) else RiftPanelRaised,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onReact(reaction.emoji) }
                    ) {
                        Text(
                            reaction.emoji + " " + reaction.count,
                            color = RiftText,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        if (menuExpanded) {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                    .background(RiftPanel).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("❤️", "👍", "😂", "🔥", "😎", "🎉").forEach { emoji ->
                        Text(
                            emoji,
                            Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                menuExpanded = false
                                onReact(emoji)
                            }.padding(8.dp),
                            fontSize = 20.sp
                        )
                    }
                    IconButton(onClick = { menuExpanded = false }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, "Закрыть", tint = RiftMuted)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { menuExpanded = false; onReply() }) { Text("Ответить", color = RiftText) }
                    TextButton(onClick = { menuExpanded = false; onForward() }) { Text("Переслать", color = RiftText) }
                    TextButton(onClick = { menuExpanded = false; onPin(!message.pinned) }) {
                        Text(if (message.pinned) "Открепить" else "Закрепить", color = RiftText)
                    }
                    TextButton(onClick = { menuExpanded = false; onFavorite() }) {
                        Text(if (isFavorite) "Убрать из избранного" else "В избранное", color = RiftText)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        menuExpanded = false
                        clipboard.setText(AnnotatedString(message.body.orEmpty()))
                    }) { Text("Копировать текст", color = RiftText) }
                    TextButton(onClick = {
                        menuExpanded = false
                        clipboard.setText(AnnotatedString(message.id))
                    }) { Text("Копировать ID", color = RiftText) }
                    if (canDeleteForEveryone && !message.deleted) {
                        TextButton(onClick = { menuExpanded = false; editDialog = true }) { Text("Изменить", color = RiftText) }
                        TextButton(onClick = { menuExpanded = false; onDeleteForEveryone() }) { Text("Удалить", color = RiftRed) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { menuExpanded = false; onDeleteForMe() }) { Text("Удалить у меня", color = RiftRed) }
                    if (!isOwn && !message.deleted) {
                        TextButton(onClick = { menuExpanded = false; reportDialog = true }) {
                            Text("Пожаловаться", color = RiftRed)
                        }
                    }
                }
            }
        }
    }

    }

    if (editDialog) {
        AlertDialog(
            onDismissRequest = { editDialog = false },
            title = { Text("Изменить сообщение", color = RiftText) },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = RiftText,
                        unfocusedTextColor = RiftText,
                        focusedBorderColor = RiftRed,
                        unfocusedBorderColor = RiftBorder
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { editDialog = false; onEdit(editText) }) {
                    Text("Сохранить", color = RiftRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { editDialog = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
    if (reportDialog) {
        AlertDialog(
            onDismissRequest = { reportDialog = false },
            title = { Text("Сообщить о нарушении", color = RiftText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Опиши, что именно нарушает правила.", color = RiftMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = reportReason,
                        onValueChange = { reportReason = it.take(500) },
                        placeholder = { Text("Причина жалобы", color = RiftMuted) },
                        minLines = 3,
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = RiftText,
                            unfocusedTextColor = RiftText,
                            focusedBorderColor = RiftRed,
                            unfocusedBorderColor = RiftBorder
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = reportReason.isNotBlank(),
                    onClick = {
                        reportDialog = false
                        onReport(reportReason.trim())
                        reportReason = ""
                    }
                ) { Text("Отправить", color = RiftRed) }
            },
            dismissButton = {
                TextButton(onClick = { reportDialog = false }) { Text("Отмена", color = RiftMuted) }
            },
            containerColor = RiftPanel
        )
    }
}

@Composable
private fun ForwardMessageDialog(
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
private fun ProfileScreen(
    user: MessengerUser,
    isOwnProfile: Boolean,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onSignOut: () -> Unit,
    onAddFriend: (String) -> Unit
) {
    var section by remember { mutableStateOf(0) }
    var requested by remember(user.id) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize().background(RiftBg)) {
        item {
            Box(Modifier.fillMaxWidth().height(190.dp)) {
                Box(Modifier.fillMaxWidth().height(150.dp).background(RiftRed.copy(alpha = 0.3f))) {
                    if (!user.bannerUrl.isNullOrBlank()) {
                        AsyncImage(user.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
                IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White) }
                Box(Modifier.align(Alignment.BottomStart).padding(start = 18.dp).clip(RoundedCornerShape(14.dp)).background(RiftBg).padding(5.dp)) {
                    RiftAvatar(user.avatarUrl ?: user.skinUrl, user.username ?: "?", 80.dp)
                }
            }
            Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(user.username ?: "Игрок", color = RiftText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(statusLabel(user.presenceStatus), color = RiftMuted, fontSize = 13.sp)
                if (user.badges.isNotEmpty()) Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    user.badges.forEach {
                        Text(it, Modifier.clip(RoundedCornerShape(8.dp)).background(RiftPanelRaised).padding(8.dp), color = RiftText, fontSize = 11.sp)
                    }
                }
                if (isOwnProfile) {
                    Button(onSignOut, Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onMessage, Modifier.weight(1f)) { Text("Написать") }
                        TextButton(
                            enabled = !requested && user.username != null,
                            onClick = { user.username?.let(onAddFriend); requested = true }
                        ) { Text(if (requested) "Заявка отправляется" else "В друзья") }
                    }
                }
                Row {
                    listOf("Основное", "Ссылки").forEachIndexed { index, name ->
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                .background(if (section == index) RiftPanelRaised else Color.Transparent)
                                .clickable { section = index }.padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(name, color = if (section == index) RiftText else RiftMuted) }
                    }
                }
                if (section == 0) {
                    if (!user.bio.isNullOrBlank()) Text(user.bio, color = RiftText)
                    ProfileDetail("Статус", statusLabel(user.presenceStatus))
                    user.provider?.let { ProfileDetail("Аккаунт", it) }
                    user.subscription?.let { ProfileDetail("Подписка", it) }
                } else {
                    val links = user.links.orEmpty().filterValues { !it.isNullOrBlank() }
                    if (links.isEmpty()) Text("Ссылок пока нет.", color = RiftMuted)
                    links.forEach { (label, url) ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel)
                                .clickable {
                                    val value = url.orEmpty()
                                    runCatching { uriHandler.openUri(if (value.startsWith("http")) value else "https://$value") }
                                }.padding(14.dp)
                        ) {
                            Text(label, color = RiftText, fontWeight = FontWeight.SemiBold)
                            Text(url.orEmpty(), color = RiftMuted, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
            user.id?.let { UserPosts(it) }
        }
    }
}

@Composable
private fun ChannelPickerDialog(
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
private fun ServerRolesDialog(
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
private fun MemberListDialog(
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
private fun RiftSvgIcon(resource: Int, description: String?, size: androidx.compose.ui.unit.Dp) {
    AsyncImage(
        model = resource,
        contentDescription = description,
        modifier = Modifier.size(size),
        contentScale = ContentScale.Fit
    )
}

@Composable
private fun RiftVoiceControlsPanel(
    state: MessengerVoiceUiState,
    me: MessengerUser?,
    people: Map<String?, MessengerUser>,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onHangup: () -> Unit
) {
    val others = if (state.phase == "voice") {
        state.participants.filter { it.userId != me?.id }.map { it.userId to it.username }
    } else listOf(state.peerId.orEmpty() to state.peerName)
    val tiles = listOf(me?.id.orEmpty() to (me?.username ?: "Вы")) + others
    Column(Modifier.fillMaxWidth().background(Color(0xFF101114)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            when (state.phase) {
                "outgoing" -> "Вызываем…"
                "connecting" -> "Соединяемся…"
                "voice" -> "Голосовой канал"
                else -> "Разговор"
            },
            color = RiftMuted, fontSize = 12.sp
        )
        Row(
            Modifier.padding(vertical = 10.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            tiles.forEach { (id, name) ->
                val user = people[id]
                Column(
                    Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    RiftAvatar(user?.avatarUrl ?: user?.skinUrl, name.ifBlank { "?" }, 52.dp)
                    Text(name.ifBlank { "Игрок" }, color = RiftText, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CallButton(if (state.muted) R.raw.upstream_voice_mic_muted else R.raw.upstream_voice_mic, "Микрофон", RiftPanelRaised, onMute)
            CallButton(if (state.speakerphone) R.raw.upstream_voice_sound else R.raw.upstream_voice_sound_muted, "Динамик", RiftPanelRaised, onSpeaker)
            CallButton(R.raw.upstream_voice_call_end, "Завершить", Color(0xFFC83234), onHangup)
        }
        state.error?.let { Text(it, color = RiftRed, fontSize = 11.sp) }
    }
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
