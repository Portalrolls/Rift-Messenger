package app.rift.messenger

import androidx.compose.foundation.background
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
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Post(
    val id: String, val author: String, val skin: String, val title: String,
    val body: String, val time: Long, val images: List<String>, val likes: Int, val comments: Int
)

private val http = OkHttpClient()

private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

private fun absolute(url: String) =
    if (url.startsWith("http")) url else BuildConfig.MESSENGER_API_BASE.trimEnd('/') + "/" + url.trimStart('/')

private suspend fun loadFeed(token: String): List<Post> = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(BuildConfig.MESSENGER_API_BASE + "api/messenger/social/feed?channel=community&limit=40")
        .header("Authorization", "Bearer $token").build()
    http.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "HTTP ${response.code}" }
        val posts = JSONObject(response.body?.string().orEmpty()).getJSONArray("posts")
        List(posts.length()) { i ->
            val p = posts.getJSONObject(i)
            val author = p.optJSONObject("author")
            val who = author?.optJSONObject("user") ?: author?.optJSONObject("clan")
            val files = p.optJSONArray("attachments")
            val counts = p.optJSONObject("reactions")?.optJSONObject("counts")
            Post(
                p.getString("id"),
                who?.let { it.text("username").ifBlank { it.text("name") } } ?: author?.text("name").orEmpty(),
                who?.text("skinUrl").orEmpty(),
                p.text("title"), p.text("bodyMd"), p.optLong("createdAt"),
                (0 until (files?.length() ?: 0)).map { files!!.getJSONObject(it) }
                    .filter { !it.text("mime").startsWith("video") }
                    .map { absolute(it.text("url")) },
                counts?.keys()?.asSequence()?.sumOf { counts.optInt(it) } ?: 0,
                p.optInt("commentCount")
            )
        }
    }
}

@Composable
fun NewsScreen() {
    val context = LocalContext.current
    var posts by remember { mutableStateOf<List<Post>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try {
            posts = loadFeed(TokenVault(context).readToken().orEmpty())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Новости", Modifier.weight(1f), fontSize = 24.sp)
                TextButton({ attempt++ }) { Text("Обновить") }
            }
        }
        if (error != null) item { Text("Не удалось загрузить ленту ($error). Нажмите «Обновить».", color = Color.Gray) }
        else if (posts == null) item { CircularProgressIndicator() }
        else if (posts!!.isEmpty()) item { Text("Постов пока нет.", color = Color.Gray) }
        items(posts.orEmpty(), key = { it.id }) { post ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1D21)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        ImageRequest.Builder(context).data(post.skin).size(Size.ORIGINAL)
                            .transformations(HeadTransformation()).build(),
                        null, Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(post.author)
                        Text(
                            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(post.time)),
                            color = Color.Gray, fontSize = 12.sp
                        )
                    }
                }
                if (post.title.isNotBlank()) Text(post.title, fontSize = 18.sp)
                if (post.body.isNotBlank()) Text(post.body, lineHeight = 20.sp)
                post.images.forEach {
                    AsyncImage(it, null, Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
                }
                Text("Реакций: ${post.likes}   Комментариев: ${post.comments}", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}
