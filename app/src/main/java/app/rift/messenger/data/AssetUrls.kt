package app.rift.messenger.data

import java.net.URLEncoder

/** Resolves absolute, root-relative and API-base-relative media paths against the active edge. */
internal fun resolveMessengerAssetUrl(raw: String?): String {
    var value = raw?.trim().orEmpty()
    if (value.isBlank()) return ""
    if (value.startsWith("data:") || value.startsWith("file:") || value.startsWith("content:")) return value
    if (value.startsWith("//")) value = "https:$value"
    val root = Edge.base.trimEnd('/') // https://host/client
    val origin = root.removeSuffix("/client")
    val absolute = when {
        value.startsWith("http://") -> "https://" + value.removePrefix("http://")
        value.startsWith("https://") || value.startsWith("blob:") -> value
        // Как в MC-Messenger (assetUrl/queueHead): относительные пути мастера клеятся к ${apiBase}.
        value.startsWith("/client/") -> origin + value
        value.startsWith("/") -> root + value
        !value.contains('/') && Regex("\\.(webp|png|jpe?g|gif)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(value) ->
            "$root/users/avatars/$value"
        else -> "$root/$value"
    }
    return absolute
}

/** Вложение сообщения: /api/messenger/messages/{id}/attachment?token=… (как в MC-Messenger). */
internal fun messageAttachmentUrl(messageId: String, token: String?): String {
    val t = URLEncoder.encode(token.orEmpty(), "UTF-8")
    return Edge.base + "api/messenger/messages/" + URLEncoder.encode(messageId, "UTF-8") + "/attachment?token=" + t
}

/** Встроенные ассеты MC-Messenger (иконки newchatV2, бейджи, значки ленты). */
internal fun mcAsset(path: String): String = "file:///android_asset/mc/$path"
