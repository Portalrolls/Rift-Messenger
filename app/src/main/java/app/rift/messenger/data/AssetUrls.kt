package app.rift.messenger.data

import app.rift.messenger.BuildConfig
import java.net.URI

/** Resolves absolute, root-relative and API-base-relative media paths. */
internal fun resolveMessengerAssetUrl(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return ""
    return runCatching {
        val uri = URI(value)
        if (uri.isAbsolute) value
        else URI(BuildConfig.MESSENGER_API_BASE).resolve(uri).toString()
    }.getOrDefault(value)
}
