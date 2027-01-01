package app.rift.messenger

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.data.Edge
import app.rift.messenger.data.MessengerUser
import app.rift.messenger.data.resolveMessengerAssetUrl
import app.rift.messenger.security.TokenVault
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class Post(
    val id: String,
    val author: MessengerUser?,
    val authorName: String,
    val title: String,
    val body: String,
    val time: Long,
    val images: List<String>,
    val likes: Int,
    val liked: Boolean,
    val comments: Int,
    val reposts: Int,
    val views: Int,
    val repostOf: Post? = null,
    val canDelete: Boolean = false,
    val official: Boolean = false,
    val clanIcon: String? = null
) {
    val authorId: String get() = author?.id.orEmpty()
}

private class Feed(val posts: List<Post>, val following: Set<String>, val suggestions: List<Suggestion>)
private data class Suggestion(val user: MessengerUser, val followers: Int)

private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

private fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: optJSONObject("data")?.optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

private suspend fun call(context: Context, path: String, send: JSONObject? = null, method: String? = null): JSONObject =
    withContext(Dispatchers.IO) {
        val request = Request.Builder().url(Edge.base + path)
            .header("Authorization", "Bearer " + TokenVault(context).readToken().orEmpty())
        val body = (send ?: JSONObject()).toString().toRequestBody("application/json".toMediaType())
        when {
            method != null -> request.method(method, if (method == "DELETE" && send == null) null else body)
            send != null -> request.post(body)
        }
        Edge.client.newCall(request.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            check(response.isSuccessful) { app.rift.messenger.data.errorText(text) ?: "HTTP ${response.code}" }
            if (text.isBlank() || !text.trimStart().startsWith("{")) JSONObject() else JSONObject(text)
        }
    }

private fun userOf(o: JSONObject?): MessengerUser? {
    o ?: return null
    val id = o.text("id").ifBlank { return null }
    return MessengerUser(
        id = id, uuid = o.text("uuid").ifBlank { null }, username = o.text("username").ifBlank { null },
        provider = o.text("provider").ifBlank { null }, skinUrl = o.text("skinUrl").ifBlank { o.text("skin_url") }.ifBlank { null },
        avatarUrl = o.text("avatarUrl").ifBlank { null }, verified = o.optBoolean("verified")
    )
}

private fun time(raw: Any?): Long = when (raw) {
    is Number -> raw.toLong().let { if (it < 1_000_000_000_000L) it * 1000 else it }
    is String -> raw.toLongOrNull()?.let { if (it < 1_000_000_000_000L) it * 1000 else it }
        ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
    else -> 0L
}

private fun parsePost(p: JSONObject): Post {
    val author = p.optJSONObject("author")
    val user = userOf(author?.optJSONObject("user"))
    val clan = author?.optJSONObject("clan")
    val reactions = p.optJSONObject("reactions")
    val counts = reactions?.optJSONObject("counts")
    val mine = reactions?.optJSONArray("mine")
    return Post(
        id = p.text("id"),
        author = user,
        authorName = user?.username ?: clan?.text("name")?.ifBlank { null } ?: author?.text("name").orEmpty(),
        title = p.text("title"),
        body = p.text("bodyMd"),
        time = time(p.opt("createdAt")),
        images = p.objects("attachments").filter {
            val mime = it.text("mime").ifBlank { it.text("type") }
            !mime.startsWith("video")
        }.map { resolveMessengerAssetUrl(it.text("url")) }.filter { it.isNotBlank() },
        likes = counts?.keys()?.asSequence()?.sumOf { counts.optInt(it) } ?: 0,
        liked = mine != null && mine.length() > 0,
        comments = p.optInt("commentCount"),
        reposts = p.optInt("repostCount"),
        views = p.optInt("views"),
        repostOf = p.optJSONObject("repostOf")?.let { runCatching { parsePost(it) }.getOrNull() },
        canDelete = p.optBoolean("canDelete"),
        clanIcon = clan?.text("iconUrl")?.ifBlank { null }
    )
}

private suspend fun loadFeed(context: Context): Feed {
    val json = call(context, "api/messenger/social/feed?channel=community&limit=40")
    val ids = json.optJSONArray("followingIds") ?: JSONArray()
    val suggestions = json.objects("suggestions").mapNotNull { s ->
        val u = userOf(s.optJSONObject("user") ?: s) ?: return@mapNotNull null
        Suggestion(u, s.optInt("followers", s.optInt("followersCount")))
    }
    return Feed(
        json.objects("posts").mapNotNull { runCatching { parsePost(it) }.getOrNull() },
        (0 until ids.length()).map { ids.optString(it) }.toSet(),
        suggestions
    )
}

private suspend fun loadArticles(context: Context): List<Post> =
    call(context, "api/news?lang=ru&limit=20").objects("posts").map {
        val cover = it.text("cover").ifBlank { it.text("image") }
        val media = it.objects("media").filter { m -> m.text("type") != "video" }.map { m -> m.text("url") }
        Post(
            id = "news:" + it.text("id"),
            author = null,
            authorName = "Undefined Client",
            title = it.text("title"),
            body = it.text("summary").ifBlank { it.text("content") },
            time = time(it.opt("publishedAt") ?: it.opt("date")),
            images = (listOf(cover) + media).filter(String::isNotBlank).map { u -> resolveMessengerAssetUrl(u) }.distinct(),
            likes = 0, liked = false, comments = 0, reposts = 0, views = it.optInt("views"), official = true
        )
    }

/** Для уведомлений: самая свежая статья и самый свежий пост ленты. */
internal object NewsFeed {
    suspend fun latest(context: Context): List<Pair<String, Post>> {
        val out = mutableListOf<Pair<String, Post>>()
        runCatching { loadArticles(context).maxByOrNull { it.time } }.getOrNull()?.let { out += "articles" to it }
        runCatching { loadFeed(context).posts.maxByOrNull { it.time } }.getOrNull()?.let { out += "community" to it }
        return out
    }
}

private fun stamp(time: Long): String =
    if (time <= 0) "" else SimpleDateFormat("dd.MM.yyyy 'в' HH:mm", Locale("ru")).format(Date(time))

/** Уменьшенный JPEG в data URL, как fileToJpegDataUrl в MC-Messenger. */
private suspend fun jpegDataUrl(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Не удалось прочитать фото")
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    var sample = 1
    while (maxOf(opts.outWidth, opts.outHeight) / sample > 2560) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: error("Это не изображение")
    val scale = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
    val scaled = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
    val out = ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, out)
    "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

@Composable
private fun PostAction(icon: String, count: Int?, tint: Color = RiftText, onClick: (() -> Unit)?) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        McIcon(icon, 17.dp, tint = tint)
        if (count != null) {
            Spacer(Modifier.width(5.dp))
            Text(count.toString(), color = if (onClick == null) RiftMuted else RiftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun PostCard(
    post: Post,
    following: Boolean = false,
    onFollow: ((Boolean) -> Unit)? = null,
    onOpenProfile: ((String) -> Unit)? = null,
    onChanged: () -> Unit = {},
    nested: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var liked by remember(post.id) { mutableStateOf(post.liked) }
    var likes by remember(post.id) { mutableIntStateOf(post.likes) }
    var comments by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var repost by remember { mutableStateOf(false) }
    var saved by remember(post.id) { mutableStateOf(RiftPrefs.isSavedPost(post.id)) }
    var viewer by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(post.id) {
        if (!post.official && !nested) runCatching { call(context, "api/messenger/social/posts/${post.id}/view", JSONObject()) }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (nested) RiftBg else RiftPanel)
            .then(if (nested) Modifier.border(1.dp, RiftBorder, RoundedCornerShape(12.dp)) else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val open = post.author?.id?.let { id -> onOpenProfile?.let { { it(id) } } }
            Box(Modifier.then(if (open != null) Modifier.clickable(onClick = open) else Modifier)) {
                if (post.official) McIcon("icons/news/launcher-mark.svg", 34.dp)
                else if (post.author == null && post.clanIcon != null) ImageAvatar(post.clanIcon, post.authorName, 34.dp)
                else FaceAvatar(post.author, 34.dp, name = post.authorName)
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                NameLine(post.author, post.authorName.ifBlank { "Игрок" }, fontSize = 14.sp)
                Text(stamp(post.time), color = RiftMuted, fontSize = 11.sp)
            }
            if (!nested && onFollow != null && post.author != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(RiftPanelRaised)
                        .clickable { onFollow(!following) }.padding(horizontal = 9.dp, vertical = 6.dp)
                ) { Text(if (following) "Отписаться" else "Подписаться", color = RiftText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.width(6.dp))
            }
            if (!nested && !post.official) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(RiftPanelRaised).clickable { menu = true },
                    contentAlignment = Alignment.Center
                ) { McIcon("icons/news/menu-dots.svg", 14.dp, tint = RiftText) }
            }
        }
        if (post.title.isNotBlank()) Text(post.title, color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (post.body.isNotBlank()) Text(richText(post.body, emptySet()), color = RiftText, fontSize = 14.sp, lineHeight = 20.sp)
        post.images.forEach { url ->
            AsyncImage(
                url, null,
                Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(9.dp)).background(RiftBg).clickable { viewer = url },
                contentScale = ContentScale.Crop
            )
        }
        post.repostOf?.let { PostCard(it, nested = true, onOpenProfile = onOpenProfile) }
        if (!nested && !post.official) {
            HorizontalDivider(color = RiftBorder)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PostAction(if (liked) "icons/like-active.svg" else "icons/newFeedPage/like.svg", likes, if (liked) RiftRed else RiftText) {
                    val was = liked
                    liked = !was; likes += if (was) -1 else 1
                    scope.launch {
                        runCatching { call(context, "api/messenger/social/posts/${post.id}/react", JSONObject().put("emoji", "❤️")) }
                            .onFailure { liked = was; likes += if (was) 1 else -1 }
                    }
                }
                PostAction("icons/newFeedPage/comment.svg", post.comments) { comments = true }
                PostAction("icons/newFeedPage/repost.svg", post.reposts) { repost = true }
                PostAction("icons/newFeedPage/views.svg", post.views, RiftMuted, null)
                Spacer(Modifier.weight(1f))
                PostAction("icons/newFeedPage/report.svg", null) { menu = true }
                PostAction("icons/newFeedPage/favorite.svg", null, if (saved) RiftRed else RiftText) {
                    saved = RiftPrefs.toggleSavedPost(post.id)
                }
            }
        } else if (post.official && post.views > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) { PostAction("icons/newFeedPage/views.svg", post.views, RiftMuted, null) }
        }
    }
    if (comments) CommentsSheet(post) { comments = false; onChanged() }
    if (menu) ActionSheet(
        title = post.authorName,
        actions = buildList {
            add(SheetAction("Копировать текст", "newchatV2/copy.svg") { clipboard.setText(AnnotatedString(post.body)) })
            add(SheetAction("Копировать ID поста", "newchatV2/copyid.svg") { clipboard.setText(AnnotatedString(post.id)) })
            post.author?.id?.let { id -> onOpenProfile?.let { open -> add(SheetAction("Профиль автора", "newchatV2/showUserOrChatUsers.svg") { open(id) }) } }
            add(SheetAction("Сообщить о нарушении", "newchatV2/report.svg", danger = true, dividerBefore = true) {
                scope.launch {
                    runCatching { call(context, "api/messenger/social/posts/${post.id}/report", JSONObject().put("reason", "other")) }
                }
            })
            if (post.canDelete) add(SheetAction("Удалить пост", "newchatV2/delete.svg", danger = true) {
                scope.launch { runCatching { call(context, "api/messenger/social/posts/${post.id}", method = "DELETE") }.onSuccess { onChanged() } }
            })
        },
        onDismiss = { menu = false }
    )
    if (repost) RepostDialog(post, onDone = { repost = false; onChanged() }, onDismiss = { repost = false })
    viewer?.let { ImageViewer(it) { viewer = null } }
}

@Composable
internal fun ImageViewer(url: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            AsyncImage(url, null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun RepostDialog(post: Post, onDone: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var comment by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RiftPanel,
        title = { Text("Репост на стену", color = RiftText, fontSize = 16.sp) },
        text = {
            Column {
                OutlinedTextField(comment, { comment = it }, Modifier.fillMaxWidth(), placeholder = { Text("Комментарий (необязательно)") })
                error?.let { Text(it, color = RiftDnd, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton({
                scope.launch {
                    runCatching { call(context, "api/messenger/social/posts", JSONObject().put("bodyMd", comment.trim()).put("repostOfId", post.id)) }
                        .onSuccess { onDone() }.onFailure { error = it.message }
                }
            }) { Text("Репостнуть", color = RiftRed) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Отмена", color = RiftMuted) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentsSheet(post: Post, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val path = "api/messenger/social/posts/${post.id}/comments"
    var list by remember { mutableStateOf(emptyList<JSONObject>()) }
    var draft by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf("Загрузка…") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        runCatching { call(context, "$path?limit=120").objects("comments") }
            .onSuccess { list = it; status = if (it.isEmpty()) "Комментариев пока нет." else "" }
            .onFailure { status = "Не удалось загрузить комментарии." }
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = RiftPanel, contentWindowInsets = { WindowInsets.navigationBars.union(WindowInsets.ime) }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
            Text("Комментарии", color = RiftText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.text("id") }) { c ->
                    val author = userOf(c.optJSONObject("author"))
                    val isReply = c.text("parentId").isNotBlank()
                    Row(
                        Modifier.fillMaxWidth().padding(start = if (isReply) 24.dp else 0.dp)
                            .clip(RoundedCornerShape(10.dp)).background(RiftBg).padding(10.dp)
                    ) {
                        FaceAvatar(author, 30.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            NameLine(author, author?.username ?: "Игрок", fontSize = 13.sp)
                            val reply = c.optJSONObject("replyTo")?.text("username")?.ifBlank { null }
                            Text(formatStamp(time(c.opt("createdAt"))) + (reply?.let { " · ответ для $it" } ?: ""), color = RiftMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(3.dp))
                            Text(c.text("bodyMd"), color = RiftText, fontSize = 13.sp)
                        }
                        Text("Ответить", color = RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { replyTo = c }.padding(6.dp))
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = RiftMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            replyTo?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text("Ответ для " + (userOf(r.optJSONObject("author"))?.username ?: "игрока"), color = RiftMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Text("Отмена", color = RiftRed, fontSize = 11.sp, modifier = Modifier.clickable { replyTo = null })
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    draft, { draft = it },
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(RiftBg).padding(12.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = RiftText, fontSize = 14.sp),
                    cursorBrush = SolidColor(RiftText),
                    decorationBox = { inner -> Box { if (draft.isEmpty()) Text("Написать комментарий", color = RiftFaint, fontSize = 14.sp); inner() } }
                )
                Spacer(Modifier.width(8.dp))
                SendCircle(enabled = draft.isNotBlank()) {
                    val text = draft.trim()
                    draft = ""
                    val body = JSONObject().put("bodyMd", text)
                    replyTo?.let { body.put("parentId", it.text("id")) }
                    replyTo = null
                    scope.launch {
                        runCatching { call(context, path, body) }
                            .onSuccess { version++ }
                            .onFailure { draft = text; status = it.message ?: "Не удалось отправить." }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SendCircle(enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(if (enabled) Color.White else RiftPanelRaised)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { McIcon("icons/newFeedPage/newPostPanel/postSend.svg", 16.dp, tint = if (enabled) Color.Black else RiftMuted) }
}

/** Посты одного пользователя: /social/users/{id}/posts, иначе — из общей ленты. */
@Composable
internal fun UserPosts(userId: String, onOpenProfile: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    var posts by remember(userId) { mutableStateOf<List<Post>?>(null) }
    LaunchedEffect(userId) {
        posts = runCatching {
            call(context, "api/messenger/social/users/${java.net.URLEncoder.encode(userId, "UTF-8")}/posts?limit=30").objects("posts").map(::parsePost)
                .ifEmpty { loadFeed(context).posts.filter { it.authorId == userId } }
        }.recoverCatching { loadFeed(context).posts.filter { it.authorId == userId } }.getOrDefault(emptyList())
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Посты", color = RiftMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        when {
            posts == null -> CircularProgressIndicator(Modifier.size(22.dp), color = RiftRed, strokeWidth = 2.dp)
            posts!!.isEmpty() -> Text("Постов пока нет.", color = RiftMuted, fontSize = 12.sp)
            else -> posts!!.forEach { PostCard(it, onOpenProfile = onOpenProfile) }
        }
    }
}

@Composable
fun NewsScreen(me: MessengerUser? = null, onOpenProfile: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var feed by remember { mutableStateOf<Feed?>(null) }
    var articles by remember { mutableStateOf<List<Post>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var draft by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var images by remember { mutableStateOf(emptyList<String>()) }
    var posting by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf(emptySet<String>()) }
    var popularRange by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        scope.launch {
            val add = uris.take(6 - images.size).mapNotNull { runCatching { jpegDataUrl(context, it) }.onFailure { e -> error = e.message }.getOrNull() }
            images = (images + add).take(6)
        }
    }

    LaunchedEffect(tab, attempt) {
        error = null
        if (tab == 2) {
            runCatching { loadArticles(context) }.onSuccess { articles = it }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message }
        } else {
            runCatching { loadFeed(context) }.onSuccess { feed = it; following = it.following }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message }
        }
    }

    fun follow(userId: String, on: Boolean) {
        following = if (on) following + userId else following - userId
        scope.launch {
            runCatching { call(context, "api/messenger/social/users/${java.net.URLEncoder.encode(userId, "UTF-8")}/follow", JSONObject(), method = if (on) "POST" else "DELETE") }
                .onFailure { following = if (on) following - userId else following + userId; error = it.message }
        }
    }

    val base = when (tab) {
        2 -> articles
        1 -> feed?.posts?.filter { it.authorId in following }
        else -> feed?.posts
    }
    val posts = base?.let { list ->
        if (query.isBlank()) list else list.filter { p ->
            p.body.contains(query, true) || p.title.contains(query, true) || p.authorName.contains(query, true)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(RiftBg),
        state = listState,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RiftPanel).padding(4.dp)
            ) {
                listOf("Рекомендации", "Подписки", "Статьи").forEachIndexed { i, name ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (tab == i) RiftPanelRaised else Color.Transparent)
                            .clickable { tab = i }.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(name, color = if (tab == i) RiftText else RiftMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
            }
        }
        item { RiftSearchBox(query, { query = it }, "Поиск в ленте…", Modifier.clip(RoundedCornerShape(10.dp)).background(RiftPanel)) }
        if (tab != 2) item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FaceAvatar(me, 36.dp)
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(RiftBg).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            draft, { draft = it },
                            Modifier.weight(1f).padding(vertical = 11.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = RiftText, fontSize = 14.sp),
                            cursorBrush = SolidColor(RiftText),
                            maxLines = 6,
                            decorationBox = { inner -> Box { if (draft.isEmpty()) Text("Что нового у вас?", color = RiftFaint, fontSize = 14.sp); inner() } }
                        )
                        Box(
                            Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = images.size < 6) { picker.launch("image/*") },
                            contentAlignment = Alignment.Center
                        ) { McIcon("icons/add.svg", 16.dp, tint = RiftText, description = "Добавить фото") }
                    }
                    Spacer(Modifier.width(8.dp))
                    SendCircle(enabled = !posting && (draft.isNotBlank() || images.isNotEmpty())) {
                        val text = draft.trim()
                        val pics = images
                        posting = true
                        scope.launch {
                            val body = JSONObject().put("bodyMd", text)
                            if (pics.isNotEmpty()) body.put("images", JSONArray(pics))
                            runCatching { call(context, "api/messenger/social/posts", body) }
                                .onSuccess { draft = ""; images = emptyList(); attempt++; listState.scrollToItem(0) }
                                .onFailure { error = if (it.message == "posting_banned") "Публикация постов ограничена" else it.message }
                            posting = false
                        }
                    }
                }
                if (images.isNotEmpty()) {
                    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        images.forEachIndexed { i, img ->
                            Box {
                                AsyncImage(img, null, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(3.dp).size(18.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.7f))
                                        .clickable { images = images.filterIndexed { j, _ -> j != i } },
                                    contentAlignment = Alignment.Center
                                ) { Text("×", color = Color.White, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
        if (tab == 0 && feed != null && query.isBlank()) item {
            PopularBlock(feed!!.posts, popularRange, { popularRange = it }, feed!!.suggestions, following, ::follow, onOpenProfile) { tag -> query = tag }
        }
        when {
            error != null -> item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(14.dp)) {
                    Text("Не получилось загрузить ленту", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(error.orEmpty(), color = RiftMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    PillButton("Повторить", primary = true) { attempt++ }
                }
            }
            posts == null -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = RiftRed, strokeWidth = 2.dp) } }
            posts.isEmpty() -> item { EmptyState(if (tab == 1) "В подписках пока пусто" else "Постов пока нет", if (tab == 1) "Подпишитесь на авторов в «Рекомендациях»." else null) }
        }
        items(posts.orEmpty(), key = { it.id }) { post ->
            PostCard(
                post,
                following = post.authorId in following,
                onFollow = if (post.authorId.isNotBlank() && post.authorId != me?.id) { on -> follow(post.authorId, on) } else null,
                onOpenProfile = onOpenProfile,
                onChanged = { attempt++ }
            )
        }
    }
}

@Composable
private fun PopularBlock(
    posts: List<Post>,
    range: Int,
    onRange: (Int) -> Unit,
    suggestions: List<Suggestion>,
    following: Set<String>,
    onFollow: (String, Boolean) -> Unit,
    onOpenProfile: ((String) -> Unit)?,
    onTag: (String) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val limit = when (range) { 0 -> 7L; 1 -> 30L; else -> 100_000L } * 24 * 3600 * 1000
    val top = posts.filter { now - it.time < limit && it.likes > 0 }.sortedByDescending { it.likes }.take(5)
    val tags = posts.flatMap { Regex("#[\\p{L}0-9_]{2,32}").findAll(it.body).map { m -> m.value.lowercase() }.toList() }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(RiftPanel).padding(12.dp)) {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            McIcon("icons/newFeedPage/tranding.svg", 16.dp, tint = RiftText)
            Spacer(Modifier.width(7.dp))
            Text("Популярное", color = RiftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            listOf("7Д", "30Д", "Всё").forEachIndexed { i, label ->
                Text(label, color = if (range == i) Color.White else RiftMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp).clip(RoundedCornerShape(5.dp))
                        .background(if (range == i) RiftRed else Color.Transparent).clickable { onRange(i); expanded = true }
                        .padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (top.isEmpty()) Text("За этот период популярных постов нет.", color = RiftMuted, fontSize = 12.sp)
                top.forEachIndexed { i, p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", color = RiftMuted, fontSize = 12.sp, modifier = Modifier.width(18.dp))
                        FaceAvatar(p.author, 28.dp, name = p.authorName)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.body.ifBlank { p.title }.lines().first(), color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${p.authorName} · ${p.likes} лайков", color = RiftMuted, fontSize = 11.sp)
                        }
                    }
                }
                if (tags.isNotEmpty()) {
                    HorizontalDivider(color = RiftBorder)
                    Text("Популярные хештеги", color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        tags.forEach { t -> Text(t, color = RiftRed, fontSize = 12.sp, modifier = Modifier.clickable { onTag(t) }) }
                    }
                }
                if (suggestions.isNotEmpty()) {
                    HorizontalDivider(color = RiftBorder)
                    Text("Кого читать", color = RiftText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    suggestions.take(5).forEach { s ->
                        val id = s.user.id.orEmpty()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FaceAvatar(s.user, 28.dp, modifier = Modifier.clickable { onOpenProfile?.invoke(id) })
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                NameLine(s.user, s.user.shownName, fontSize = 13.sp)
                                if (s.followers > 0) Text("${s.followers} подписчиков", color = RiftMuted, fontSize = 11.sp)
                            }
                            val on = id in following
                            Text(if (on) "Читаю" else "Читать", color = if (on) RiftMuted else RiftRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, if (on) RiftBorder else RiftRed, RoundedCornerShape(6.dp))
                                    .clickable { onFollow(id, !on) }.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
            }
        }
    }
}

