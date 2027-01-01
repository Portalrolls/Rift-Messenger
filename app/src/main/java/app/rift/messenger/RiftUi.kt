package app.rift.messenger

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.Faces
import app.rift.messenger.data.GuildTag
import app.rift.messenger.data.HeadTransformation
import app.rift.messenger.data.MessengerUser
import app.rift.messenger.data.Social
import app.rift.messenger.data.mcAsset
import app.rift.messenger.data.resolveMessengerAssetUrl
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size

// Палитра MC-Messenger без свечений и градиентов. Тема: тёмная (по умолчанию), светлая, OLED.
// При включённом фоне панели полупрозрачные, чтобы обои проступали за интерфейсом.
internal class RiftPalette(val bg: Long, val panel: Long, val raised: Long, val soft: Long, val text: Long, val muted: Long, val faint: Long, val border: Long)
internal val PaletteDark = RiftPalette(0xFF121316, 0xFF1C1D21, 0xFF2B2D32, 0xFF232428, 0xFFF2F3F5, 0xFF949BA4, 0xFF6D727A, 0xFF26272C)
internal val PaletteLight = RiftPalette(0xFFF2F3F5, 0xFFFFFFFF, 0xFFE3E5E8, 0xFFEBEDEF, 0xFF060607, 0xFF4E5058, 0xFF80848E, 0xFFD9DADE)
internal val PaletteOled = RiftPalette(0xFF000000, 0xFF0A0A0B, 0xFF1A1B1E, 0xFF111214, 0xFFF2F3F5, 0xFF949BA4, 0xFF6D727A, 0xFF1A1B1E)
internal val riftPalette: RiftPalette get() = when (RiftPrefs.theme) { "light" -> PaletteLight; "oled" -> PaletteOled; else -> PaletteDark }
private fun glass(c: Long, a: Float): Color = if (RiftPrefs.wallpaper.isEmpty()) Color(c) else Color(c).copy(alpha = a)
internal val RiftBg get() = glass(riftPalette.bg, 0.55f)
internal val RiftPanel get() = glass(riftPalette.panel, 0.78f)
internal val RiftPanelRaised get() = glass(riftPalette.raised, 0.86f)
internal val RiftPanelSoft get() = glass(riftPalette.soft, 0.8f)
internal val RiftText get() = Color(riftPalette.text)
internal val RiftMuted get() = Color(riftPalette.muted)
internal val RiftFaint get() = Color(riftPalette.faint)
internal val RiftRed get() = RiftPrefs.accent
internal val RiftBlue = Color(0xFF3BA5EC)
internal val RiftOnline = Color(0xFF3BA55D)
internal val RiftIdle = Color(0xFFF0B232)
internal val RiftDnd = Color(0xFFED4245)
internal val RiftBorder get() = Color(riftPalette.border)
internal val RiftMention = Color(0xFFF0B232)

internal val Nekst = FontFamily(
    Font(R.font.nekst_regular, FontWeight.Normal),
    Font(R.font.nekst_medium, FontWeight.Medium),
    Font(R.font.nekst_semibold, FontWeight.SemiBold),
    Font(R.font.nekst_bold, FontWeight.Bold)
)

internal val RiftType = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontFamily = Nekst),
        titleLarge = titleLarge.copy(fontFamily = Nekst),
        titleMedium = titleMedium.copy(fontFamily = Nekst),
        titleSmall = titleSmall.copy(fontFamily = Nekst),
        bodyLarge = bodyLarge.copy(fontFamily = Nekst),
        bodyMedium = bodyMedium.copy(fontFamily = Nekst),
        bodySmall = bodySmall.copy(fontFamily = Nekst),
        labelLarge = labelLarge.copy(fontFamily = Nekst),
        labelMedium = labelMedium.copy(fontFamily = Nekst),
        labelSmall = labelSmall.copy(fontFamily = Nekst)
    )
}

/** SVG/PNG из assets/mc (иконки MC-Messenger). */
@Composable
internal fun McIcon(path: String, size: Dp, modifier: Modifier = Modifier, tint: Color? = null, description: String? = null) {
    AsyncImage(
        model = mcAsset(path),
        contentDescription = description,
        modifier = modifier.size(size),
        contentScale = ContentScale.Fit,
        colorFilter = tint?.let { ColorFilter.tint(it) }
    )
}

/**
 * Значок тега в цвете тега, как cv2-tag-ico в MC-Messenger (mix-blend-mode: color):
 * яркость рисунка сохраняется, тон берётся из цвета тега, поэтому детали значка не теряются.
 */
internal fun tagToneFilter(tone: Color): ColorFilter {
    val k = 1.9f
    val r = tone.red * k; val g = tone.green * k; val b = tone.blue * k
    return ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
        0.299f * r, 0.587f * r, 0.114f * r, 0f, 0f,
        0.299f * g, 0.587f * g, 0.114f * g, 0f, 0f,
        0.299f * b, 0.587f * b, 0.114f * b, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )))
}

@Composable
internal fun TagIcon(asset: String, size: Dp, tone: Color?, modifier: Modifier = Modifier) {
    AsyncImage(
        model = mcAsset(asset.removePrefix("file:///android_asset/mc/")),
        contentDescription = null,
        modifier = modifier.size(size),
        contentScale = ContentScale.Fit,
        colorFilter = tone?.let { tagToneFilter(it) }
    )
}

internal fun presenceColor(user: MessengerUser?): Color = when {
    user == null -> RiftFaint
    !user.isOnline -> RiftFaint
    user.presenceStatus == "idle" || user.presenceStatus == "away" || user.presenceStatus == "busy" -> RiftIdle
    user.presenceStatus == "dnd" -> RiftDnd
    else -> RiftOnline
}

/** Плотные строки «имя + статус»: без внутренних отступов шрифта, подпись сразу под ником. */
internal val TightName = androidx.compose.ui.text.TextStyle(
    lineHeight = 16.sp,
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both),
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)
)
internal val TightStatus = TightName.copy(lineHeight = 14.sp, fontWeight = FontWeight.Medium)

internal fun presenceLabel(user: MessengerUser?): String = when {
    user == null -> "Не в сети"
    user.isBot -> "В сети"
    !user.isOnline -> "Не в сети"
    user.presenceStatus == "busy" -> "Спит"
    user.presenceStatus == "idle" || user.presenceStatus == "away" -> "Отошёл"
    user.presenceStatus == "dnd" -> "Не беспокоить"
    else -> "В сети"
}

/** Лицо игрока: скин → голова 8×8 со шлемом; бот и картинка — как есть. */
@Composable
internal fun FaceAvatar(
    user: MessengerUser?,
    size: Dp,
    modifier: Modifier = Modifier,
    name: String? = null,
    showStatus: Boolean = false,
    shape: Shape = RoundedCornerShape(size * 0.2f)
) {
    val quick = remember(user?.id, user?.skinUrl, user?.avatarUrl) { Faces.quick(user) }
    val face by produceState(quick, user?.id, user?.skinUrl, user?.avatarUrl, user?.uuid) {
        if (quick == null && user != null) value = runCatching { Faces.resolve(user) }.getOrNull()
    }
    val context = LocalContext.current
    Box(modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(shape).background(RiftPanelRaised),
            contentAlignment = Alignment.Center
        ) {
            val label = name ?: user?.shownName ?: "?"
            if (face == null) {
                Text(label.firstOrNull()?.uppercase() ?: "?", color = RiftMuted, fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.4f).sp)
            }
            face?.let { f ->
                val request = remember(f) {
                    ImageRequest.Builder(context).data(f.url).size(Size.ORIGINAL).apply {
                        if (f.crop) transformations(HeadTransformation())
                    }.build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = label,
                    modifier = Modifier.fillMaxSize(),
                    // Пиксели скина — чётко; иконки ботов и картинки — сглаженно, без искажения пропорций.
                    contentScale = if (f.crop) ContentScale.Crop else ContentScale.Fit,
                    filterQuality = if (f.crop) androidx.compose.ui.graphics.FilterQuality.None else androidx.compose.ui.graphics.FilterQuality.Low
                )
            }
        }
        if (showStatus) {
            val dot = (size.value * 0.32f).coerceIn(9f, 14f).dp
            Box(
                Modifier.size(dot).align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp)
                    .clip(CircleShape).background(RiftBg).padding(2.dp).clip(CircleShape)
                    .background(presenceColor(user))
            )
        }
    }
}

/** Картинка сервера/канала/обложки с буквой-заглушкой. */
@Composable
internal fun ImageAvatar(url: String?, label: String, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(size * 0.28f)) {
    Box(modifier.size(size).clip(shape).background(RiftPanelRaised), contentAlignment = Alignment.Center) {
        val abs = url?.takeIf { it.isNotBlank() }?.let { resolveMessengerAssetUrl(it) }
        if (abs.isNullOrBlank()) {
            Text(label.trim().firstOrNull()?.uppercase() ?: "?", color = RiftText, fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.4f).sp)
        } else {
            AsyncImage(model = abs, contentDescription = label, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun VerifiedMark(size: Dp = 14.dp, channel: Boolean = false) =
    // Синяя — подтверждённый игрок, зелёная — подтверждённый канал или сервер (как в MC-Messenger).
    McIcon(if (channel) "icons/verify_green.svg" else "icons/verify.svg", size, description = if (channel) "Подтверждённый канал" else "Подтверждён")

@Composable
internal fun BotChip() {
    // Значок уже сам квадратный и синий (newchatV2/Bot.svg), как .cv2-bot 16×16 — без подложки и перекраски.
    McIcon("newchatV2/Bot.svg", 16.dp, tint = null, description = "Бот")
}

/** Тег сервера (гильдии) рядом с ником: иконка + короткое имя. */
@Composable
internal fun TagChip(tag: GuildTag, modifier: Modifier = Modifier, large: Boolean = false) {
    Row(
        modifier.clip(RoundedCornerShape(5.dp)).background(RiftPanelRaised)
            .clickable(enabled = tag.serverId != null) { Sounds.tap(); TagPopup.tag = tag }
            .padding(horizontal = if (large) 7.dp else 5.dp, vertical = if (large) 3.dp else 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TagIcon(tag.iconUrl, if (large) 14.dp else 11.dp, tone = parseColor(tag.color, Color(0xFFFF3232)))
        Spacer(Modifier.width(3.dp))
        Text(tag.name, color = RiftText,
            fontSize = if (large) 12.sp else 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Ник + галочка + бот + тег. */
@Composable
internal fun NameLine(
    user: MessengerUser?,
    name: String,
    modifier: Modifier = Modifier,
    color: Color = RiftText,
    fontSize: TextUnit = 14.sp,
    showTag: Boolean = true,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val socialUsers by Social.users.collectAsState()
    val tag = remember(socialUsers, user?.id) { Social.visibleTag(user?.id) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = color, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1, style = TightName,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (user?.verified == true) { Spacer(Modifier.width(4.dp)); VerifiedMark((fontSize.value + 1).dp) }
        if (user?.isBot == true) { Spacer(Modifier.width(4.dp)); BotChip() }
        if (showTag && tag != null) { Spacer(Modifier.width(5.dp)); TagChip(tag) }
        trailing()
    }
}

/** Долгое нажатие = правый клик на ПК; с тактильным откликом. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pressable(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier {
    val haptic = LocalHapticFeedback.current
    return this.combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = androidx.compose.material3.ripple(),
        onClick = onClick,
        onLongClick = onLongClick?.let { action -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); action() } }
    )
}

internal data class SheetAction(
    val label: String,
    val icon: String? = null,
    val danger: Boolean = false,
    val subtitle: String? = null,
    val dividerBefore: Boolean = false,
    val onClick: () -> Unit
)

/** Контекстное меню в стиле MC-Messenger: нижняя панель внутри приложения. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionSheet(
    title: String? = null,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    header: (@Composable ColumnScope.() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = RiftPanel,
        contentColor = RiftText,
        dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 6.dp).size(36.dp, 4.dp).clip(CircleShape).background(RiftPanelRaised)) },
        contentWindowInsets = { WindowInsets.navigationBars }
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(bottom = 10.dp)) {
            header?.invoke(this)
            if (title != null) {
                Text(title, color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions.forEach { action ->
                if (action.dividerBefore) HorizontalDivider(Modifier.padding(vertical = 4.dp, horizontal = 8.dp), color = RiftBorder)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { onDismiss(); action.onClick() }
                        .padding(horizontal = 10.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (action.icon != null) {
                        McIcon(action.icon, 18.dp, tint = if (action.danger) RiftDnd else RiftText)
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(action.label, color = if (action.danger) RiftDnd else RiftText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        action.subtitle?.let { Text(it, color = RiftMuted, fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = RiftMuted) {
    Text(tr(text).uppercase(), color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
internal fun RiftSearchBox(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(8.dp)).background(RiftBg).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        McIcon("newchatV2/search16.svg", 15.dp, tint = RiftMuted)
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = RiftText, fontSize = 13.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(RiftText),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box { if (value.isEmpty()) Text(placeholder, color = RiftFaint, fontSize = 13.sp, maxLines = 1); inner() }
            }
        )
    }
}

@Composable
internal fun PillButton(text: String, modifier: Modifier = Modifier, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = when { !enabled -> RiftPanelRaised.copy(alpha = 0.5f); primary -> RiftRed; danger -> RiftDnd; else -> RiftPanelRaised }
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(bg).clickable(enabled = enabled) { Sounds.tap(); onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (!enabled) RiftMuted else if (primary || danger) Color.White else RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

private val mentionRegex = Regex("@[\\p{L}0-9_.\\-]{2,32}|https?://[^\\s]+|\\*\\*[^*]+\\*\\*|\\|\\|[^|]+\\|\\||`[^`]+`")

/** Текст сообщения: подсветка @упоминаний, ссылок, **жирного**, `кода`. */
internal fun richText(body: String, myNames: Set<String>): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in mentionRegex.findAll(body)) {
        append(body.substring(last, m.range.first))
        val t = m.value
        when {
            t.startsWith("@") -> {
                val mine = t.drop(1).lowercase() in myNames || t == "@everyone" || t == "@here"
                withStyle(SpanStyle(color = if (mine) RiftMention else Color(0xFFC9CDFB), background = (if (mine) RiftMention else Color(0xFF5865F2)).copy(alpha = 0.18f), fontWeight = FontWeight.SemiBold)) { append(t) }
            }
            t.startsWith("http") -> {
                pushStringAnnotation("url", t)
                withStyle(SpanStyle(color = RiftBlue, textDecoration = TextDecoration.Underline)) { append(t) }
                pop()
            }
            t.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(t.removeSurrounding("**")) }
            t.startsWith("||") -> withStyle(SpanStyle(background = RiftPanelRaised, color = RiftPanelRaised)) { append(t.removeSurrounding("||")) }
            t.startsWith("`") -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = RiftBg)) { append(t.removeSurrounding("`")) }
            else -> append(t)
        }
        last = m.range.last + 1
    }
    append(body.substring(last))
}

@Composable
internal fun EmptyState(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        subtitle?.let { Spacer(Modifier.height(4.dp)); Text(it, color = RiftMuted, fontSize = 12.sp) }
    }
}

internal fun formatStamp(ms: Long?): String {
    if (ms == null || ms <= 0) return ""
    val d = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val now = java.util.Calendar.getInstance()
    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale("ru")).format(java.util.Date(ms))
    return when {
        d.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) && d.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR) -> "Сегодня в $time"
        else -> java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale("ru")).format(java.util.Date(ms))
    }
}

internal fun formatDay(ms: Long): String =
    java.text.SimpleDateFormat("d MMMM yyyy 'г.'", java.util.Locale("ru")).format(java.util.Date(ms))

internal fun parseColor(hex: String?, fallback: Color = RiftText): Color {
    val h = hex?.trim()?.removePrefix("#") ?: return fallback
    return runCatching { Color(0xFF000000 or h.take(6).toLong(16)) }.getOrDefault(fallback)
}


// ===== Значки: нажимаются и показывают описание (badgeCardInfo в social.ts) =====

private val BADGE_COPY = mapOf(
    "uc_admin" to ("Администратор" to "Является управляющим лицом платформы. Контролирует всю работу и порядок.\n\nПросто так администратором не стать: этот значок есть только у руководства проекта."),
    "uc_developer" to ("Разработчик" to "Создаёт этот проект и следит за исправлением всех багов.\n\nЕсть только у разработчиков проекта Undefined Client. Просто так не получить."),
    "uc_youtuber" to ("Ютубер" to "Медиа-лицо и блогер, создающий контент для большой аудитории. Важная и почитаемая персона в нашем проекте.\n\nСледите за ним, может вы попадёте в кадр."),
    "uc_prime" to ("Подписчик Prime" to "Является держателем подписки Prime, дающей множество функций Prime в Undefined Client."),
    "uc_prime_creators" to ("Подписчик Prime for Creators" to "Является держателем подписки Prime для креаторов, дающей множество функций Prime в Undefined Client."),
    "uc_undefined_team" to ("Undefined Team" to "Значок команды проекта Undefined Client.\n\nЕсть только у участников команды. Просто так не получить."),
)

@Composable
internal fun BadgeStrip(badges: List<app.rift.messenger.data.Badge>, modifier: Modifier = Modifier, size: Dp = 30.dp) {
    if (badges.isEmpty()) return
    var open by remember { mutableStateOf<app.rift.messenger.data.Badge?>(null) }
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        badges.forEach { b ->
            Box(Modifier.size(size).clip(RoundedCornerShape(7.dp)).background(RiftPanelRaised).clickable { Sounds.tap(); open = b }.padding(5.dp),
                contentAlignment = Alignment.Center) {
                AsyncImage(b.assetUrl, b.label, Modifier.fillMaxSize())
            }
        }
    }
    open?.let { b -> BadgeInfoDialog(b) { open = null } }
}

@Composable
internal fun BadgeInfoDialog(badge: app.rift.messenger.data.Badge, onDismiss: () -> Unit) {
    val copy = BADGE_COPY[badge.id]
    val title = copy?.first ?: badge.label.ifBlank { "Значок" }
    val text = copy?.second ?: if (badge.kind == "server") "Значок сервера «${badge.label}». Выдаётся командой проекта."
        else "Значок «${badge.label.ifBlank { "без названия" }}»."
    val prime = badge.id == "uc_prime" || badge.id == "uc_prime_creators"
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(RiftPanel).border(1.dp, RiftBorder, RoundedCornerShape(16.dp)).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(RiftPanelRaised).padding(10.dp), contentAlignment = Alignment.Center) {
                AsyncImage(badge.assetUrl, title, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(12.dp))
            Text(title, color = RiftText, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(text, color = RiftMuted, fontSize = 13.sp, lineHeight = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prime) PillButton("Подробнее") {
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://uprojects.site/client"))) }
                }
                PillButton("Понятно", primary = true, onClick = onDismiss)
            }
        }
    }
}


/** Открытый по клику тег: плашка сервера показывается поверх любого экрана. */
internal object TagPopup {
    var tag by mutableStateOf<GuildTag?>(null)
}

/** Плашка сервера тега: баннер, иконка, участники, «Вступить» и «Использовать тег». */
@Composable
internal fun TagServerSheet(state: RiftUiState, viewModel: RiftViewModel) {
    val tag = TagPopup.tag ?: return
    val serverId = tag.serverId ?: run { TagPopup.tag = null; return }
    val servers by Social.servers.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(serverId) { runCatching { Social.loadServer(serverId) } }
    val s = servers[serverId]
    val joined = state.conversations.firstOrNull { it.id == serverId }
    val mine = Social.visibleTag(state.me?.id)?.serverId == serverId
    var busy by remember { mutableStateOf(false) }
    var note by remember(serverId) { mutableStateOf<String?>(null) }
    val close = { TagPopup.tag = null }
    ActionSheet(actions = emptyList(), onDismiss = close, header = {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanelSoft)) {
            Box(Modifier.fillMaxWidth().height(104.dp).background(RiftPanelRaised)) {
                s?.bannerUrl?.let { AsyncImage(resolveMessengerAssetUrl(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                Box(Modifier.offset(y = (-24).dp).size(54.dp).clip(RoundedCornerShape(15.dp)).background(RiftPanelSoft).padding(3.dp)) {
                    ImageAvatar(resolveMessengerAssetUrl(s?.avatarUrl ?: joined?.avatarUrl), s?.name ?: tag.serverName ?: "", 48.dp)
                }
                Row(Modifier.offset(y = (-16).dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s?.badges?.isNotEmpty() == true) { VerifiedMark(15.dp, channel = true); Spacer(Modifier.width(5.dp)) }
                    Text(s?.name ?: tag.serverName ?: "Сервер", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    TagChip(tag.copy(serverId = null), large = true)
                }
                if (!s?.description.isNullOrBlank()) Text(s!!.description!!, color = RiftMuted, fontSize = 13.sp, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(y = (-10).dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(RiftOnline)); Spacer(Modifier.width(5.dp))
                    Text("${s?.membersOnline ?: 0} в сети", color = RiftMuted, fontSize = 12.sp)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(RiftFaint)); Spacer(Modifier.width(5.dp))
                    Text("${s?.membersTotal ?: joined?.membersTotal ?: 0} участников", color = RiftMuted, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        PillButton(if (joined != null) "Открыть сервер" else "Вступить на сервер", Modifier.fillMaxWidth(), primary = true, enabled = !busy) {
            close()
            if (joined != null) viewModel.openConversation(joined) else viewModel.joinPublicServer(serverId)
        }
        Spacer(Modifier.height(8.dp))
        PillButton(if (mine) "Тег уже стоит" else "Использовать тег", Modifier.fillMaxWidth(), enabled = !busy && !mine) {
            busy = true
            scope.launch {
                app.rift.messenger.data.ServerAdmin.setGuildTag(serverId)
                    .onSuccess { state.me?.id?.let { Social.loadUser(it) }; close() }
                    .onFailure { note = if (joined == null) "Сначала вступите на сервер, чтобы носить его тег." else (it.message ?: "Не удалось поставить тег") }
                busy = false
            }
        }
        note?.let { Text(it, color = RiftDnd, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) }
        Spacer(Modifier.height(4.dp))
    })
}
