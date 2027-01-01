package app.rift.messenger.data

import java.net.URI
import java.net.URLEncoder

/** Resolves absolute, root-relative and API-base-relative media paths against the active edge. */
internal fun resolveMessengerAssetUrl(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return ""
    if (value.startsWith("data:") || value.startsWith("file:") || value.startsWith("content:")) return value
    return runCatching {
        val uri = URI(value)
        val absolute = if (uri.isAbsolute) value else URI(Edge.base).resolve(uri).toString()
        // http-ссылки сайта поднимаем до https: cleartext в приложении запрещён.
        if (absolute.startsWith("http://")) "https://" + absolute.removePrefix("http://") else absolute
    }.getOrDefault(value)
}

/** Вложение сообщения: /api/messenger/messages/{id}/attachment?token=… (как в MC-Messenger). */
internal fun messageAttachmentUrl(messageId: String, token: String?): String {
    val t = URLEncoder.encode(token.orEmpty(), "UTF-8")
    return Edge.base + "api/messenger/messages/" + URLEncoder.encode(messageId, "UTF-8") + "/attachment?token=" + t
}

/** Встроенные ассеты MC-Messenger (иконки newchatV2, бейджи, значки ленты). */
internal fun mcAsset(path: String): String = "file:///android_asset/mc/$path"
