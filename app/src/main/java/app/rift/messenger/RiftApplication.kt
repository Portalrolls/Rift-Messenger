package app.rift.messenger

import android.app.Application
import coil3.ImageLoader
import coil3.ImageLoaderFactory
import coil3.svg.SvgDecoder

class RiftApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(SvgDecoder.Factory())
            }
            .build()
}
