package app.rift.messenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val RiftBackground = Color(0xFF090A0E)
private val RiftSurface = Color(0xFF14161D)
private val RiftMuted = Color(0xFF858A98)
private val RiftRed = Color(0xFFE3424F)
private val RiftText = Color(0xFFF4F5F8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RiftApp() }
    }
}

@Composable
private fun RiftApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    Surface(color = RiftBackground, modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = RiftBackground,
            bottomBar = {
                NavigationBar(containerColor = RiftSurface, tonalElevation = 0.dp) {
                    val items = listOf(
                        Triple("Чаты", Icons.Default.ChatBubble, 0),
                        Triple("Сообщества", Icons.Default.Groups, 1),
                        Triple("Звонки", Icons.Default.HeadsetMic, 2),
                        Triple("Профиль", Icons.Default.Person, 3)
                    )
                    items.forEach { (label, icon, index) ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(RiftRed, Color(0xFF761E32)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("R", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("RIFT", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                        Text("MESSENGER", color = RiftMuted, fontSize = 9.sp, letterSpacing = 2.4.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Default.Settings, contentDescription = "Настройки", tint = RiftMuted)
                }

                when (selectedTab) {
                    0 -> WelcomePanel()
                    1 -> EmptyPanel("Сообщества", "Серверы, группы и каналы появятся после подключения.")
                    2 -> EmptyPanel("Голосовая связь", "Личные звонки и голосовые каналы будут доступны после подключения.")
                    else -> EmptyPanel("Профиль", "Войдите через Microsoft, чтобы подключить свой профиль MC-Messenger.")
                }
            }
        }
    }
}

@Composable
private fun WelcomePanel() {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("ТВОЁ ОБЩЕНИЕ.", color = RiftMuted, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
        Text(
            "MC-Messenger\nтеперь в кармане.",
            color = RiftText,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            "Сообщения, сообщества и голосовая связь — отдельное мобильное приложение, без запуска Minecraft.",
            color = RiftMuted,
            fontSize = 14.sp,
            lineHeight = 21.sp
        )
        Surface(
            color = RiftSurface,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(RiftRed))
                    Spacer(Modifier.width(9.dp))
                    Text("ПОДКЛЮЧЕНИЕ К MC-MESSENGER", color = RiftMuted, fontSize = 10.sp, letterSpacing = 1.2.sp)
                }
                Text("Начни с Microsoft", color = RiftText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Используй тот же Microsoft-аккаунт, который связан с твоим Minecraft-профилем.",
                    color = RiftMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Button(
                    onClick = { /* OAuth is wired in the authentication milestone. */ },
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = RiftRed, disabledContainerColor = Color(0xFF51262D))
                ) {
                    Text("Продолжить с Microsoft", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text("Вход будет включён после настройки OAuth-приложения Rift.", color = RiftMuted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text("МОБИЛЬНЫЙ КЛИЕНТ • НЕ ТРЕБУЕТ ЗАПУСКА ИГРЫ", color = RiftMuted, fontSize = 9.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun EmptyPanel(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = RiftText, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
        Text(subtitle, color = RiftMuted, fontSize = 14.sp, lineHeight = 21.sp)
    }
}
