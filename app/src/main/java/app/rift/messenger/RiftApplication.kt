package app.rift.messenger

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader

/**
 * Coil 3 config. First-party SVG decoders and OkHttp network fetchers are
 * discovered through Coil's service loader from coil-svg and coil-network-okhttp.
 */
class RiftApplication : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context).build()
}
