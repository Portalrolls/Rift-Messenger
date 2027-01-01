package app.rift.messenger

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rift.messenger.auth.ElySignIn
import app.rift.messenger.data.Edge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Экран входа: Microsoft и Ely.by, выбор входа к серверу (Москва / Европа). */
@Composable
internal fun SignInView(
    busy: Boolean,
    error: String?,
    onMicrosoft: () -> Unit,
    onEly: (accessToken: String, skinUrl: String?, refreshToken: String?) -> Unit,
    onError: (String) -> Unit,
    onDismissError: () -> Unit,
    savedAccounts: @Composable () -> Unit = {},
) {
    var elyOpen by remember { mutableStateOf(false) }
    var elyBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ping by produceState<Pair<Long?, Long?>>(null to null, Edge.route) {
        value = withContext(Dispatchers.IO) { Edge.probe("ru") to Edge.probe("eu") }
    }
    Box(Modifier.fillMaxSize().background(RiftBg)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(56.dp))
            Box(Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B1C20)), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.size(84.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text("Rift Messenger", color = RiftText, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Друзья, серверы и чаты MC-Messenger в телефоне. Войдите тем же аккаунтом, что и в игре.",
                color = RiftMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(32.dp))

            ProviderButton("icons/microsoft.svg", "Войти через Microsoft", Color(0xFF2B2D31), enabled = !busy && !elyBusy, onClick = onMicrosoft)
            Spacer(Modifier.height(10.dp))
            ProviderButton("icons/elyby.svg", "Войти через Ely.by", Color(0xFF1F6F4A), enabled = !busy && !elyBusy) { elyOpen = true }

            if (busy || elyBusy) {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = RiftRed, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Входим…", color = RiftMuted, fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(20.dp))
            savedAccounts()
            Spacer(Modifier.height(16.dp))
            Text("ПОДКЛЮЧЕНИЕ", color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(3.dp)) {
                Edge.Route.entries.forEach { r ->
                    val on = Edge.route == r
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) RiftPanelRaised else Color.Transparent)
                        .clickable { Edge.choose(r) }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                        Text(if (r == Edge.Route.AUTO) "Авто" else r.title, color = if (on) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Сейчас: ${Edge.label}\nМосква: ${ping.first?.let { "$it мс" } ?: "—"} · Европа: ${ping.second?.let { "$it мс" } ?: "—"}",
                color = RiftFaint, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(28.dp))
        }
        if (error != null) {
            AlertDialog(onDismissRequest = onDismissError, containerColor = RiftPanel,
                title = { Text("Не удалось войти", color = RiftText) }, text = { Text(error, color = RiftMuted) },
                confirmButton = { TextButton(onClick = onDismissError) { Text("Понятно", color = RiftRed) } })
        }
    }
    if (elyOpen) {
        val state = remember { ElySignIn.newState() }
        Dialog(onDismissRequest = { elyOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(RiftBg).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { elyOpen = false }) { McIcon("icons/close.svg", 18.dp, tint = RiftText, description = "Закрыть") }
                    McIcon("icons/elyby.svg", 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Вход через Ely.by", color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).also { web ->
                            ElySignIn.setup(web, state,
                                onCode = { code ->
                                    elyOpen = false
                                    elyBusy = true
                                    scope.launch {
                                        runCatching { ElySignIn.exchange(code) }
                                            .onSuccess { onEly(it.accessToken, it.skinUrl, it.refreshToken) }
                                            .onFailure { onError(it.message ?: "Не удалось войти через Ely.by.") }
                                        elyBusy = false
                                    }
                                },
                                onError = { msg -> elyOpen = false; onError(msg) })
                        }
                    },
                    onRelease = { it.destroy() }
                )
            }
        }
    }
}

@Composable
private fun ProviderButton(icon: String, label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) color else color.copy(alpha = 0.5f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        McIcon(icon, 20.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
