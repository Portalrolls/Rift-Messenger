package app.rift.messenger.agent

import android.content.ClipData
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ------------------------------ Markdown ------------------------------ */

private sealed class Md {
    data class Para(val text: String) : Md()
    data class Heading(val level: Int, val text: String) : Md()
    data class Code(val lang: String, val code: String, val open: Boolean) : Md()
    data class Quote(val text: String) : Md()
    data class Item(val indent: Int, val marker: String, val task: Boolean?, val text: String) : Md()
    data class Table(val head: List<String>, val align: List<Int>, val rows: List<List<String>>) : Md()
    object Rule : Md()
}

private val TABLE_SEP = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
private val LIST_ITEM = Regex("^(\\s*)([-*+•]|\\d{1,3}[.)])\\s+(\\[[ xX]]\\s+)?(.*)$")
private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

private fun cells(line: String): List<String> {
    var t = line.trim()
    if (t.startsWith("|")) t = t.substring(1)
    if (t.endsWith("|") && !t.endsWith("\\|")) t = t.dropLast(1)
    val out = ArrayList<String>()
    val cur = StringBuilder()
    var code = false
    var i = 0
    while (i < t.length) {
        val c = t[i]
        when {
            c == '\\' && i + 1 < t.length && t[i + 1] == '|' -> { cur.append('|'); i++ }
            c == '`' -> { code = !code; cur.append(c) }
            c == '|' && !code -> { out += cur.toString().trim(); cur.clear() }
            else -> cur.append(c)
        }
        i++
    }
    out += cur.toString().trim()
    return out
}

private fun parseMd(raw: String): List<Md> {
    val lines = raw.replace("\r\n", "\n").lines()
    val out = ArrayList<Md>()
    val para = ArrayList<String>()
    fun flush() { if (para.isNotEmpty()) { out += Md.Para(para.joinToString("\n")); para.clear() } }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        val fence = Regex("^\\s*(`{3,}|~{3,})\\s*([\\w+#.-]*)").find(line)
        when {
            fence != null -> {
                flush()
                val mark = fence.groupValues[1]
                val lang = fence.groupValues[2]
                val body = ArrayList<String>()
                i++
                var closed = false
                while (i < lines.size) {
                    if (lines[i].trim().startsWith(mark)) { closed = true; break }
                    body += lines[i]; i++
                }
                out += Md.Code(lang, body.joinToString("\n").trimEnd(), !closed)
            }
            trimmed.isEmpty() -> flush()
            trimmed.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1]) && lines[i + 1].contains('-') -> {
                flush()
                val head = cells(line)
                val align = cells(lines[i + 1]).map { c ->
                    val l = c.startsWith(":"); val r = c.endsWith(":")
                    if (l && r) 1 else if (r) 2 else 0
                }
                i += 2
                val rows = ArrayList<List<String>>()
                while (i < lines.size && lines[i].trim().isNotEmpty() && lines[i].contains('|')) { rows += cells(lines[i]); i++ }
                out += Md.Table(head, align, rows)
                continue
            }
            HEADING.matches(trimmed) -> {
                flush()
                val m = HEADING.find(trimmed)!!
                out += Md.Heading(m.groupValues[1].length, m.groupValues[2])
            }
            RULE.matches(trimmed) && para.isEmpty() -> { flush(); out += Md.Rule }
            trimmed.startsWith(">") -> {
                flush()
                val quote = ArrayList<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) { quote += lines[i].trim().removePrefix(">").removePrefix(" "); i++ }
                out += Md.Quote(quote.joinToString("\n"))
                continue
            }
            LIST_ITEM.matches(line) -> {
                flush()
                val m = LIST_ITEM.find(line)!!
                val indent = m.groupValues[1].replace("\t", "    ").length / 2
                val task = m.groupValues[3].takeIf { it.isNotBlank() }?.let { it.contains('x', true) }
                var text = m.groupValues[4]
                // Продолжение пункта на следующей строке с отступом.
                while (i + 1 < lines.size && lines[i + 1].startsWith("  ") && lines[i + 1].isNotBlank() && !LIST_ITEM.matches(lines[i + 1])) {
                    text += "\n" + lines[i + 1].trim(); i++
                }
                out += Md.Item(indent.coerceAtMost(4), m.groupValues[2], task, text)
            }
            else -> para += line.trimEnd()
        }
        i++
    }
    flush()
    return out
}

private val LINK_COLOR = Color(0xFF5AA9F0)
private val BARE_URL = Regex("""https?://[^\s<>()\[\]"'`]+[^\s<>()\[\]"'`.,;:!?]""")

/** Строчная разметка: **жирный**, *курсив*, ~~зачёркнутый~~, `код`, [текст](ссылка) и голые ссылки. */
internal fun mdInline(src: String, codeBg: Color): AnnotatedString = buildAnnotatedString {
    val s = tidySpaces(src)
    var i = 0
    fun linkOf(url: String, label: String) {
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = LINK_COLOR, textDecoration = TextDecoration.Underline)))) { append(label) }
    }
    while (i < s.length) {
        val c = s[i]
        when {
            c == '\\' && i + 1 < s.length && s[i + 1] in "*_`~[]()#|\\" -> { append(s[i + 1]); i += 2 }
            c == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 13.5.sp)) { append("\u2009" + s.substring(i + 1, end) + "\u2009") }
                    i = end + 1
                } else { append(c); i++ }
            }
            (s.startsWith("**", i) || s.startsWith("__", i)) && s.indexOf(s.substring(i, i + 2), i + 2) > i + 2 -> {
                val mark = s.substring(i, i + 2)
                val end = s.indexOf(mark, i + 2)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(mdInline(s.substring(i + 2, end), codeBg)) }
                i = end + 2
            }
            s.startsWith("~~", i) && s.indexOf("~~", i + 2) > i + 2 -> {
                val end = s.indexOf("~~", i + 2)
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(mdInline(s.substring(i + 2, end), codeBg)) }
                i = end + 2
            }
            (c == '*' || c == '_') && i + 1 < s.length && !s[i + 1].isWhitespace() &&
                (i == 0 || !s[i - 1].isLetterOrDigit()) -> {
                var end = s.indexOf(c, i + 1)
                while (end > 0 && (s[end - 1].isWhitespace() || (c == '_' && end + 1 < s.length && s[end + 1].isLetterOrDigit()))) end = s.indexOf(c, end + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(mdInline(s.substring(i + 1, end), codeBg)) }
                    i = end + 1
                } else { append(c); i++ }
            }
            c == '[' -> {
                val close = s.indexOf("](", i)
                val endUrl = if (close > i) s.indexOf(')', close + 2) else -1
                if (close > i && endUrl > close && !s.substring(i + 1, close).contains('\n')) {
                    val url = s.substring(close + 2, endUrl).trim().substringBefore(' ')
                    val label = s.substring(i + 1, close)
                    if (url.startsWith("http://") || url.startsWith("https://")) linkOf(url, label) else append(label)
                    i = endUrl + 1
                } else { append(c); i++ }
            }
            c == 'h' && (s.startsWith("http://", i) || s.startsWith("https://", i)) -> {
                val m = BARE_URL.find(s, i)
                if (m != null && m.range.first == i) { linkOf(m.value, m.value); i = m.range.last + 1 } else { append(c); i++ }
            }
            else -> { append(c); i++ }
        }
    }
}

@Composable
internal fun AgentMarkdown(raw: String) {
    val blocks = remember(raw) { parseMd(raw) }
    val codeBg = RiftPanelRaised
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Md.Para -> androidx.compose.material3.Text(mdInline(b.text, codeBg), color = RiftText, fontSize = 15.sp, lineHeight = 21.sp)
                is Md.Heading -> androidx.compose.material3.Text(mdInline(b.text, codeBg), color = RiftText, fontWeight = if (b.level <= 2) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = when (b.level) { 1 -> 20.sp; 2 -> 18.sp; 3 -> 16.sp; else -> 15.sp }, lineHeight = 24.sp,
                    modifier = Modifier.padding(top = if (b.level <= 2) 4.dp else 2.dp))
                is Md.Code -> CodeCard(b.lang, b.code)
                is Md.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(RiftBorder))
                    Spacer(Modifier.width(10.dp))
                    androidx.compose.material3.Text(mdInline(b.text, codeBg), color = RiftMuted, fontSize = 15.sp, lineHeight = 21.sp)
                }
                is Md.Item -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                    val ordered = b.marker.first().isDigit()
                    Box(Modifier.widthIn(min = 18.dp).padding(top = if (b.task != null) 3.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
                        when {
                            b.task != null -> Box(Modifier.size(15.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (b.task) RiftOnline else Color.Transparent)
                                .border(1.5.dp, if (b.task) RiftOnline else RiftMuted, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                                if (b.task) androidx.compose.material3.Text("✓", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            ordered -> androidx.compose.material3.Text(b.marker.trimEnd(')', '.') + ".", color = RiftMuted, fontSize = 15.sp, lineHeight = 21.sp)
                            else -> Box(Modifier.padding(top = 8.dp).size(if (b.indent == 0) 5.dp else 4.dp).clip(CircleShape)
                                .background(if (b.indent == 0) RiftText else RiftMuted))
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    androidx.compose.material3.Text(mdInline(b.text, codeBg), color = if (b.task == true) RiftMuted else RiftText, fontSize = 15.sp, lineHeight = 21.sp,
                        textDecoration = if (b.task == true) TextDecoration.LineThrough else null)
                }
                is Md.Table -> MdTable(b, codeBg)
                Md.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(RiftBorder))
            }
        }
    }
}

@Composable
private fun CodeCard(lang: String, code: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1400); copied = false } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, RiftBorder, RoundedCornerShape(10.dp)).background(RiftPanel)) {
        Row(Modifier.fillMaxWidth().background(RiftPanelRaised).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Text(lang.ifBlank { "код" }, color = RiftMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", code))) }
                copied = true
            }.padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                McIcon("icons/copy.svg", 14.dp, tint = RiftMuted, description = "Копировать")
                Spacer(Modifier.width(5.dp))
                Text(if (copied) "Скопировано" else "Копировать", color = RiftMuted, fontSize = 12.sp)
            }
        }
        androidx.compose.material3.Text(code.ifEmpty { " " }, color = RiftText, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace, softWrap = false,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

@Composable
private fun MdTable(t: Md.Table, codeBg: Color) {
    val cols = maxOf(t.head.size, t.rows.maxOfOrNull { it.size } ?: 0)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, RiftBorder, RoundedCornerShape(10.dp)).horizontalScroll(rememberScrollState())) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            @Composable
            fun row(cells: List<String>, header: Boolean, zebra: Boolean) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(if (header) RiftPanelRaised else if (zebra) RiftPanel else Color.Transparent)) {
                    for (c in 0 until cols) {
                        if (c > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(RiftBorder))
                        val align = t.align.getOrElse(c) { 0 }
                        Box(Modifier.weight(1f, fill = true).widthIn(min = 72.dp, max = 260.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                            contentAlignment = when (align) { 1 -> Alignment.TopCenter; 2 -> Alignment.TopEnd; else -> Alignment.TopStart }) {
                            androidx.compose.material3.Text(mdInline(cells.getOrElse(c) { "" }, codeBg), color = RiftText, fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
            row(t.head, header = true, zebra = false)
            t.rows.forEachIndexed { i, r ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(RiftBorder))
                row(r, header = false, zebra = i % 2 == 1)
            }
        }
    }
}

/* ------------------------------ Шаги агента ------------------------------ */

private fun stepIcon(name: String): String = when (name) {
    "web_search" -> "⌕"
    "fetch_url" -> "◎"
    "github_repo", "github_download" -> "⌥"
    "send_message" -> "↗"
    "read_messages", "list_chats", "list_channels" -> "≡"
    "list_friends", "find_target" -> "@"
    "open_chat" -> "→"
    "view_image" -> "▣"
    else -> "·"
}

/** Цвет шага: веб — голубой (как в ПК-клиенте), GitHub — серый, мессенджер — акцент. */
private fun stepTone(name: String): Color = when (name) {
    "web_search", "fetch_url" -> RiftBlue
    "github_repo", "github_download" -> RiftMuted
    "send_message", "open_chat", "read_messages", "list_chats", "list_channels", "list_friends", "find_target" -> RiftOnline
    else -> RiftText
}

/** Компактные строки действий над ответом: что агент сделал и с каким результатом. */
@Composable
internal fun AgentSteps(steps: List<AgentStep>) {
    if (steps.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val shown = if (expanded || steps.size <= 4) steps else steps.takeLast(3)
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, RiftBorder, RoundedCornerShape(10.dp)).padding(vertical = 4.dp)) {
        if (shown.size < steps.size) {
            Text("Ещё шагов: ${steps.size - shown.size}", color = RiftMuted, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 10.dp, vertical = 5.dp))
        }
        shown.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(stepTone(s.name).copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    if (s.running) {
                        val t = rememberInfiniteTransition(label = "step")
                        val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "stepAlpha")
                        Box(Modifier.size(7.dp).alpha(a).clip(CircleShape).background(stepTone(s.name)))
                    } else androidx.compose.material3.Text(stepIcon(s.name), color = if (s.ok) stepTone(s.name) else RiftDnd, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (s.ok || s.running) s.label else s.label + " — не вышло", color = if (s.ok || s.running) RiftText else RiftDnd, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                if (s.detail.isNotBlank()) {
                    androidx.compose.material3.Text(" · " + s.detail, color = RiftMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
            }
        }
    }
}
