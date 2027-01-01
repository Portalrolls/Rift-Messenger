package app.rift.messenger

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Обои за интерфейсом, как «Фон» в MC-Messenger: видеоролики набора клиента или свой файл.
 * В APK лежат только превью (JPEG); сам ролик (7–25 МБ) скачивается один раз при выборе
 * и хранится в filesDir, поэтому после перезапуска грузится с диска.
 */
internal object Wallpapers {
    val builtin = listOf("1", "2", "3", "5", "6", "7", "8")
    private const val BASE = "https://raw.githubusercontent.com/studioberry-hub/client/main/assets/VideoWallpapers/"
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    fun previewAsset(id: String) = "mc/wallpapers/$id.jpg"
    fun dir(context: Context) = File(context.filesDir, "wallpapers").apply { mkdirs() }
    fun videoFile(context: Context, id: String) = File(dir(context), "$id.mp4")
    fun customImage(context: Context) = File(dir(context), "custom_image")
    fun customVideo(context: Context) = File(dir(context), "custom_video")

    suspend fun ensureVideo(context: Context, id: String): File? = withContext(Dispatchers.IO) {
        val out = videoFile(context, id)
        if (out.exists() && out.length() > 0) return@withContext out
        runCatching {
            val tmp = File(out.parentFile, "$id.part")
            http.newCall(Request.Builder().url("$BASE$id.mp4").build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                r.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
            }
            if (tmp.renameTo(out)) out else null
        }.getOrNull()
    }

    /** Копирует выбранный пользователем файл; возвращает "img" или "video". */
    suspend fun importCustom(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty()
            val kind = if (mime.startsWith("video/")) "video" else "img"
            val out = if (kind == "video") customVideo(context) else customImage(context)
            context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
            kind
        }.getOrNull()
    }

    fun loadBitmap(context: Context, key: String): ImageBitmap? = runCatching {
        val bmp = if (key == "img") android.graphics.BitmapFactory.decodeFile(customImage(context).path)
        else context.assets.open(previewAsset(key)).use { android.graphics.BitmapFactory.decodeStream(it) }
        bmp?.asImageBitmap()
    }.getOrNull()
}

@Composable
internal fun WallpaperLayer() {
    val key = RiftPrefs.wallpaper
    if (key.isEmpty()) return
    val context = LocalContext.current
    var video by remember(key) { mutableStateOf<File?>(null) }
    val still = remember(key) { if (key == "video") null else Wallpapers.loadBitmap(context, key) }
    LaunchedEffect(key) {
        video = when (key) {
            "img" -> null
            "video" -> Wallpapers.customVideo(context).takeIf { it.exists() }
            else -> Wallpapers.ensureVideo(context, key)
        }
    }
    val blur = if (RiftPrefs.wallpaperBlur) Modifier.blur(18.dp) else Modifier
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (still != null) Image(still, null, Modifier.fillMaxSize().then(blur), contentScale = ContentScale.Crop)
        video?.let { LoopVideo(it, Modifier.fillMaxSize().then(blur)) }
        // Лёгкое затемнение, чтобы текст оставался читаемым на любом кадре.
        Box(Modifier.fillMaxSize().background(if (RiftPrefs.theme == "light") Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.35f)))
    }
}

/** Беззвучный зацикленный ролик с обрезкой по центру (как object-fit: cover). */
@Composable
private fun LoopVideo(file: File, modifier: Modifier) {
    val player = remember(file) { MediaPlayer() }
    DisposableEffect(file) { onDispose { runCatching { player.release() } } }
    AndroidView(modifier = modifier, factory = { ctx ->
        TextureView(ctx).apply {
            fun cover(vw: Int, vh: Int) {
                if (vw <= 0 || vh <= 0 || width == 0 || height == 0) return
                val sx = width.toFloat() / vw; val sy = height.toFloat() / vh
                val s = maxOf(sx, sy)
                val m = Matrix()
                m.setScale(vw * s / width, vh * s / height, width / 2f, height / 2f)
                setTransform(m)
            }
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    runCatching {
                        player.reset()
                        player.setSurface(Surface(st))
                        player.setDataSource(file.path)
                        player.isLooping = true
                        player.setVolume(0f, 0f)
                        player.setOnVideoSizeChangedListener { _, vw, vh -> cover(vw, vh) }
                        player.setOnPreparedListener { it.start(); cover(it.videoWidth, it.videoHeight) }
                        player.prepareAsync()
                    }
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { runCatching { cover(player.videoWidth, player.videoHeight) } }
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { runCatching { player.stop() }; return true }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
    })
}
