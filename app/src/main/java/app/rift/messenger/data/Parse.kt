package app.rift.messenger.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.time.Instant

/**
 * Ручной разбор ответов MC-Messenger. Gson в Kotlin-классы молча кладёт null в
 * non-null поля (reactions: null, id: null) — отсюда падения при открытии истории.
 * Здесь каждое поле читается с запасным значением.
 */
internal object Parse {
    fun JsonElement?.obj(): JsonObject? = if (this != null && isJsonObject) asJsonObject else null
    fun JsonElement?.arr(): JsonArray? = if (this != null && isJsonArray) asJsonArray else null

    fun JsonObject.str(vararg keys: String): String? {
        for (k in keys) {
            val v = get(k) ?: continue
            if (v.isJsonNull) continue
            if (v.isJsonPrimitive) return v.asString.takeIf { it.isNotEmpty() }
        }
        return null
    }

    fun JsonObject.bool(vararg keys: String): Boolean? {
        for (k in keys) {
            val v = get(k) ?: continue
            if (v.isJsonNull || !v.isJsonPrimitive) continue
            val p = v.asJsonPrimitive
            return when {
                p.isBoolean -> p.asBoolean
                p.isNumber -> p.asInt != 0
                else -> p.asString.equals("true", true) || p.asString == "1"
            }
        }
        return null
    }

    fun JsonObject.int(vararg keys: String): Int? {
        for (k in keys) {
            val v = get(k) ?: continue
            if (v.isJsonNull || !v.isJsonPrimitive) continue
            runCatching { return v.asNumber.toInt() }
            v.asString.toIntOrNull()?.let { return it }
        }
        return null
    }

    /** Время: миллисекунды, секунды, строка-число или ISO-дата. */
    fun JsonObject.time(vararg keys: String): Long? {
        for (k in keys) {
            val v = get(k) ?: continue
            if (v.isJsonNull || !v.isJsonPrimitive) continue
            val p = v.asJsonPrimitive
            val n = if (p.isNumber) p.asDouble else p.asString.trim().toDoubleOrNull()
            if (n != null && n > 0) return if (n < 1e12) (n * 1000).toLong() else n.toLong()
            val text = p.asString.trim()
            runCatching { return Instant.parse(text).toEpochMilli() }
            runCatching { return Instant.parse(text.replace(' ', 'T') + if (text.endsWith("Z")) "" else "Z").toEpochMilli() }
        }
        return null
    }

    fun list(root: JsonElement?, vararg keys: String): JsonArray {
        root.arr()?.let { return it }
        val o = root.obj() ?: return JsonArray()
        for (k in keys) o.get(k).arr()?.let { return it }
        o.get("data").obj()?.let { d -> for (k in keys) d.get(k).arr()?.let { return it } }
        o.get("data").arr()?.let { return it }
        return JsonArray()
    }

    fun strings(e: JsonElement?): List<String> = e.arr()?.mapNotNull {
        when {
            it.isJsonPrimitive -> it.asString
            it.isJsonObject -> it.asJsonObject.str("id", "slug", "name")
            else -> null
        }
    }.orEmpty()

    fun user(e: JsonElement?): MessengerUser? {
        val o = e.obj() ?: return null
        val act = o.get("activity").obj()
        val links = o.get("links").obj()?.entrySet()?.associate { (k, v) -> k to (if (v.isJsonPrimitive) v.asString else null) }
        val badges = o.get("badges").arr()?.mapNotNull {
            when {
                it.isJsonPrimitive -> it.asString
                it.isJsonObject -> it.asJsonObject.str("label", "slug", "id")
                else -> null
            }
        }.orEmpty()
        return MessengerUser(
            id = o.str("id", "userId", "user_id"),
            uuid = o.str("uuid"),
            username = o.str("username", "name", "displayName", "display_name"),
            provider = o.str("provider"),
            skinUrl = o.str("skinUrl", "skin_url", "skin"),
            avatarUrl = o.str("avatarUrl", "avatar_url", "avatar", "iconUrl", "icon_url"),
            bannerUrl = o.str("bannerUrl", "banner_url", "coverUrl", "cover_url"),
            bio = o.str("bio", "about"),
            presenceStatus = o.str("presenceStatus", "presence_status", "status"),
            verified = o.bool("verified") ?: false,
            staff = o.bool("staff") ?: false,
            badges = badges,
            subscription = o.str("subscription", "plan"),
            links = links,
            activity = act?.let {
                PlayerActivity(
                    hosting = it.bool("hosting") ?: false,
                    worldShare = it.bool("worldShare"),
                    server = it.str("server", "serverName"),
                    build = it.str("build", "buildName"),
                    version = it.str("version", "mcVersion"),
                    loader = it.str("loader"),
                    status = it.str("status", "text", "state")
                )
            },
            nickname = o.str("nickname", "nick", "serverNickname"),
            roleIds = strings(o.get("roleIds") ?: o.get("role_ids") ?: o.get("roles")),
            role = o.str("role", "site_role", "siteRole"),
            lastSeenAt = o.time("lastSeenAt", "last_seen_at") ?: 0L,
            createdAt = o.time("createdAt", "created_at", "registeredAt", "registered_at") ?: 0L,
            statusText = o.str("statusText", "status_text", "customStatus", "custom_status"),
            marker = o.str("marker", "markerColor", "marker_color", "color")
        )
    }

    fun users(e: JsonElement?, vararg keys: String): List<MessengerUser> =
        list(e, *keys).mapNotNull { runCatching { user(it) }.getOrNull() }

    fun reactions(e: JsonElement?, meId: String?): List<MessageReaction> {
        val array = e.arr() ?: return emptyList()
        val grouped = LinkedHashMap<String, MessageReaction>()
        for (item in array) {
            val o = item.obj() ?: continue
            val emoji = o.str("emoji", "reaction") ?: continue
            val count = o.int("count")
            val prev = grouped[emoji]
            if (count != null) {
                grouped[emoji] = MessageReaction(emoji, count + (prev?.count ?: 0), (o.bool("me") ?: false) || prev?.me == true)
            } else {
                // Формат {userId, emoji}: считаем сами.
                val mine = o.str("userId", "user_id") == meId
                grouped[emoji] = MessageReaction(emoji, (prev?.count ?: 0) + 1, mine || prev?.me == true)
            }
        }
        return grouped.values.toList()
    }

    fun message(e: JsonElement?, meId: String? = null): MessengerMessage? {
        val o = e.obj() ?: return null
        val id = o.str("id", "messageId", "message_id") ?: return null
        val att = o.get("attachment").obj()
        val attachment = when {
            att != null -> MessageAttachment(
                id = att.str("id"),
                name = att.str("name", "fileName", "filename"),
                mime = att.str("mime", "mimeType", "contentType", "content_type"),
                size = att.int("size")?.toLong(),
                url = att.str("url", "downloadUrl", "src")
            )
            o.str("attachment_url", "attachmentUrl") != null || o.str("attachment_name") != null -> MessageAttachment(
                name = o.str("attachment_name", "attachmentName"),
                mime = o.str("attachment_mime", "attachmentMime"),
                size = o.int("attachment_size")?.toLong(),
                url = o.str("attachment_url", "attachmentUrl")
            )
            else -> null
        }
        val r = o.get("replyTo").obj() ?: o.get("reply_to").obj()
        val reply = r?.let {
            val rid = it.str("id") ?: return@let null
            MessageReply(
                id = rid,
                senderId = it.str("senderId", "sender_id"),
                senderUsername = it.str("senderUsername", "sender_username"),
                body = it.str("body", "text"),
                deleted = it.bool("deleted") ?: false,
                attachmentName = it.get("attachment").obj()?.str("name")
            )
        }
        return MessengerMessage(
            id = id,
            senderId = o.str("senderId", "sender_id", "userId", "user_id"),
            senderUsername = o.str("senderUsername", "sender_username", "username"),
            body = o.str("body", "text"),
            createdAt = o.time("createdAt", "created_at", "timestamp"),
            editedAt = o.time("editedAt", "edited_at"),
            deleted = o.bool("deleted") ?: false,
            kind = o.str("kind"),
            replyToId = reply?.id ?: o.str("replyToId", "reply_to_id"),
            attachment = attachment,
            reactions = reactions(o.get("reactions"), meId),
            pinned = o.bool("pinned", "is_pinned") ?: false,
            channelId = o.str("channelId", "channel_id"),
            replyTo = reply,
            conversationId = o.str("conversationId", "conversation_id")
        )
    }

    fun messages(e: JsonElement?, meId: String? = null): List<MessengerMessage> =
        list(e, "messages", "items").mapNotNull { runCatching { message(it, meId) }.getOrNull() }
            .distinctBy { it.id }

    fun role(e: JsonElement?): ServerRole? {
        val o = e.obj() ?: return null
        val id = o.str("id") ?: return null
        val perms = o.get("permissions").obj()?.entrySet()?.mapNotNull { (k, v) ->
            if (v.isJsonPrimitive) k to (v.asJsonPrimitive.let { p -> if (p.isBoolean) p.asBoolean else p.asString == "true" }) else null
        }?.toMap().orEmpty()
        return ServerRole(
            id = id,
            name = o.str("name") ?: "Роль",
            color = o.str("color") ?: "#99AAB5",
            position = o.int("position") ?: 0,
            permissions = perms,
            hoist = o.bool("hoist", "separate", "showSeparately") ?: true
        )
    }

    fun conversation(e: JsonElement?, meId: String? = null): Conversation? {
        val o = e.obj() ?: return null
        val id = o.str("id") ?: return null
        val members = users(o.get("members"))
        return Conversation(
            id = id,
            type = o.str("type") ?: "group",
            title = o.str("title", "name"),
            description = o.str("description"),
            peer = user(o.get("peer")),
            members = members,
            unreadCount = o.int("unreadCount", "unread_count") ?: 0,
            lastMessage = message(o.get("lastMessage") ?: o.get("last_message"), meId),
            avatarUrl = o.str("avatarUrl", "avatar_url", "iconUrl"),
            coverUrl = o.str("coverUrl", "cover_url", "bannerUrl", "banner_url"),
            spaceKind = o.str("spaceKind", "space_kind"),
            isProject = o.bool("isProject", "is_project") ?: false,
            createdBy = o.str("createdBy", "created_by", "creatorId"),
            myRole = o.str("myRole", "my_role"),
            roles = o.get("roles").arr()?.mapNotNull { role(it) }.orEmpty(),
            membersTotal = o.int("membersTotal", "members_total", "memberCount") ?: members.size,
            mentionCount = o.int("mentionCount", "mention_count") ?: 0
        )
    }

    fun channel(e: JsonElement?): Channel? {
        val o = e.obj() ?: return null
        val id = o.str("id") ?: return null
        return Channel(
            id = id,
            name = o.str("name") ?: "канал",
            kind = o.str("kind") ?: "text",
            slug = o.str("slug"),
            topic = o.str("topic"),
            categoryId = o.str("categoryId", "category_id"),
            position = o.int("position") ?: 0,
            userLimit = o.int("userLimit", "user_limit"),
            members = users(o.get("members")),
            channelKind = o.str("channelKind", "channel_kind"),
            slowmodeSeconds = o.int("slowmodeSeconds", "slowmode_seconds") ?: 0,
            isNsfw = o.bool("isNsfw", "is_nsfw") ?: false,
            bannerUrl = o.str("bannerUrl", "banner_url"),
            unreadCount = o.int("unreadCount", "unread_count") ?: 0,
            mentionCount = o.int("mentionCount", "mention_count") ?: 0,
            overwrites = overwrites(o.get("overwrites"))
        )
    }

    fun overwrites(e: JsonElement?): List<ChannelOverwrite> =
        e.arr()?.mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val target = o.str("target_id", "targetId") ?: return@mapNotNull null
            ChannelOverwrite(
                targetId = target,
                targetType = o.str("target_type", "targetType") ?: "role",
                allow = boolMap(o.get("allow")),
                deny = boolMap(o.get("deny"))
            )
        }.orEmpty()

    private fun boolMap(e: JsonElement?): Map<String, Boolean> =
        e.obj()?.entrySet()?.mapNotNull { (k, v) ->
            if (v.isJsonPrimitive) k to (if (v.asJsonPrimitive.isBoolean) v.asBoolean else v.asString == "true") else null
        }?.toMap().orEmpty()

    fun category(e: JsonElement?): ChannelCategory? {
        val o = e.obj() ?: return null
        val id = o.str("id") ?: return null
        return ChannelCategory(id, o.str("name") ?: "", o.int("position") ?: 0)
    }
}
