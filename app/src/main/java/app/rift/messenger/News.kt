package app.rift.messenger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rift.messenger.security.TokenVault
import app.rift.messenger.data.resolveMessengerAssetUrl
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

internal data class Post(
    val id: String, val authorId: String, val author: String, val skin: String, val title: String,
    val body: String, val time: Long, val images: List<String>, val likes: Int, val comments: Int
)

private class Feed(val posts: List<Post>, val following: Set<String>)

private val http = OkHttpClient()

private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

private fun absolute(url: String) = resolveMessengerAssetUrl(url)

private suspend fun call(context: android.content.Context, path: String, send: JSONObject? = null): JSONObject =
    withContext(Dispatchers.IO) {
        val request = Request.Builder().url(BuildConfig.MESSENGER_API_BASE + path)
            .header("Authorization", "Bearer " + TokenVault(context).readToken().orEmpty())
        if (send != null) request.post(send.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(request.build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val text = response.body?.string().orEmpty()
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

private fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

private fun parsePost(p: JSONObject): Post {
    val author = p.optJSONObject("author")
    val who = author?.optJSONObject("user") ?: author?.optJSONObject("clan")
    val counts = p.optJSONObject("reactions")?.optJSONObject("counts")
    return Post(
        p.text("id"), who?.text("id").orEmpty(),
        who?.let { it.text("username").ifBlank { it.text("name") } } ?: author?.text("name").orEmpty(),
        who?.let {
            it.text("avatarUrl").ifBlank { it.text("avatar_url") }
                .ifBlank { it.text("avatar") }
                .ifBlank { it.text("iconUrl") }
                .ifBlank { it.text("skinUrl") }
                .ifBlank { it.text("skin_url") }
        }.orEmpty(), p.text("title"), p.text("bodyMd"), p.optLong("createdAt"),
        p.objects("attachments").filter { !it.text("mime").startsWith("video") }.map { absolute(it.text("url")) },
        counts?.keys()?.asSequence()?.sumOf { counts.optInt(it) } ?: 0,
        p.optInt("commentCount")
    )
}

private suspend fun loadFeed(context: android.content.Context): Feed {
    val json = call(context, "api/messenger/social/feed?channel=community&limit=40")
    val ids = json.optJSONArray("followingIds")
    return Feed(
        json.objects("posts").map(::parsePost),
        (0 until (ids?.length() ?: 0)).map { ids!!.optString(it) }.toSet()
    )
}

private suspend fun loadArticles(context: android.content.Context): List<Post> =
    call(context, "api/news?lang=ru&limit=20").objects("posts").map {
        val date = it.text("publishedAt").ifBlank { it.text("date") }
        val time = date.toLongOrNull()
            ?: runCatching { java.time.Instant.parse(date).toEpochMilli() }.getOrDefault(0L)
        val cover = it.text("cover").ifBlank { it.text("image") }
        Post(
            "news:" + it.text("id"), "", "Новости проекта", "", it.text("title"),
            it.text("summary").ifBlank { it.text("content") }, time,
            listOf(absolute(cover)).filter(String::isNotBlank), 0, 0
        )
    }

private fun stamp(time: Long) =
    if (time <= 0) "" else SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(time))

@Composable
private fun Head(skin: String) {
    val context = LocalContext.current
    AsyncImage(
        ImageRequest.Builder(context).data(absolute(skin)).size(Size.ORIGINAL)
            .transformations(HeadTransformation()).build(),
        null, Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2D32))
    )
}

@Composable
internal fun PostCard(post: Post) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var likes by remember(post.id) { mutableIntStateOf(post.likes) }
    var open by remember(post.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1D21)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Head(post.skin)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(post.author)
                Text(stamp(post.time), color = Color.Gray, fontSize = 12.sp)
            }
        }
        if (post.title.isNotBlank()) Text(post.title, fontSize = 18.sp)
        if (post.body.isNotBlank()) Text(post.body, lineHeight = 20.sp)
        post.images.forEach {
            AsyncImage(it, null, Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
        }
        if (!post.id.startsWith("news:")) Row {
            TextButton({
                scope.launch {
                    runCatching { call(context, "api/messenger/social/posts/${post.id}/react", JSONObject().put("emoji", "❤️")) }
                        .onSuccess { runCatching { loadFeed(context) }.getOrNull()?.posts?.find { it.id == post.id }?.let { likes = it.likes } }
                }
            }) { Text("❤ $likes") }
            TextButton({ open = true }) { Text("Комментарии: ${post.comments}") }
        }
    }
    if (open) Comments(post) { open = false }
}

@Composable
private fun Comments(post: Post, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val path = "api/messenger/social/posts/${post.id}/comments"
    var list by remember { mutableStateOf(emptyList<JSONObject>()) }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Загрузка…") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        runCatching { call(context, "$path?limit=120").objects("comments") }
            .onSuccess { list = it; status = if (it.isEmpty()) "Комментариев пока нет." else "" }
            .onFailure { status = "Не удалось загрузить комментарии." }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Комментарии") },
        text = {
            Column {
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list) { c ->
                        val author = c.optJSONObject("author")
                        Row {
                            Head(author?.text("skinUrl").orEmpty())
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(author?.text("username").orEmpty(), fontSize = 13.sp, color = Color.Gray)
                                Text(c.text("bodyMd"))
                            }
                        }
                    }
                }
                if (status.isNotBlank()) Text(status, color = Color.Gray)
                OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), placeholder = { Text("Написать комментарий") })
            }
        },
        confirmButton = {
            TextButton(enabled = draft.isNotBlank(), onClick = {
                val text = draft
                draft = ""
                scope.launch {
                    runCatching { call(context, path, JSONObject().put("bodyMd", text)) }
                        .onSuccess { version++ }
                        .onFailure { draft = text; status = "Не удалось отправить." }
                }
            }) { Text("Отправить") }
        },
        dismissButton = { TextButton(close) { Text("Закрыть") } }
    )
}

/** Posts of one user, taken from the recent community feed. */
@Composable
internal fun UserPosts(userId: String) {
    val context = LocalContext.current
    var posts by remember(userId) { mutableStateOf(emptyList<Post>()) }
    LaunchedEffect(userId) {
        posts = runCatching { loadFeed(context).posts.filter { it.authorId == userId } }.getOrDefault(emptyList())
    }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (posts.isNotEmpty()) Text("Посты", fontSize = 18.sp)
        posts.forEach { PostCard(it) }
    }
}

@Composable
fun NewsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var feed by remember { mutableStateOf<Feed?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf("") }
    var composerExpanded by remember { mutableStateOf(true) }
    LaunchedEffect(tab, attempt) {
        error = null
        feed = null
        runCatching { if (tab == 2) Feed(loadArticles(context), emptySet()) else loadFeed(context) }
            .onSuccess { feed = it }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message }
    }
    val posts = feed?.let { f -> if (tab == 1) f.posts.filter { it.authorId in f.following } else f.posts }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Новости", color = Color.White, fontSize = 21.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    if (tab == 2) tab = 0
                    composerExpanded = !composerExpanded
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Создать публикацию", tint = Color.White)
                }
            }
            TabRow(selectedTabIndex = tab) {
                listOf("Рекомендации", "Подписки", "Статьи").forEachIndexed { i, name ->
                    Tab(tab == i, { tab = i }, text = { Text(name, fontSize = 12.sp, maxLines = 1) })
                }
            }
        }
        if (tab != 2 && composerExpanded) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Что нового у вас?") })
                TextButton(enabled = draft.isNotBlank(), onClick = {
                    val text = draft
                    draft = ""
                    scope.launch {
                        runCatching { call(context, "api/messenger/social/posts", JSONObject().put("bodyMd", text)) }
                            .onSuccess { attempt++ }
                            .onFailure { draft = text; error = it.message }
                    }
                }) { Text("Отправить") }
            }
        }
        item { TextButton({ attempt++ }) { Text("Обновить") } }
        when {
            error != null -> item { Text("Не получилось ($error). Попробуйте обновить.", color = Color.Gray) }
            posts == null -> item { CircularProgressIndicator() }
            posts.isEmpty() -> item { Text("Постов пока нет.", color = Color.Gray) }
        }
        items(posts.orEmpty(), key = { it.id }) { PostCard(it) }
    }
}
