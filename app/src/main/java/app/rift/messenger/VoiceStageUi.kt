package app.rift.messenger

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.Channel
import app.rift.messenger.data.MessengerUser

private val StageBg = Color(0xFF0E0F12)

/** Карточка участника на сцене. */
private data class StageCard(val id: String, val user: MessengerUser, val muted: Boolean, val deaf: Boolean)

/**
 * Страница голосового канала, как renderVoiceStage в MC-Messenger:
 * не подключён — лобби с лицами и «Присоединиться»; подключён — карточки участников,
 * стрим на весь блок при просмотре и панель управления снизу.
 */
@Composable
internal fun VoiceStage(state: RiftUiState, viewModel: RiftViewModel, channel: Channel, modifier: Modifier = Modifier) {
    val voice = state.voice
    val me = state.me
    val joined = voice.channelId == channel.id && voice.phase == "voice"
    val connecting = voice.channelId == channel.id && !joined && voice.phase != "idle"
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) viewModel.joinVoiceChannel(channel.id) else viewModel.showError("Для голосовой комнаты нужен доступ к микрофону.")
    }
    Box(modifier.fillMaxWidth().background(StageBg)) {
        if (!joined) {
            VoiceLobby(state, channel, connecting) { mic.launch(Manifest.permission.RECORD_AUDIO) }
            return@Box
        }
        val cards = buildList {
            if (me?.id != null) add(StageCard(me.id, me, voice.muted, voice.deafened))
            voice.participants.filter { it.userId != me?.id }.forEach { p ->
                val u = state.people[p.userId] ?: MessengerUser(id = p.userId, username = p.username)
                add(StageCard(p.userId, u, p.muted || p.serverMuted, p.deafened))
            }
        }
        var focus by remember(channel.id) { mutableStateOf<String?>(null) }
        val watching = focus?.takeIf { it in voice.screenSharers && it != me?.id }
        Column(Modifier.fillMaxSize()) {
            if (watching != null) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(10.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                    val track = viewModel.remoteScreen(watching)
                    val egl = viewModel.screenEgl
                    if (track != null && egl != null) ScreenVideo(track, egl, Modifier.fillMaxSize())
                    else Text("Ожидаем видео…", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center))
                    Text("В ЭФИРЕ", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(4.dp)).background(RiftDnd).padding(horizontal = 6.dp, vertical = 2.dp))
                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(30.dp).clip(CircleShape).background(Color(0x99000000)).clickable { focus = null },
                        contentAlignment = Alignment.Center) { McIcon("icons/close.svg", 14.dp, tint = Color.White, description = "Свернуть стрим") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cards.forEach { c -> VoiceCard(c, state, Modifier.width(112.dp).height(76.dp), compact = true) { if (c.id in voice.screenSharers) focus = c.id } }
                }
            } else {
                // Сетка карточек: 1 — на всю ширину, дальше по две в ряд.
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val cols = if (cards.size <= 1) 1 else 2
                    cards.chunked(cols).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { c ->
                                VoiceCard(c, state, Modifier.weight(1f).height(if (cards.size <= 2) 150.dp else 118.dp)) {
                                    if (c.id in voice.screenSharers && c.id != me?.id) focus = c.id
                                }
                            }
                            if (row.size < cols) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            VoiceDock(state, viewModel)
        }
    }
}

@Composable
private fun VoiceLobby(state: RiftUiState, channel: Channel, connecting: Boolean, onJoin: () -> Unit) {
    val members = channel.members
    val limit = channel.userLimit ?: 0
    val full = limit > 0 && members.size >= limit
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(RiftPanelRaised), contentAlignment = Alignment.Center) {
            McIcon("newchatV2/voice.svg", 26.dp, tint = RiftText)
        }
        Spacer(Modifier.height(12.dp))
        Text(channel.name, color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(if (members.isNotEmpty()) "Сейчас в канале: ${members.size}" else "Сейчас в голосовом канале никого нет", color = RiftMuted, fontSize = 13.sp)
        if (members.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                members.take(8).forEach { u ->
                    val user = u.id?.let { state.people[it] } ?: u
                    Box(Modifier.border(2.dp, StageBg, CircleShape)) { FaceAvatar(user, 34.dp) }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        PillButton(when { connecting -> "Подключение…"; full -> "Канал заполнен"; else -> "Присоединиться" },
            Modifier.widthIn(min = 180.dp), primary = true, enabled = !connecting && !full) { onJoin() }
    }
}

@Composable
private fun VoiceCard(c: StageCard, state: RiftUiState, modifier: Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val voice = state.voice
    val talking = c.id in voice.speaking && !c.muted
    val live = c.id in voice.screenSharers
    val ring by animateColorAsState(if (talking) RiftOnline else Color.Transparent, tween(if (RiftPrefs.animations) 120 else 0), label = "ring")
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(RiftPanel).border(2.dp, ring, RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        Box(Modifier.align(Alignment.Center)) {
            FaceAvatar(c.user, if (compact) 36.dp else 64.dp)
        }
        if (live) Text("В эфире", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(RiftDnd).padding(horizontal = 5.dp, vertical = 1.dp))
        if (live && c.id != state.me?.id && !compact) Text("Смотреть стрим", color = RiftText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xCC000000)).padding(horizontal = 7.dp, vertical = 3.dp))
        Row(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (c.muted) { RiftSvgIcon(R.raw.upstream_voice_mic_muted, "Микрофон выключен", 12.dp); Spacer(Modifier.width(3.dp)) }
            if (c.deaf) { RiftSvgIcon(R.raw.upstream_voice_sound_muted, "Звук выключен", 12.dp); Spacer(Modifier.width(3.dp)) }
            Text(c.user.shownName.ifBlank { "Игрок" }, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VoiceDock(state: RiftUiState, viewModel: RiftViewModel) {
    val voice = state.voice
    val context = androidx.compose.ui.platform.LocalContext.current
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) viewModel.startScreenShare(data)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        DockButton(voice.muted, if (voice.muted) "Включить микрофон" else "Выключить микрофон", onClick = viewModel::toggleVoiceMute) {
            RiftSvgIcon(if (voice.muted) R.raw.upstream_voice_mic_muted else R.raw.upstream_voice_mic, "Микрофон", 22.dp)
        }
        Spacer(Modifier.width(10.dp))
        DockButton(voice.deafened, if (voice.deafened) "Включить звук" else "Выключить звук", onClick = viewModel::toggleVoiceDeafen) {
            RiftSvgIcon(if (voice.deafened) R.raw.upstream_voice_sound_muted else R.raw.upstream_voice_sound, "Звук", 22.dp)
        }
        Spacer(Modifier.width(10.dp))
        DockButton(voice.sharingScreen, if (voice.sharingScreen) "Остановить показ" else "Показать экран", activeColor = RiftOnline, onClick = {
            if (voice.sharingScreen) viewModel.stopScreenShare()
            else {
                val mpm = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                projection.launch(mpm.createScreenCaptureIntent())
            }
        }) { McIcon(if (voice.sharingScreen) "newStream/StreamStop.svg" else "newStream/DisplayIcon.svg", 22.dp, tint = Color.White) }
        Spacer(Modifier.width(10.dp))
        DockButton(false, "Отключиться", base = Color(0xFFC83234), onClick = viewModel::hangupVoiceCall) {
            RiftSvgIcon(R.raw.upstream_voice_call_end, "Отключиться", 22.dp)
        }
    }
    voice.error?.let { Text(it, color = RiftDnd, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable
private fun DockButton(
    active: Boolean, label: String, base: Color = RiftPanelRaised, activeColor: Color = Color(0xFF4A2A2C),
    size: Dp = 50.dp, onClick: () -> Unit = {}, content: @Composable () -> Unit
) {
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(if (active) activeColor else base).clickable { Sounds.tap(); onClick() },
        contentAlignment = Alignment.Center) { content() }
}
