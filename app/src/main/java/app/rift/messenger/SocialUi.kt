package app.rift.messenger

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Режим «Undefined Social»: тот же клиент, но с нижней панелью вкладок,
 * как в их мобильной сборке — Лента, Pixi, Чаты, Меню, Профиль.
 */
internal object SocialTab {
    const val FEED = "feed"
    const val PIXI = "pixi"
    const val CHATS = "chats"
    const val MENU = "menu"
    const val PROFILE = "profile"
}

@Composable
internal fun SocialBottomBar(tab: String, unread: Int, state: RiftUiState, onTab: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)).background(RiftPanel)
        .navigationBarsPadding().height(62.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SocialTabItem(tab == SocialTab.FEED, { onTab(SocialTab.FEED) }) { tint -> McIcon("tabs/home.svg", 26.dp, tint = tint, description = "Лента") }
        SocialTabItem(tab == SocialTab.PIXI, { onTab(SocialTab.PIXI) }) { tint -> McIcon("tabs/ai.svg", 26.dp, tint = tint, description = "Pixi") }
        SocialTabItem(tab == SocialTab.CHATS, { onTab(SocialTab.CHATS) }, badge = unread) { tint -> McIcon("tabs/chats.svg", 26.dp, tint = tint, description = "Чаты") }
        SocialTabItem(tab == SocialTab.MENU, { onTab(SocialTab.MENU) }) { tint ->
            androidx.compose.foundation.Canvas(Modifier.size(26.dp)) {
                val w = size.width; val sw = w * 0.15f
                listOf(0.24f, 0.5f, 0.76f).forEach { y ->
                    drawLine(tint, Offset(w * 0.12f, size.height * y), Offset(w * 0.88f, size.height * y), sw, StrokeCap.Round)
                }
            }
        }
        SocialTabItem(tab == SocialTab.PROFILE, { onTab(SocialTab.PROFILE) }) { _ ->
            FaceAvatar(state.me, 28.dp, showStatus = true)
        }
    }
}

@Composable
private fun RowScope.SocialTabItem(selected: Boolean, onClick: () -> Unit, badge: Int = 0, icon: @Composable (androidx.compose.ui.graphics.Color) -> Unit) {
    val tint = if (selected) RiftBlue else RiftMuted
    val bar by animateDpAsState(if (selected) 22.dp else 0.dp, tween(if (RiftPrefs.animations) 180 else 0), label = "bar")
    Column(Modifier.weight(1f).fillMaxHeight().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box {
            icon(tint)
            if (badge > 0) Box(Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 4.dp).clip(CircleShape).background(RiftDnd)
                .padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(if (badge > 99) "99+" else badge.toString(), color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.width(bar).height(3.dp).clip(RoundedCornerShape(2.dp)).background(RiftBlue))
    }
}

@Composable
internal fun SocialFeedHeader() {
    Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Посты сообщества", color = RiftText, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}

/** Меню: всё, что в обычном режиме лежит на левой колонке. */
@Composable
internal fun SocialMenu(state: RiftUiState, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Меню", color = RiftText, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 8.dp))
        val friendsReq = state.incomingRequests.size
        SocialMenuRow("newchatV2/friend.svg", "Друзья", if (friendsReq > 0) friendsReq.toString() else null) { onPick("friends") }
        SocialMenuRow("newchatV2/invites.svg", "Приглашения", null) { onPick("invites") }
        SocialMenuRow("newchatV2/explore-servers.svg", "Обзор серверов", null) { onPick("discover") }
        SocialMenuRow("tabs/news.svg", "Новости", null) { onPick("news") }
        SocialMenuRow("tabs/modscatalog.svg", "Каталог модов", null) { onPick("mods") }
        SocialMenuRow("tabs/skins.svg", "Скины", null) { onPick("skins") }
        HorizontalDivider(color = RiftBorder, modifier = Modifier.padding(vertical = 4.dp))
        SocialMenuRow("newchatV2/settings.svg", "Настройки", null) { onPick("settings") }
    }
}

@Composable
private fun SocialMenuRow(icon: String, label: String, badge: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        McIcon(icon, 20.dp, tint = RiftText)
        Spacer(Modifier.width(14.dp))
        Text(label, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (badge != null) Box(Modifier.clip(CircleShape).background(RiftDnd).padding(horizontal = 7.dp, vertical = 1.dp)) {
            Text(badge, color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(6.dp))
        Text("›", color = RiftFaint, fontSize = 18.sp)
    }
}
