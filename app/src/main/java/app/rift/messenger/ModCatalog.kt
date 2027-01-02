package app.rift.messenger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.resolveMessengerAssetUrl
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/*
 * Каталог модов, как вкладка каталога MC-Messenger: поиск, бесконечный список
 * (без страниц — подгрузка при прокрутке вниз), фильтр по типу контента и
 * источник MR (Modrinth, зелёный) / CF (CurseForge, оранжевый).
 * Данные — тем же API сайта, что и у ПК-клиента: /api/catalog/search,
 * /api/catalog/project/{id} и /api/catalog/project/{id}/version. Сайт сам
 * склеивает Modrinth и CurseForge без дублей в режиме «оба».
 */

internal val MR_GREEN = Color(0xFF3BA55D)
internal val CF_ORANGE = Color(0xFFF08A24)

/** Мост хостинга: из «Своих серверов» каталог открывается в режиме установки jar на сервер. */
object CatalogBridge {
    /** Тип контента, который нужен серверу: mod или plugin. */
    var presetType: String? = null
    /** Приёмник файла: url и имя — хостинг сам положит jar в plugins/mods. */
    var install: ((url: String, filename: String) -> Unit)? = null

    fun clear() { presetType = null; install = null }
}

/** Карточка из поиска каталога. */
internal data class CatalogHit(
    val id: String,
    val slug: String,
    val type: String,
    val title: String,
    val description: String,
    val author: String,
    val iconUrl: String?,
    val categories: List<String>,
    val downloads: Long,
    val follows: Long,
    val dateModified: Long,
    val source: String,
    val gallery: List<String>,
    val accent: Color,
    val siteUrl: String
) {
    val isCf: Boolean get() = source == "curseforge"
}

/** Версия проекта: файл .jar/.zip для скачивания. */
internal data class CatalogVersion(
    val id: String,
    val name: String,
    val number: String,
    val releaseType: String,
    val datePublished: Long,
    val downloads: Long,
    val gameVersions: List<String>,
    val loaders: List<String>,
    val fileName: String,
    val size: Long,
    val url: String
)

internal data class CatalogProject(
    val hit: CatalogHit,
    val bodyHtml: String
)

/** Типы контента каталога: официальный значок слева от названия фильтра. */
private data class CatalogType(val key: String, val label: String, val icon: String)
private val CATALOG_TYPES = listOf(
    CatalogType("all", "Все", "catalog/type_all.svg"),
    CatalogType("mod", "Моды", "catalog/type_mod.svg"),
    CatalogType("modpack", "Модпаки", "catalog/type_modpack.svg"),
    CatalogType("shader", "Шейдеры", "catalog/type_shader.svg"),
    CatalogType("resourcepack", "Наборы ресурсов", "catalog/type_resourcepack.svg"),
    CatalogType("plugin", "Плагины", "catalog/type_plugin.svg")
)

/** Официальные знаки платформ: Modrinth — из ассетов MC-Messenger, CurseForge — из набора самой Modrinth. */
private fun sourceTitle(key: String): String = when (key) { "cf" -> "CurseForge"; "both" -> "Обе платформы"; else -> "Modrinth" }
private fun sourceTone(key: String): Color = when (key) { "cf" -> CF_ORANGE; "both" -> RiftBlue; else -> MR_GREEN }
private fun nextSource(key: String): String = when (key) { "mr" -> "cf"; "cf" -> "both"; else -> "mr" }

/** Картинки Modrinth/CurseForge часть провайдеров не открывает — идём через прокси сайта. */
internal fun catalogImage(url: String?): String? {
    val u = url?.takeIf { it.isNotBlank() } ?: return null
    if (u.contains("/api/catalog/image")) return u
    if (u.startsWith("http://") || u.startsWith("https://")) {
        val proxied = listOf("cdn.modrinth.com", "media.forgecdn.net", "media.forgecdn.net").any { u.contains(it) }
        if (proxied) return app.rift.messenger.data.Edge.base + "api/catalog/image?url=" +
            java.net.URLEncoder.encode(u, "UTF-8")
        return u
    }
    return resolveMessengerAssetUrl(u).takeIf { it.isNotBlank() }
}

internal object CatalogApi {
    private fun parseHit(o: JSONObject): CatalogHit = CatalogHit(
        id = o.optString("project_id").ifBlank { o.optString("slug", o.optString("id", "")) },
        slug = o.optString("slug"),
        type = o.optString("project_type", o.optString("link_type", "mod")),
        title = o.optString("title", "Без названия"),
        description = o.optString("description"),
        author = o.optString("author"),
        iconUrl = o.optString("icon_url").takeIf { it.isNotBlank() },
        categories = o.optJSONArray("categories")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { s -> s.isNotBlank() } } }.orEmpty(),
        downloads = o.optLong("downloads", 0),
        follows = o.optLong("follows", 0),
        dateModified = runCatching { java.time.Instant.parse(o.optString("date_modified", o.optString("date_created"))).toEpochMilli() }.getOrDefault(0L),
        source = o.optString("source", "modrinth"),
        gallery = buildList {
            o.optJSONArray("gallery")?.let { g ->
                for (i in 0 until g.length()) {
                    val item = g.optString(i)
                    if (item.isNotBlank()) add(item)
                }
            }
            o.optString("featured_gallery").takeIf { it.isNotBlank() }?.let { if (it !in this) add(it) }
        },
        accent = o.optLong("color", -1).takeIf { it > 0 }?.let { parseColor("#%06X".format(it and 0xFFFFFF), MR_GREEN) } ?: MR_GREEN,
        siteUrl = o.optString("curseforge_url").takeIf { it.isNotBlank() }
            ?: "https://modrinth.com/${o.optString("project_type", "mod")}/${o.optString("slug")}"
    )

    private fun parseVersion(o: JSONObject): CatalogVersion {
        val file = o.optJSONObject("file")
        return CatalogVersion(
            id = o.optString("id"),
            name = o.optString("name").ifBlank { o.optString("version_number") },
            number = o.optString("version_number"),
            releaseType = o.optString("version_type", "release"),
            datePublished = runCatching { java.time.Instant.parse(o.optString("date_published")).toEpochMilli() }.getOrDefault(0L),
            downloads = o.optLong("downloads", 0),
            gameVersions = o.optJSONArray("game_versions")?.let { a -> (0 until minOf(a.length(), 8)).map { i -> a.optString(i) } }.orEmpty(),
            loaders = o.optJSONArray("loaders")?.let { a -> (0 until a.length()).map { i -> a.optString(i) } }.orEmpty(),
            fileName = file?.optString("filename").orEmpty().ifBlank { o.optString("version_number") + ".jar" },
            size = file?.optLong("size", 0) ?: 0L,
            url = file?.optString("url").orEmpty()
        )
    }

    private suspend fun get(url: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        app.rift.messenger.data.Edge.client.newCall(
            Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", "Undefined-Client").build()
        ).execute().use { res ->
            res.code to res.body?.string().orEmpty()
        }
    }

    suspend fun search(query: String, type: String, source: String, offset: Int, limit: Int = 24): Result<Pair<List<CatalogHit>, Int>> = runCatching {
        val params = StringBuilder("?limit=").append(limit).append("&offset=").append(offset)
            .append("&source=").append(source).append("&index=relevance")
        if (query.isNotBlank()) params.append("&query=").append(java.net.URLEncoder.encode(query, "UTF-8"))
        if (type != "all") params.append("&type=").append(type)
        val (code, body) = get(app.rift.messenger.data.Edge.base + "api/catalog/search" + params)
        if (code !in 200..299) error("Каталог ответил HTTP $code")
        val o = JSONObject(body)
        val hits = o.optJSONArray("hits") ?: JSONArray()
        (0 until hits.length()).mapNotNull { i -> hits.optJSONObject(i)?.let(::parseHit) } to o.optInt("total_hits", hits.length())
    }

    suspend fun project(id: String): Result<CatalogProject> = runCatching {
        val (code, body) = get(app.rift.messenger.data.Edge.base + "api/catalog/project/" + java.net.URLEncoder.encode(id, "UTF-8"))
        if (code !in 200..299) error("Проект недоступен: HTTP $code")
        val o = JSONObject(body)
        val p = o.optJSONObject("project") ?: o
        CatalogProject(parseHit(p), p.optString("body_html"))
    }

    suspend fun versions(id: String): Result<List<CatalogVersion>> = runCatching {
        val (code, body) = get(app.rift.messenger.data.Edge.base + "api/catalog/project/" + java.net.URLEncoder.encode(id, "UTF-8") + "/version")
        if (code !in 200..299) error("Версии недоступны: HTTP $code")
        val arr = runCatching { JSONArray(body) }.getOrElse { JSONObject(body).optJSONArray("versions") ?: JSONArray() }
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseVersion) }
    }

    /** Скачивание выбранного файла в «Загрузки/Rift», как github_download у Pixi. */
    suspend fun download(context: android.content.Context, version: CatalogVersion): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(version.url.isNotBlank()) { "У версии нет файла" }
            val name = version.fileName.ifBlank { "mod-${System.currentTimeMillis()}.jar" }
            val request = Request.Builder().url(version.url).header("User-Agent", "Undefined-Client").build()
            app.rift.messenger.data.Edge.client.newCall(request).execute().use { res ->
                require(res.isSuccessful) { "Сайт ответил HTTP ${res.code}" }
                val source = res.body ?: error("Пустой ответ")
                val where: String
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/java-archive")
                        put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Rift")
                    }
                    val uri = context.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Не удалось создать файл")
                    context.contentResolver.openOutputStream(uri)?.use { out -> source.byteStream().copyTo(out) }
                    where = "Загрузки/Rift/$name"
                } else {
                    val dir = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "Rift").apply { mkdirs() }
                    val file = java.io.File(dir, name)
                    file.outputStream().use { out -> source.byteStream().copyTo(out) }
                    where = file.absolutePath
                }
                where
            }
        }
    }
}

@Composable
internal fun ModCatalogScreen(onBack: () -> Unit, onAskAgent: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(CatalogBridge.presetType ?: "all") }
    var source by remember { mutableStateOf("mr") } // MR зелёный по умолчанию, как в задании
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf<List<CatalogHit>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var offset by remember { mutableStateOf(0) }
    var detail by remember { mutableStateOf<CatalogHit?>(null) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var downloadNote by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    fun promptFor(hit: CatalogHit) = "Расскажи подробнее про ${hit.title} (${if (hit.isCf) "CurseForge" else "Modrinth"})" +
        " — что он делает, с какими версиями и загрузчиками работает и на что обратить внимание перед установкой?"

    LaunchedEffect(query, type, source, refresh) {
        delay(280) // чтобы поиск не дёргался на каждом символе
        loading = true; error = null
        val r = CatalogApi.search(query.trim(), type, source, offset = 0)
        r.onSuccess { (list, count) -> hits = list; total = count; offset = list.size }
        r.onFailure { error = it.message; hits = emptyList(); total = 0; offset = 0 }
        loading = false
    }

    fun loadMore() {
        if (loadingMore || loading || offset >= total) return
        loadingMore = true
        scope.launch {
            val r = CatalogApi.search(query.trim(), type, source, offset = offset)
            r.onSuccess { (list, _) -> hits = hits + list; offset += list.size }
            r.onFailure { error = it.message }
            loadingMore = false
        }
    }

    // Бесконечный список: дотянулись до конца — грузим следующую порцию.
    LaunchedEffect(listState, hits.size, total) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (hits.isNotEmpty() && last >= hits.size - 4) loadMore() }
    }

    fun download(hit: CatalogHit, version: CatalogVersion) {
        if (downloading != null || version.url.isBlank()) return
        downloading = hit.id
        downloadNote = null
        scope.launch {
            val r = CatalogApi.download(context, version)
            r.onSuccess { downloadNote = "Сохранено: $it"; CatalogBridge.install?.invoke(version.url, version.fileName) }
            r.onFailure { downloadNote = "Не удалось скачать: ${it.message}" }
            downloading = null
        }
    }

    Column(Modifier.fillMaxSize().background(RiftBg)) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
            McIcon("tabs/modscatalog.svg", 18.dp, tint = RiftText)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Каталог модов", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Modrinth и CurseForge · скачивание в «Загрузки»", color = RiftMuted, fontSize = 11.sp)
            }
        }
        HorizontalDivider(color = RiftBorder)

        // Панель поиска: закреплена сверху и идёт вместе с пользователем при прокрутке.
        Column(Modifier.fillMaxWidth().background(RiftPanel).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RiftSearchBox(query, { query = it }, "Найти моды, модпаки, шейдеры…")
            // Источник: одна переключаемая плашка — Modrinth (зелёная) → CurseForge (оранжевая) → обе без дублей.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Источник", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                val tone by animateColorAsState(sourceTone(source), tween(if (RiftPrefs.animations) 160 else 0), label = "sourceTone")
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(tone)
                    .border(1.dp, tone, RoundedCornerShape(14.dp))
                    .clickable { Sounds.tap(); source = nextSource(source) }
                    .padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (source == "both") {
                        // Обе платформы сразу: официальные знаки рядом, без наложений.
                        McIcon("catalog/modrinth.png", 15.dp, tint = Color.White)
                        Spacer(Modifier.width(4.dp))
                        McIcon("catalog/curseforge.svg", 12.dp, tint = Color.White)
                    } else {
                        McIcon(if (source == "cf") "catalog/curseforge.svg" else "catalog/modrinth.png", 15.dp, tint = Color.White)
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(sourceTitle(source), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    McIcon("tabs/arrowExpandTabs.svg", 11.dp, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.rotate(90f))
                }
                Spacer(Modifier.weight(1f))
                Text(if (total > 0) "Найдено: $total" else "", color = RiftMuted, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CATALOG_TYPES.forEach { t ->
                    val on = type == t.key
                    Row(Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) RiftRed else RiftPanelSoft)
                        .clickable { Sounds.tap(); type = t.key }.padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        McIcon(t.icon, 13.dp, tint = if (on) Color.White else RiftMuted)
                        Spacer(Modifier.width(6.dp))
                        Text(t.label, color = if (on) Color.White else RiftMuted, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
        HorizontalDivider(color = RiftBorder)

        if (CatalogBridge.install != null) {
            Row(Modifier.fillMaxWidth().background(RiftPanel).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Установка на сервер: выберите файл и нажмите «Скачать»", color = RiftOnline, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                Text("Отменить", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.clickable { CatalogBridge.clear() }.padding(6.dp))
            }
            HorizontalDivider(color = RiftBorder)
        }

        downloadNote?.let { note ->
            Text(note, color = if (note.startsWith("Сохранено")) RiftOnline else RiftDnd, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().clickable { downloadNote = null }.padding(horizontal = 14.dp, vertical = 6.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && hits.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(26.dp), color = RiftRed, strokeWidth = 2.5.dp)
                error != null && hits.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Каталог не открылся", color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(error.orEmpty(), color = RiftMuted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 30.dp))
                    PillButton("Повторить", primary = true) { error = null; refresh++ }
                }
                hits.isEmpty() -> EmptyState("Ничего не найдено", "Попробуйте другой запрос или источник.")
                else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(hits, key = { it.id + "_" + it.source }) { hit ->
                        CatalogCard(
                            hit = hit,
                            downloading = downloading == hit.id,
                            onDetails = { detail = hit },
                            onAskAgent = { onAskAgent(promptFor(hit)) },
                            onDownload = {
                                scope.launch {
                                    val versions = CatalogApi.versions(hit.id).getOrNull().orEmpty()
                                    val best = versions.firstOrNull { it.releaseType == "release" && it.url.isNotBlank() } ?: versions.firstOrNull { it.url.isNotBlank() }
                                    if (best != null) download(hit, best) else downloadNote = "У мода пока нет файлов для скачивания"
                                }
                            }
                        )
                    }
                    item(key = "loader") {
                        Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                            if (loadingMore) CircularProgressIndicator(Modifier.size(20.dp), color = RiftMuted, strokeWidth = 2.dp)
                            else if (offset >= total && total > 0) Text("Это всё, что нашлось", color = RiftFaint, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    detail?.let { hit ->
        CatalogDetail(
            hit = hit,
            downloading = downloading == hit.id,
            onAskAgent = { onAskAgent(promptFor(hit)) },
            onDownload = { v -> download(hit, v) },
            onDismiss = { detail = null }
        )
    }
}

/** Карточка результата: значок, описание, «Подробнее», «Спросить у Агента», «Скачать». */
@Composable
private fun CatalogCard(
    hit: CatalogHit,
    downloading: Boolean,
    onDetails: () -> Unit,
    onAskAgent: () -> Unit,
    onDownload: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).clip(RoundedCornerShape(12.dp)).background(RiftPanel)
        .border(1.dp, RiftBorder, RoundedCornerShape(12.dp)).clickable { Sounds.tap(); onDetails() }.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised)) {
                val icon = catalogImage(hit.iconUrl)
                if (icon != null) AsyncImage(icon, hit.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Text(hit.title.firstOrNull()?.uppercase() ?: "M", color = RiftText, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(hit.title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    SourceBadge(hit)
                }
                if (hit.author.isNotBlank()) Text("автор · ${hit.author}", color = RiftMuted, fontSize = 11.sp)
            }
        }
        if (hit.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(hit.description, color = RiftMuted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("catalog/stat_downloads.svg", humanCount(hit.downloads), "Скачивания")
            Stat("catalog/stat_follows.svg", humanCount(hit.follows), "Нравится")
            if (hit.dateModified > 0) Stat("catalog/stat_updated.svg", relativeDays(hit.dateModified), "Обновлён")
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CatalogPill("Подробнее", "icons/About.svg") { onDetails() }
            CatalogPill("Спросить у Агента", "tabs/ai.svg") { onAskAgent() }
            Spacer(Modifier.weight(1f))
            CatalogPill(if (downloading) "…" else "Скачать", "icons/import.svg", filled = true) { onDownload() }
        }
    }
}

/** Знак платформы: официальные логотипы Modrinth и CurseForge без перекраски. */
@Composable
internal fun SourceBadge(hit: CatalogHit, large: Boolean = false) {
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(RiftPanelSoft)
        .border(1.dp, RiftBorder, RoundedCornerShape(6.dp))
        .padding(horizontal = if (large) 8.dp else 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        McIcon(if (hit.isCf) "catalog/curseforge.svg" else "catalog/modrinth.png", if (large) 15.dp else 12.dp, tint = null)
        Spacer(Modifier.width(5.dp))
        Text(if (hit.isCf) "CurseForge" else "Modrinth", color = RiftMuted,
            fontSize = if (large) 11.sp else 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Stat(icon: String, value: String, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        McIcon(icon, 12.dp, tint = RiftMuted)
        Spacer(Modifier.width(4.dp))
        Text(value, color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CatalogPill(label: String, icon: String?, filled: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).background(if (filled) RiftRed else RiftPanelRaised)
        .clickable { Sounds.tap(); onClick() }.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            McIcon(icon, 13.dp, tint = if (filled) Color.White else RiftText)
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = if (filled) Color.White else RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Страница проекта: реальная карточка мода, как «Подробнее» в каталоге ПК-клиента. */
@Composable
private fun CatalogDetail(
    hit: CatalogHit,
    downloading: Boolean,
    onAskAgent: () -> Unit,
    onDownload: (CatalogVersion) -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var project by remember { mutableStateOf<CatalogProject?>(null) }
    var versions by remember { mutableStateOf<List<CatalogVersion>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var fail by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(0) } // 0 описание, 1 версии, 2 галерея

    LaunchedEffect(hit.id) {
        val p = CatalogApi.project(hit.id)
        val v = CatalogApi.versions(hit.id)
        p.onSuccess { project = it }
        v.onSuccess { versions = it }
        fail = if (p.isFailure && v.isFailure) (p.exceptionOrNull()?.message ?: "Не удалось открыть проект") else null
        busy = false
    }
    BackHandler { onDismiss() }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(Modifier.fillMaxSize().background(RiftBg).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { McIcon("icons/back.svg", 20.dp, tint = RiftText, description = "Назад") }
                Column(Modifier.weight(1f)) {
                    Text(hit.title, color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (hit.isCf) "CurseForge" else "Modrinth", color = RiftMuted, fontSize = 11.sp)
                }
                IconButton(onClick = { runCatching { uriHandler.openUri(hit.siteUrl) } }) {
                    McIcon("newchatV2/MenuIcons/copy-link.svg", 18.dp, tint = RiftMuted, description = "Открыть в браузере")
                }
            }
            HorizontalDivider(color = RiftBorder)
            when {
                busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), color = RiftRed, strokeWidth = 2.5.dp) }
                fail != null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("Не удалось открыть проект", color = RiftText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(fail.orEmpty(), color = RiftMuted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                else -> Column(Modifier.fillMaxSize()) {
                    // Шапка проекта: значок, автор, статистика, бейдж источника.
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(RiftPanelRaised)) {
                                val icon = catalogImage(hit.iconUrl)
                                if (icon != null) AsyncImage(icon, hit.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                else Text(hit.title.firstOrNull()?.uppercase() ?: "M", color = RiftText, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(hit.title, color = RiftText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    Spacer(Modifier.width(8.dp))
                                    SourceBadge(hit, large = true)
                                }
                                if (hit.author.isNotBlank()) Text("автор · ${hit.author}", color = RiftMuted, fontSize = 12.sp)
                                Spacer(Modifier.height(4.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Stat("catalog/stat_downloads.svg", humanCount(hit.downloads), "Скачивания")
                                    Stat("catalog/stat_follows.svg", humanCount(hit.follows), "Нравится")
                                    if (hit.dateModified > 0) Stat("catalog/stat_updated.svg", relativeDays(hit.dateModified), "Обновлён")
                                }
                            }
                        }
                        if (hit.categories.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                hit.categories.take(6).forEach { c ->
                                    Text(c, color = RiftMuted, fontSize = 11.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(RiftPanelSoft).padding(horizontal = 8.dp, vertical = 3.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CatalogPill("Спросить у Агента", "tabs/ai.svg") { onAskAgent() }
                            Spacer(Modifier.weight(1f))
                            CatalogPill(if (downloading) "…" else "Скачать последнюю", "icons/import.svg", filled = true) {
                                val best = versions.firstOrNull { it.releaseType == "release" && it.url.isNotBlank() } ?: versions.firstOrNull { it.url.isNotBlank() }
                                if (best != null) onDownload(best)
                            }
                        }
                    }
                    HorizontalDivider(color = RiftBorder)
                    // Вкладки, как в модалке проекта ПК-клиента: описание, версии, галерея.
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                        listOf("Описание", "Версии", "Галерея").forEachIndexed { i, label ->
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent)
                                .clickable { Sounds.tap(); tab = i }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    HorizontalDivider(color = RiftBorder)
                    Box(Modifier.weight(1f)) {
                        val html = project?.bodyHtml.orEmpty()
                        when (tab) {
                            0 -> if (html.isBlank()) EmptyState("Описание пустое") else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                HtmlBlocks(html)
                            }
                            1 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                                if (versions.isEmpty()) item { EmptyState("У проекта пока нет версий") }
                                items(versions, key = { it.id }) { v ->
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(v.name, color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val meta = buildList {
                                                    if (v.loaders.isNotEmpty()) add(v.loaders.joinToString("/"))
                                                    if (v.gameVersions.isNotEmpty()) add("MC " + v.gameVersions.take(3).joinToString(", "))
                                                    add("↓ ${humanCount(v.downloads)}")
                                                    if (v.size > 0) add(humanSize(v.size))
                                                }
                                                Text(meta.joinToString(" · "), color = RiftMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            when (v.releaseType) {
                                                "beta", "alpha" -> {
                                                    Text(v.releaseType, color = RiftIdle, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                                                }
                                            }
                                            CatalogPill(if (downloading) "…" else "Скачать", null, filled = true) { onDownload(v) }
                                        }
                                    }
                                }
                            }
                            else -> if (hit.gallery.isEmpty()) EmptyState("Галерея пустая", "Скриншоты появятся, когда автор их добавит.")
                            else LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                gridItems(hit.gallery) { url ->
                                    AsyncImage(catalogImage(url), "Галерея", Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised), contentScale = ContentScale.Crop)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Простой рендер body_html проекта: заголовки, абзацы, списки и ссылки.
 * Ровно то, что ПК-клиент показывает на странице «Подробнее».
 */
@Composable
private fun HtmlBlocks(html: String) {
    val uriHandler = LocalUriHandler.current
    val blocks = remember(html) { parseHtmlBlocks(html) }
    blocks.forEach { b ->
        when (b.kind) {
            "h" -> Text(b.text, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            "li" -> Row(verticalAlignment = Alignment.Top) {
                Text("•", color = RiftMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp, end = 8.dp))
                HtmlText(b.text) { runCatching { uriHandler.openUri(it) } }
            }
            // Цитата: полоса слева, как в проекте ПК-клиента.
            "q" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(3.dp).heightIn(min = 18.dp).clip(RoundedCornerShape(2.dp)).background(RiftBorder))
                Spacer(Modifier.width(10.dp))
                HtmlText(b.text) { runCatching { uriHandler.openUri(it) } }
            }
            // Картинка из описания: через прокси сайта, без искажения пропорций.
            "img" -> {
                val url = catalogImage(b.text)
                if (url != null) AsyncImage(
                    url, "Изображение из описания",
                    Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(10.dp)).background(RiftPanelRaised)
                        .border(1.dp, RiftBorder, RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Fit
                )
            }
            else -> HtmlText(b.text) { runCatching { uriHandler.openUri(it) } }
        }
    }
}

private data class HtmlBlock(val kind: String, val text: String)

/** Маркеры картинок в разобранном описании: src между ними. */
private const val IMG_OPEN = '\u0005'
private const val IMG_CLOSE = '\u0006'

/** Разбор HTML в блоки без WebView: заголовки, абзацы, списки, цитаты, картинки и ссылки. */
private fun parseHtmlBlocks(html: String): List<HtmlBlock> {
    var src = html
        .replace(Regex("(?is)<(script|style|noscript)[\\s>].*?</\\1>"), " ")
        // Картинка-ссылка (бейджи) и одиночная картинка — на своих местах.
        .replace(Regex("(?is)<a[^>]*>\\s*<img[^>]*src=\"([^\"]+)\"[^>]*>\\s*</a>")) { m -> "$IMG_OPEN${m.groupValues[1]}$IMG_CLOSE" }
        .replace(Regex("(?is)<img[^>]*src=\"([^\"]+)\"[^>]*>")) { m -> "$IMG_OPEN${m.groupValues[1]}$IMG_CLOSE" }
        .replace(Regex("(?is)<br\\s*/?>"), "\n")
        .replace(Regex("(?is)</p>"), "\n\n")
        .replace(Regex("(?is)</h[1-6]>"), "\n\n")
        .replace(Regex("(?is)</li>"), "\n")
        .replace(Regex("(?is)</div>"), "\n")
    src = Regex("(?is)<h([1-6])[^>]*>(.*?)</h\\1>", RegexOption.DOT_MATCHES_ALL).replace(src) { m ->
        "\u0001h\u0001${htmlText(m.groupValues[2])}\u0002\n\n"
    }
    src = Regex("(?is)<li[^>]*>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).replace(src) { m ->
        "\u0001li\u0001${htmlText(m.groupValues[1])}\u0002\n"
    }
    src = Regex("(?is)<blockquote[^>]*>(.*?)</blockquote>", RegexOption.DOT_MATCHES_ALL).replace(src) { m ->
        "\u0001q\u0001${htmlText(m.groupValues[1])}\u0002\n\n"
    }
    src = Regex("(?is)<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).replace(src) { m ->
        "\u0001p\u0001${htmlText(m.groupValues[1])}\u0002\n\n"
    }
    src = htmlText(src)
    val out = ArrayList<HtmlBlock>()
    src.split('\n').forEach { line ->
        val clean = line.trim('\n', ' ', '\u0002')
        when {
            clean.isBlank() -> {}
            clean.startsWith("\u0001h\u0001") -> out += HtmlBlock("h", clean.removePrefix("\u0001h\u0001"))
            clean.startsWith("\u0001li\u0001") -> out += HtmlBlock("li", clean.removePrefix("\u0001li\u0001"))
            clean.startsWith("\u0001q\u0001") -> out += HtmlBlock("q", clean.removePrefix("\u0001q\u0001"))
            else -> out += HtmlBlock("p", clean.removePrefix("\u0001p\u0001"))
        }
    }
    // Объединяем подряд идущие пункты списка, чтобы текст не рвался на абзацы.
    val merged = ArrayList<HtmlBlock>()
    for (b in out) {
        val last = merged.lastOrNull()
        if (b.kind == "li" && last?.kind == "li") merged[merged.size - 1] = last.copy(text = last.text + "\n" + b.text)
        else merged += b
    }
    // Картинки выделяем в собственные блоки; текст до и после сохраняем.
    val expanded = ArrayList<HtmlBlock>()
    for (b in merged) {
        if (!b.text.contains(IMG_OPEN)) { expanded += b; continue }
        var rest = b.text
        while (rest.isNotEmpty()) {
            val at = rest.indexOf(IMG_OPEN)
            if (at < 0) { if (rest.isNotBlank()) expanded += HtmlBlock(b.kind, rest.trim(' ', '\n')); break }
            if (at > 0 && rest.substring(0, at).trim(' ', '\n').isNotEmpty())
                expanded += HtmlBlock(b.kind, rest.substring(0, at).trim(' ', '\n'))
            val end = rest.indexOf(IMG_CLOSE, at)
            if (end < 0) { expanded += HtmlBlock(b.kind, rest.substring(at).trim(' ', '\n')); break }
            expanded += HtmlBlock("img", rest.substring(at + 1, end))
            rest = rest.substring(end + 1)
        }
    }
    return expanded.filter { it.text.isNotBlank() }
}

private fun htmlText(raw: String): String = raw
    .replace(Regex("(?is)<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")) { m ->
        val href = m.groupValues[1]
        val label = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
        if (label.isBlank()) href else "\u0003$label \u2197\u0004$href\u0004"
    }
    .replace(Regex("(?is)<(strong|b)>"), "**").replace(Regex("(?is)</(strong|b)>"), "**")
    .replace(Regex("(?is)<(em|i)>"), "").replace(Regex("(?is)</(em|i)>"), "")
    .replace(Regex("(?is)<code>"), "`").replace(Regex("(?is)</code>"), "`")
    .replace(Regex("<[^>]+>"), " ")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
    .replace(Regex("[ \\t]+"), " ")
    .trim()

/** Текст с **жирным**, `код` и ссылками \u0003текст\u0004url\u0004. */
@Composable
private fun HtmlText(raw: String, onLink: (String) -> Unit) {
    val spans = remember(raw) { buildCatalogText(raw) }
    @Suppress("DEPRECATION")
    androidx.compose.foundation.text.ClickableText(
        spans,
        style = androidx.compose.ui.text.TextStyle(color = RiftText, fontSize = 14.sp, lineHeight = 20.sp),
        onClick = { off -> spans.getStringAnnotations("link", off, off).firstOrNull()?.let { onLink(it.item) } }
    )
}

private fun buildCatalogText(raw: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    var i = 0
    while (i < raw.length) {
        when {
            raw.startsWith("**", i) && raw.indexOf("**", i + 2) > i + 1 -> {
                val end = raw.indexOf("**", i + 2)
                withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(raw.substring(i + 2, end)) }
                i = end + 2
            }
            raw[i] == '`' && raw.indexOf('`', i + 1) > i -> {
                val end = raw.indexOf('`', i + 1)
                withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)) { append(raw.substring(i + 1, end)) }
                i = end + 1
            }
            raw[i] == '\u0003' -> {
                val mid = raw.indexOf('\u0004', i)
                val end = if (mid >= 0) raw.indexOf('\u0004', mid + 1) else -1
                if (mid < 0 || end < 0) { append(raw.substring(i)); i = raw.length }
                else {
                    val label = raw.substring(i + 1, mid)
                    val url = raw.substring(mid + 1, end)
                    pushStringAnnotation("link", url)
                    withStyle(androidx.compose.ui.text.SpanStyle(color = RiftBlue, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)) { append(label) }
                    pop()
                    i = end + 1
                }
            }
            else -> { append(raw[i]); i++ }
        }
    }
}

internal fun humanCount(v: Long): String = when {
    v >= 1_000_000 -> "%.1fM".format(v / 1_000_000f)
    v >= 1_000 -> "%.1fK".format(v / 1_000f)
    else -> v.toString()
}

internal fun relativeDays(ts: Long): String {
    val days = (System.currentTimeMillis() - ts) / 86_400_000L
    return when {
        days <= 0 -> "сегодня"
        days == 1L -> "вчера"
        days < 30 -> "$days дн."
        days < 365 -> "${days / 30} мес."
        else -> "${days / 365} г."
    }
}
