package app.rift.messenger

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Rect
import android.net.Uri
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.rift.messenger.data.SkinApply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// ===== Локальные скины («Мои скины», «Мои плащи») =====

internal data class LocalSkin(val id: String, val name: String, val file: File, val cape: Boolean = false)

internal object SkinStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "skins").apply { mkdirs() }
    private fun meta(ctx: Context) = File(dir(ctx), "skins.json")

    fun list(ctx: Context): List<LocalSkin> = runCatching {
        val arr = JSONArray(meta(ctx).takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val f = File(dir(ctx), o.optString("id") + ".png")
            if (f.exists()) LocalSkin(o.optString("id"), o.optString("name"), f, o.optBoolean("cape")) else null
        }
    }.getOrDefault(emptyList())

    fun add(ctx: Context, name: String, png: ByteArray, cape: Boolean = false): LocalSkin {
        val id = (if (cape) "cape-" else "skin-") + System.currentTimeMillis()
        val f = File(dir(ctx), "$id.png").apply { writeBytes(png) }
        val all = list(ctx) + LocalSkin(id, name, f, cape)
        save(ctx, all)
        return all.last()
    }

    fun remove(ctx: Context, id: String) {
        val all = list(ctx)
        all.firstOrNull { it.id == id }?.file?.delete()
        save(ctx, all.filterNot { it.id == id })
    }

    private fun save(ctx: Context, all: List<LocalSkin>) {
        val arr = JSONArray()
        all.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("cape", it.cape)) }
        meta(ctx).writeText(arr.toString())
    }
}

/** Проверка PNG скина: 64×64 или 64×32 (и кратные). */
internal fun isSkinPng(png: ByteArray): Boolean {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, o)
    val w = o.outWidth; val h = o.outHeight
    return w >= 64 && w % 64 == 0 && (h == w || h * 2 == w)
}

/** Slim-модель: у тонких рук пиксель 54,20 (правая рука, второй слой) прозрачный. */
internal fun isSlimSkin(png: ByteArray): Boolean = runCatching {
    val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return false
    if (b.height * 2 == b.width) return false
    val s = b.width / 64
    android.graphics.Color.alpha(b.getPixel(50 * s + s / 2, 16 * s + s / 2)) == 0 &&
        android.graphics.Color.alpha(b.getPixel(54 * s, 20 * s)) == 0
}.getOrDefault(false)

/** Плоское превью «по грудь» для карточек: голова + торс + руки, второй слой поверх. */
internal fun bustPreview(png: ByteArray): ImageBitmap? = runCatching {
    val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
    val s = src.width / 64
    if (s < 1) return null
    val legacy = src.height * 2 == src.width
    val out = Bitmap.createBitmap(16 * s, 16 * s, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(out)
    fun blit(sx: Int, sy: Int, w: Int, h: Int, dx: Int, dy: Int) =
        c.drawBitmap(src, Rect(sx * s, sy * s, (sx + w) * s, (sy + h) * s), Rect(dx * s, dy * s, (dx + w) * s, (dy + h) * s), null)
    blit(20, 20, 8, 8, 4, 8)                       // торс
    blit(44, 20, 4, 8, 0, 8)                       // правая рука
    if (legacy) blit(44, 20, 4, 8, 12, 8) else blit(36, 52, 4, 8, 12, 8)
    if (!legacy) { blit(20, 36, 8, 8, 4, 8); blit(44, 36, 4, 8, 0, 8); blit(52, 52, 4, 8, 12, 8) }
    blit(8, 8, 8, 8, 4, 0)                         // лицо
    blit(40, 8, 8, 8, 4, 0)                        // шлем
    out.asImageBitmap()
}.getOrNull()

/** Превью плаща: лицевая часть 10×16. */
internal fun capePreview(png: ByteArray): ImageBitmap? = runCatching {
    val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
    val s = maxOf(1, src.width / 64)
    Bitmap.createBitmap(src, 1 * s, 1 * s, 10 * s, 16 * s).asImageBitmap()
}.getOrNull()

private fun dataUrl(png: ByteArray) = "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP)

// ===== 3D-сцена Mine3D Embedded (assets/skin3d) =====

internal class SkinStage {
    var web: WebView? = null
    var ready by mutableStateOf(false)
    private val queue = ArrayList<String>()

    fun run(js: String) {
        val w = web
        if (w == null || !ready) { queue += js; return }
        w.post { w.evaluateJavascript(js, null) }
    }

    fun flush() { val items = queue.toList(); queue.clear(); items.forEach(::run) }
    fun skin(png: ByteArray) = run("rift.skin(${JSONObject.quote(dataUrl(png))})")
    fun cape(png: ByteArray?) = run(if (png == null) "rift.cape(null)" else "rift.cape(${JSONObject.quote(dataUrl(png))})")
    fun anim(id: String) = run("rift.anim('$id')")
    fun shot(id: String) = run("rift.shot('$id')")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SkinStage3D(stage: SkinStage, modifier: Modifier) {
    // Новогодний режим: 3D-шапка на голове, как winterHat в клиенте.
    val hat = RiftPrefs.snow
    LaunchedEffect(hat, stage.ready) { if (stage.ready) stage.run("rift.winterHat($hat)") }
    AndroidView(modifier = modifier, factory = { ctx ->
        WebView(ctx).apply {
            setBackgroundColor(0xFF2A2426.toInt())
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.domStorageEnabled = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            addJavascriptInterface(object {
                @JavascriptInterface fun onReady() { post { stage.ready = true; stage.flush() } }
                @JavascriptInterface fun onError(message: String) { android.util.Log.w("Skin3D", message) }
            }, "RiftSkin")
            stage.web = this
            loadUrl("file:///android_asset/skin3d/index.html")
        }
    }, onRelease = { it.destroy(); stage.web = null; stage.ready = false })
}

private val SHOTS = listOf("hero" to "Герой", "bust" to "Бюст", "back" to "Спина", "discord" to "Discord")
private val ANIMS = listOf(
    "idle" to "Idle", "walk" to "Ходьба", "run" to "Бег", "sneak" to "Присесть", "wave" to "Махать", "hit" to "Удар",
    "hello" to "Привет", "look" to "Кивок", "cool" to "Рука на сердце", "think" to "Думать", "dab" to "Dab",
    "glide" to "Парение", "victory" to "Руки вверх", "sleep" to "Сон", "dance" to "Танец", "sad" to "Грусть"
)

/** Скин текущего аккаунта: Ely.by skinsystem или текстура Mojang. */
private fun accountSkinUrls(me: app.rift.messenger.data.MessengerUser?, provider: String?): List<String> {
    val nick = me?.username.orEmpty()
    val out = ArrayList<String>()
    if (provider == "ely" && nick.isNotBlank()) out += "https://skinsystem.ely.by/skins/${Uri.encode(nick)}.png"
    me?.skinUrl?.takeIf { it.startsWith("http") && !it.contains("/avatar") && !it.contains("/head") }?.let { out += it }
    me?.uuid?.takeIf { it.isNotBlank() }?.let { out += "https://mc-heads.net/skin/${it.replace("-", "")}" }
    if (nick.isNotBlank()) out += "https://mc-heads.net/skin/${Uri.encode(nick)}"
    return out.distinct()
}

@Composable
internal fun SkinsScreen(state: RiftUiState, viewModel: RiftViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stage = remember { SkinStage() }
    var tab by remember { mutableIntStateOf(0) }
    var mine by remember { mutableStateOf(SkinStore.list(ctx)) }
    var account by remember { mutableStateOf<ByteArray?>(null) }
    var selected by remember { mutableStateOf<ByteArray?>(null) }
    var selectedId by remember { mutableStateOf("account") }
    var capes by remember { mutableStateOf<List<SkinApply.Cape>>(emptyList()) }
    val capePng = remember { mutableStateMapOf<String, ByteArray>() }
    var capeId by remember { mutableStateOf<String?>(null) }
    var shot by remember { mutableStateOf<String?>(null) }
    var anim by remember { mutableStateOf("idle") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var openWeb by remember { mutableStateOf<String?>(null) }
    val provider = viewModel.gameProvider

    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    fun show(png: ByteArray, id: String) { selected = png; selectedId = id; stage.skin(png) }

    LaunchedEffect(state.me?.id) {
        for (u in accountSkinUrls(state.me, provider)) {
            val png = SkinApply.fetchPng(u)
            if (png != null && isSkinPng(png)) { account = png; if (selectedId == "account") show(png, "account"); break }
        }
        if (account == null) {
            val steve = withContext(Dispatchers.IO) { runCatching { ctx.assets.open("skin3d/steve.png").use { it.readBytes() } }.getOrNull() }
            if (steve != null) { account = steve; show(steve, "account") }
        }
        capes = viewModel.myCapes()
        capes.forEach { c -> SkinApply.fetchPng(c.url)?.let { capePng[c.id] = it } }
        capes.firstOrNull { it.active }?.let { c -> capeId = c.id; stage.cape(capePng[c.id]) }
    }

    val pickSkin = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val png = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            when {
                png == null -> toast("Не удалось прочитать файл")
                !isSkinPng(png) -> toast("Нужен PNG скина 64×64 или 64×32")
                else -> { val s = SkinStore.add(ctx, "Скин", png); mine = SkinStore.list(ctx); show(png, s.id) }
            }
        }
    }
    val pickCape = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val png = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            if (png == null) { toast("Не удалось прочитать файл"); return@launch }
            val c = SkinStore.add(ctx, "Плащ", png, cape = true); mine = SkinStore.list(ctx)
            capeId = c.id; stage.cape(png)
        }
    }

    val noCape = {
        capeId = null; stage.cape(null)
        scope.launch { val r = viewModel.applyCape(null); status = r.message; openWeb = r.openWeb }
        Unit
    }

    Column(Modifier.fillMaxSize().background(RiftBg)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            McIcon("tabs/skins.svg", 20.dp, tint = RiftText)
            Spacer(Modifier.width(8.dp))
            Text("Скины", color = RiftText, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { selected?.let { stage.skin(it) }; stage.anim(anim) }) {
                McIcon("icons/refresh.svg", 18.dp, tint = RiftMuted, description = "Обновить")
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val density = LocalDensity.current
        val peekPx = with(density) { 150.dp.toPx() }
        val maxPx = with(density) { (maxHeight * 0.8f).toPx() }.coerceAtLeast(peekPx)
        val sheet = remember { Animatable(0f) }
        LaunchedEffect(peekPx) { if (sheet.value < peekPx) sheet.snapTo(peekPx) }
        fun settle(velocity: Float) {
            val target = when {
                velocity < -900f -> maxPx
                velocity > 900f -> peekPx
                sheet.value > (peekPx + maxPx) / 2 -> maxPx
                else -> peekPx
            }
            scope.launch { sheet.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 500f)) }
        }
        val drag = rememberDraggableState { d -> scope.launch { sheet.snapTo((sheet.value - d).coerceIn(peekPx, maxPx)) } }
        val sheetDp = with(density) { sheet.value.coerceAtLeast(peekPx).toDp() }
        // Сцена: занимает всё место над свернутой панелью, модель ничем не перекрыта.
        Box(Modifier.fillMaxWidth().height(maxHeight - 136.dp).background(Color(0xFF2A2426))) {
            SkinStage3D(stage, Modifier.fillMaxSize())
            if (!stage.ready) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = RiftMuted, strokeWidth = 2.dp)
            Row(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SHOTS.forEach { (id, label) ->
                    val on = shot == id
                    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) RiftPanelRaised else Color(0xCC17181B))
                        .clickable { shot = id; stage.shot(id) }.padding(horizontal = 14.dp, vertical = 7.dp)) {
                        Text(label, color = if (on) RiftText else RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Потяните, чтобы повернуть", color = RiftFaint, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Box(Modifier.width(190.dp)) {
                    SelectField(ANIMS, anim, onChange = { id -> anim = id; shot = null; stage.anim(id) }, title = "Анимация")
                }
            }
        }
        // Панель снизу: тянется вверх за ручку, как лист.
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetDp)
            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).background(RiftPanel)) {
            Column(Modifier.fillMaxWidth().draggable(drag, Orientation.Vertical, onDragStopped = { v -> settle(v) })
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    scope.launch { sheet.animateTo(if (sheet.value > (peekPx + maxPx) / 2) peekPx else maxPx, spring(dampingRatio = 0.9f, stiffness = 500f)) }
                }) {
                Box(Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 3.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(RiftBorder))
                }
            // Применить
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (selectedId == "account") "Текущий скин аккаунта" else "Выбран новый скин", color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(status ?: if (provider == "ely") "Аккаунт Ely.by" else "Аккаунт Microsoft", color = RiftMuted, fontSize = 11.sp, maxLines = 2)
                }
                if (openWeb != null) PillButton("Открыть Ely.by", modifier = Modifier.padding(end = 6.dp)) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openWeb))) }
                }
                PillButton(if (busy) "Применяем…" else "Применить", primary = true, enabled = !busy && selected != null && selectedId != "account") {
                    val png = selected ?: return@PillButton
                    busy = true; status = null; openWeb = null
                    scope.launch {
                        val r = viewModel.applySkin(png, isSlimSkin(png))
                        busy = false; status = r.message; openWeb = r.openWeb
                        if (r.ok) { account = png; selectedId = "account" }
                    }
                }
            }
            }
            // Вкладки
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp).clip(RoundedCornerShape(10.dp)).background(RiftBg).padding(3.dp)) {
                listOf("Мои скины", "Мои плащи", "Каталог").forEachIndexed { i, t ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent)
                        .clickable { tab = i }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(t, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            when (tab) {
                0 -> LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        SkinCard(account?.let { remember(it) { bustPreview(it) } }, selectedId == "account",
                            badges = listOf((if (provider == "ely") "Ely.by" else "Лицензия") to RiftBlue, "Выбран" to RiftOnline)) {
                            account?.let { show(it, "account") }
                        }
                    }
                    items(mine.filterNot { it.cape }, key = { it.id }) { s ->
                        val png = remember(s.id) { runCatching { s.file.readBytes() }.getOrNull() }
                        SkinCard(png?.let { remember(s.id) { bustPreview(it) } }, selectedId == s.id,
                            onLong = { SkinStore.remove(ctx, s.id); mine = SkinStore.list(ctx); toast("Скин удалён") }) { png?.let { show(it, s.id) } }
                    }
                    item { AddCard { pickSkin.launch("image/png") } }
                }
                1 -> LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        LabeledCard("Без плаща", capeId == null, onClick = noCape) {
                            Text("×", color = RiftMuted, fontSize = 26.sp)
                        }
                    }
                    item { LabeledCard("Добавить", false, onClick = { pickCape.launch("image/png") }) { Text("+", color = RiftMuted, fontSize = 26.sp) } }
                    items(capes, key = { it.id }) { c ->
                        val img = capePng[c.id]?.let { remember(c.id, it.size) { capePreview(it) } }
                        LabeledCard("Плащ: ${c.name}", capeId == c.id, onClick = {
                            capeId = c.id; stage.cape(capePng[c.id])
                            scope.launch { val r = viewModel.applyCape(c.id); status = r.message; openWeb = r.openWeb }
                        }) { img?.let { PixelImage(it, Modifier.fillMaxHeight(0.8f).aspectRatio(10f / 16f)) } }
                    }
                    items(mine.filter { it.cape }, key = { it.id }) { c ->
                        val png = remember(c.id) { runCatching { c.file.readBytes() }.getOrNull() }
                        val img = png?.let { remember(c.id) { capePreview(it) } }
                        LabeledCard("Свой плащ", capeId == c.id, onClick = { capeId = c.id; stage.cape(png); status = "Свой плащ виден только в предпросмотре" },
                            onLong = { SkinStore.remove(ctx, c.id); mine = SkinStore.list(ctx) }) {
                            img?.let { PixelImage(it, Modifier.fillMaxHeight(0.8f).aspectRatio(10f / 16f)) }
                        }
                    }
                }
                else -> CatalogGrid(onPick = { png -> show(png, "catalog") }, onAdd = { png ->
                    val s = SkinStore.add(ctx, "Скин из каталога", png); mine = SkinStore.list(ctx); show(png, s.id); toast("Добавлено в «Мои скины»")
                })
            }
        }
        }
        }
    }
}

@Composable
private fun PixelImage(img: ImageBitmap, modifier: Modifier) {
    Image(img, null, modifier, contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SkinCard(img: ImageBitmap?, active: Boolean, badges: List<Pair<String, Color>> = emptyList(), onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF17181B))
        .border(if (active) 2.dp else 1.dp, if (active) RiftRed else RiftBorder, RoundedCornerShape(10.dp))
        .combinedClickable(onClick = onClick, onLongClick = onLong)) {
        if (img != null) PixelImage(img, Modifier.fillMaxSize().padding(top = 10.dp))
        else CircularProgressIndicator(Modifier.align(Alignment.Center).size(18.dp), color = RiftFaint, strokeWidth = 2.dp)
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            badges.forEach { (t, c) ->
                Text(t, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(c).padding(horizontal = 6.dp, vertical = 1.dp))
            }
        }
    }
}

@Composable
private fun AddCard(onClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text("+", color = RiftMuted, fontSize = 28.sp)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LabeledCard(label: String, active: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised)
            .border(if (active) 2.dp else 0.dp, if (active) RiftRed else Color.Transparent, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong), contentAlignment = Alignment.Center, content = content)
        Text(label, color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun CatalogGrid(onPick: (ByteArray) -> Unit, onAdd: (ByteArray) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val cache = remember { mutableStateMapOf<String, ByteArray>() }
    val grid = rememberLazyGridState()

    fun load(reset: Boolean) {
        if (loading) return
        loading = true
        val gen = generation
        scope.launch {
            val page = SkinApply.library(query.trim(), if (reset) null else next)
            if (gen != generation) return@launch
            items = if (reset) page.items else (items + page.items).distinctBy { it.second }
            next = page.next
            loading = false
        }
    }
    LaunchedEffect(query) { kotlinx.coroutines.delay(350); generation++; loading = false; load(true) }
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - 6 } }
    LaunchedEffect(nearEnd, next) { if (nearEnd && next != null && items.isNotEmpty()) load(false) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RiftSearchBox(query, { query = it }, "Скин, ник или тег", Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(RiftBg).clickable { generation++; loading = false; load(true) }, contentAlignment = Alignment.Center) {
                McIcon("icons/refresh.svg", 16.dp, tint = RiftMuted, description = "Обновить")
            }
        }
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty() && !loading) Text("Ничего не найдено", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        LazyVerticalGrid(GridCells.Adaptive(104.dp), state = grid, horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(items, key = { it.second }) { (_, texture) ->
                LaunchedEffect(texture) { if (cache[texture] == null) SkinApply.fetchPng(texture)?.let { cache[texture] = it } }
                val png = cache[texture]
                val img = png?.let { remember(texture, it.size) { bustPreview(it) } }
                Box(Modifier.aspectRatio(1f)) {
                    SkinCard(img, false) { png?.let(onPick) }
                    Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xCC000000))
                        .clickable { png?.let(onAdd) }, contentAlignment = Alignment.Center) {
                        Text("+", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (loading) item { Box(Modifier.aspectRatio(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), color = RiftFaint, strokeWidth = 2.dp) } }
        }
    }
}
