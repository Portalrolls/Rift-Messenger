package app.rift.messenger

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun rememberSocial(userId: String?): UserSocial? {
    val users by Social.users.collectAsState()
    LaunchedEffect(userId) { if (userId != null) runCatching { Social.loadUser(userId) } }
    return userId?.let { users[it] }
}

@Composable
private fun Banner(user: MessengerUser, social: UserSocial?, height: androidx.compose.ui.unit.Dp) {
    val url = resolveMessengerAssetUrl(social?.bannerUrl ?: user.bannerUrl)
    Box(Modifier.fillMaxWidth().height(height).background(RiftRed.copy(alpha = 0.35f))) {
        if (url.isNotBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun BadgeRow(social: UserSocial?) {
    val badges = social?.badges.orEmpty()
    if (badges.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        badges.forEach { b ->
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(RiftPanelRaised).padding(5.dp), contentAlignment = Alignment.Center) {
                AsyncImage(b.assetUrl, b.label, Modifier.fillMaxSize())
            }
        }
    }
}

/** Всплывающая карточка профиля (клик по нику/лицу). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileCardSheet(
    userId: String,
    state: RiftUiState,
    viewModel: RiftViewModel,
    onDismiss: () -> Unit,
) {
    val cached = state.person(userId)
    val loaded by produceState(cached, userId) { value = viewModel.fetchProfile(userId) ?: cached }
    val user = loaded ?: cached ?: MessengerUser(id = userId)
    val social = rememberSocial(userId)
    val tag = remember(social) { Social.visibleTag(userId) }
    val isMe = userId == state.me?.id
    val isFriend = state.friends.any { it.id == userId }
    val outgoing = state.outgoingRequests.any { it.id == userId }
    val shared = state.conversations.filter { c -> c.isServer && c.members.any { it.id == userId } }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = RiftPanel, dragHandle = null, contentWindowInsets = { WindowInsets.navigationBars }) {
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            Box {
                Banner(user, social, 110.dp)
                Box(Modifier.padding(start = 14.dp, top = 70.dp).clip(RoundedCornerShape(16.dp)).background(RiftPanel).padding(4.dp)) {
                    FaceAvatar(user, 72.dp, showStatus = true)
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NameLine(user, user.shownName, fontSize = 19.sp, showTag = false, modifier = Modifier.weight(1f))
                    tag?.let { TagChip(it, large = true) }
                }
                Text("@" + (user.username ?: user.shownName), color = RiftMuted, fontSize = 13.sp)
                BadgeRow(social)
                val bio = social?.bio ?: user.bio
                if (!bio.isNullOrBlank()) Text(bio, color = RiftText, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp), maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                PillButton("Открыть полный профиль", modifier = Modifier.fillMaxWidth()) { onDismiss(); viewModel.openProfile(userId) }
                if (!isMe) {
                    Spacer(Modifier.height(6.dp))
                    PillButton("Написать", modifier = Modifier.fillMaxWidth()) { onDismiss(); viewModel.openDirectMessage(user) }
                    if (!isFriend && !user.isBot) {
                        Spacer(Modifier.height(6.dp))
                        if (outgoing) PillButton("Отменить заявку", modifier = Modifier.fillMaxWidth()) { viewModel.declineFriendRequest(userId) }
                        else PillButton("Добавить в друзья", primary = true, modifier = Modifier.fillMaxWidth()) { user.username?.let(viewModel::sendFriendRequest) }
                    }
                }
                if (shared.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(RiftPanelSoft).clickable { onDismiss(); viewModel.openConversation(shared.first()) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ImageAvatar(resolveMessengerAssetUrl(shared.first().avatarUrl), shared.first().title ?: "", 22.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(pluralServers(shared.size), color = RiftText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("›", color = RiftMuted, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

private fun pluralServers(n: Int): String {
    val m10 = n % 10; val m100 = n % 100
    val word = when { m10 == 1 && m100 != 11 -> "общий сервер"; m10 in 2..4 && m100 !in 12..14 -> "общих сервера"; else -> "общих серверов" }
    return "$n $word"
}

/** Полный профиль: баннер, бейджи, «Основное»/«Ссылки», посты. */
@Composable
internal fun FullProfileScreen(
    user: MessengerUser,
    state: RiftUiState,
    viewModel: RiftViewModel,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val social = rememberSocial(user.id)
    val tag = remember(social) { Social.visibleTag(user.id) }
    val isMe = user.id == state.me?.id
    var tab by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    if (editing) { ProfileEditorScreen(state, onClose = { editing = false }); return }
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize().background(RiftBg).verticalScroll(rememberScrollState())) {
        Box {
            Banner(user, social, 150.dp)
            IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(4.dp).clip(CircleShape).background(Color(0x66000000))) {
                McIcon("icons/back.svg", 20.dp, tint = Color.White, description = "Назад")
            }
            Box(Modifier.padding(start = 16.dp, top = 105.dp).clip(RoundedCornerShape(18.dp)).background(RiftBg).padding(5.dp)) {
                FaceAvatar(user, 84.dp, showStatus = true)
            }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameLine(user, user.shownName, fontSize = 21.sp, showTag = false, modifier = Modifier.weight(1f))
                tag?.let { TagChip(it, large = true) }
            }
            Text("@" + (user.username ?: user.shownName), color = RiftMuted, fontSize = 13.sp)
            BadgeRow(social)
            Spacer(Modifier.height(10.dp))
            if (!isMe) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Написать", primary = true, modifier = Modifier.weight(1f)) { onBack(); viewModel.openDirectMessage(user) }
                if (state.friends.none { it.id == user.id } && !user.isBot) PillButton("В друзья", modifier = Modifier.weight(1f)) { user.username?.let(viewModel::sendFriendRequest) }
                PillButton("⋯") { menu = true }
            } else PillButton("Настроить свой профиль", primary = true, modifier = Modifier.fillMaxWidth()) { editing = true }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(3.dp)) {
                listOf("Основное", "Ссылки").forEachIndexed { i, label ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent).clickable { tab = i }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(label, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (tab == 0) {
                val bio = social?.bio ?: user.bio
                if (!bio.isNullOrBlank()) Text(bio, color = RiftText, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                InfoLine("Статус", user.statusText?.takeIf { it.isNotBlank() } ?: presenceLabel(user), dot = presenceColor(user))
                val a = user.activity
                InfoLine("Сейчас играет в", when {
                    a == null -> "Не в игре"
                    !a.server.isNullOrBlank() -> a.server + (a.version?.let { " · $it" } ?: "")
                    a.hosting -> "Мир по сети" + (a.version?.let { " · $it" } ?: "")
                    !a.build.isNullOrBlank() -> a.build
                    else -> a.status ?: "Не в игре"
                })
                user.marker?.takeIf { it.isNotBlank() }?.let { InfoLine("Маркер", "$it · цвет в игре", dot = parseColor(it, RiftMuted)) }
                val provider = when (user.provider) { "ely" -> "Ely.by"; "bot" -> "Бот"; else -> "Microsoft" }
                InfoLine("Аккаунт", provider + (user.uuid?.let { " · " + it.take(10) + "…" } ?: ""))
                if (user.createdAt > 0) InfoLine("В чате с", SimpleDateFormat("dd.MM.yyyy", Locale("ru")).format(Date(user.createdAt)))
            } else {
                val links = (social?.links.orEmpty() + user.links.orEmpty().filterValues { !it.isNullOrBlank() }.mapValues { it.value!! })
                val named = buildMap {
                    putAll(links)
                    if (!containsKey("namemc") && !user.username.isNullOrBlank() && user.provider != "ely") put("namemc", "https://namemc.com/profile/${user.username}")
                }
                if (named.isEmpty()) EmptyState("Ссылок нет")
                named.forEach { (kind, url) ->
                    val icon = when (kind.lowercase()) { "youtube" -> "profile-links/youtube.png"; "telegram" -> "profile-links/telegram.png"; "namemc" -> "profile-links/namemc-touch.png"; else -> null }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanel).clickable { runCatching { uri.openUri(url) } }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (icon != null) AsyncImage(mcAsset(icon), kind, Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)))
                        else McIcon("newchatV2/MessageTypeBar/link.svg", 22.dp, tint = RiftMuted)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(kind.replaceFirstChar { it.uppercase() }, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(url, color = RiftMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            SectionLabel("ПОСТЫ")
        }
        user.id?.let { UserPosts(it, onOpenProfile) }
        Spacer(Modifier.height(24.dp))
    }
    if (menu) MemberActions(user, state, viewModel, onOpenProfile) { menu = false }
}

@Composable
private fun InfoLine(label: String, value: String, dot: Color? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = RiftMuted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(6.dp)) }
            Text(value, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        HorizontalDivider(Modifier.padding(top = 6.dp), color = RiftBorder)
    }
}
