package app.rift.messenger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** «Тема» и «Фон» в настройках внешнего вида. */
@Composable
internal fun ThemeAndWallpaper(onError: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Тема", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dark" to "Тёмная", "light" to "Светлая", "oled" to "OLED").forEach { (k, label) ->
                val on = RiftPrefs.theme == k
                val pal = when (k) { "light" -> PaletteLight; "oled" -> PaletteOled; else -> PaletteDark }
                Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .border(if (on) 2.dp else 1.dp, if (on) RiftRed else RiftBorder, RoundedCornerShape(10.dp))
                    .clickable { RiftPrefs.pickTheme(k) }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Color(pal.bg))) {
                        Box(Modifier.padding(6.dp).fillMaxWidth(0.6f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(androidx.compose.ui.graphics.Color(pal.raised)))
                        Box(Modifier.align(Alignment.BottomStart).padding(6.dp).fillMaxWidth(0.4f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(RiftRed))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(label, color = if (on) RiftText else RiftMuted, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val kind = Wallpapers.importCustom(context, uri)
            if (kind == null) onError(tr("Не удалось прочитать выбранный файл.")) else { RiftPrefs.pickWallpaper(""); RiftPrefs.pickWallpaper(kind) }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Фон", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Фон виден за интерфейсом с размытием, как в MC-Messenger.", color = RiftMuted, fontSize = 12.sp, lineHeight = 16.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WallTile("Без фона", RiftPrefs.wallpaper.isEmpty(), null) { RiftPrefs.pickWallpaper("") }
            Wallpapers.builtin.forEachIndexed { i, id ->
                val bmp = remember(id) { Wallpapers.loadBitmap(context, id) }
                WallTile("${i + 1}", RiftPrefs.wallpaper == id, bmp) { RiftPrefs.pickWallpaper(id) }
            }
            val custom = RiftPrefs.wallpaper == "img" || RiftPrefs.wallpaper == "video"
            val customBmp = remember(RiftPrefs.wallpaper) { if (RiftPrefs.wallpaper == "img") Wallpapers.loadBitmap(context, "img") else null }
            WallTile("Свой фон", custom, customBmp, plus = !custom) { pick.launch(arrayOf("image/*", "video/*")) }
        }
        if (RiftPrefs.wallpaper.isNotEmpty())
            ToggleRow("Размытие фона", null, RiftPrefs.wallpaperBlur) { RiftPrefs.pickWallpaperBlur(it) }
    }
}

@Composable
private fun WallTile(label: String, on: Boolean, bmp: androidx.compose.ui.graphics.ImageBitmap?, plus: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised)
            .border(if (on) 2.dp else 1.dp, if (on) RiftRed else RiftBorder, RoundedCornerShape(10.dp)).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else if (plus) Text("+", color = RiftMuted, fontSize = 22.sp)
            else Text("—", color = RiftFaint, fontSize = 16.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = if (on) RiftText else RiftMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 64.dp))
    }
}

/** Аккаунты Microsoft и Ely.by на устройстве с переключением без повторного входа. */
@Composable
internal fun AccountsSection(state: RiftUiState, viewModel: RiftViewModel) {
    val accounts = remember(state.me?.id) { viewModel.savedAccounts() }
    var forget by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val list = remember(accounts, tick) { viewModel.savedAccounts() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(vertical = 6.dp)) {
        Text("Аккаунты Microsoft и Ely.by на этом устройстве. Переключение без повторного входа.", color = RiftMuted, fontSize = 12.sp,
            lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        list.forEach { a ->
            val current = a.id == state.me?.id
            val user = state.people[a.id] ?: if (current) state.me else null
            Row(Modifier.fillMaxWidth().pressable(onClick = { if (!current) viewModel.switchAccount(a.id) }, onLongClick = { if (!current) forget = a.id })
                .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceAvatar(user, 36.dp, name = a.name)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name.ifBlank { user?.shownName.orEmpty() }, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (a.provider == "ely") "Ely.by" else "Microsoft", color = RiftMuted, fontSize = 12.sp)
                }
                if (current) Text("Текущий", color = RiftRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                else Text("Переключиться", color = RiftMuted, fontSize = 12.sp)
            }
        }
        Row(Modifier.fillMaxWidth().clickable { viewModel.addAccount() }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, RiftBorder, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Text("+", color = RiftMuted, fontSize = 18.sp)
            }
            Spacer(Modifier.width(10.dp))
            Text("Добавить аккаунт", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    forget?.let { id ->
        ConfirmDialog(tr("Удалить из списка"), list.firstOrNull { it.id == id }?.name.orEmpty(), tr("Удалить"),
            onConfirm = { viewModel.forgetAccount(id); forget = null; tick++ }, onDismiss = { forget = null })
    }
}

/** Сохранённые аккаунты на экране входа: можно вернуться, не входя заново. */
@Composable
internal fun SavedAccountsOnSignIn(viewModel: RiftViewModel) {
    val list = remember { viewModel.savedAccounts() }
    if (list.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).padding(vertical = 6.dp)) {
        SectionLabel("Аккаунты", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        list.forEach { a ->
            Row(Modifier.fillMaxWidth().clickable { viewModel.switchAccount(a.id) }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceAvatar(null, 32.dp, name = a.name)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(if (a.provider == "ely") "Ely.by" else "Microsoft", color = RiftMuted, fontSize = 12.sp)
                }
                Text("Переключиться", color = RiftRed, fontSize = 12.sp)
            }
        }
    }
}
