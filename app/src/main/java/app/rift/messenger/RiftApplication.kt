package app.rift.messenger

import android.app.Application
import android.content.Context
import app.rift.messenger.data.Edge
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder

/**
 * Coil 3 ходит в сеть через общий клиент [Edge.client], поэтому картинки сайта
 * (аватарки, обложки, вложения, стикеры) идут через тот же вход и DNS, что и API.
 */
class RiftApplication : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Edge.init(this)
        RiftPrefs.init(this)
        Sounds.init(this)
        Notifications.ensureChannels(this)
        app.rift.messenger.data.Social.init(this)
        // Прогреваем хранилище токена: Coil и сеть читают его без Context.
        app.rift.messenger.security.TokenVault(this).readToken()
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Edge.client }))
                add(SvgDecoder.Factory())
            }
            .memoryCache {
                coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.2).build()
            }
            .crossfade(120)
            .build()
}
