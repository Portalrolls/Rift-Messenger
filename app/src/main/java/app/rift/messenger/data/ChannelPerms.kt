package app.rift.messenger.data

/**
 * Права внутри канала в духе Discord: права ролей сервера, затем переопределения
 * канала для @everyone, ролей и участника. Повторяет resolveChannelPerm из
 * channelPerms.ts MC-Messenger, поэтому закрытый канал (запрет send_messages)
 * больше не выглядит открытым.
 */
object ChannelPerms {
    /** Права, которые есть у участника, пока роль или канал их не забрали. */
    private val ON_BY_DEFAULT = setOf(
        "view_channel", "send_messages", "attach_files", "add_reactions", "embed_links",
        "read_message_history", "connect", "speak", "create_invite", "send_voice_messages",
        "use_external_emojis", "use_voice_activation"
    )

    fun can(
        perm: String,
        channel: Channel?,
        myRoles: List<ServerRole>,
        myId: String?,
        isServerAdmin: Boolean
    ): Boolean {
        if (channel == null) return true
        if (isServerAdmin) return true
        val perms = myRoles.map { it.permissions }
        if (perms.any { it["administrator"] == true }) return true
        val explicit = perms.any { it[perm] == true }
        var value = explicit || perm in ON_BY_DEFAULT
        // news и rules — только чтение, если роль не разрешает явно.
        val kind = channel.channelKind ?: "text"
        if ((kind == "news" || kind == "rules") && perm == "send_messages" && !explicit) value = false
        val overwrites = channel.overwrites
        overwrites.firstOrNull { it.targetType != "role" && it.targetType != "member" || it.targetId == "0" }
            ?.let { value = applyOverwrite(value, it, perm) }
        var allow = false
        var deny = false
        for (role in myRoles) {
            overwrites.firstOrNull { it.targetType == "role" && sameId(it.targetId, role.id) }?.let { row ->
                if (row.deny[perm] == true) deny = true
                if (row.allow[perm] == true) allow = true
            }
        }
        if (deny) value = false else if (allow) value = true
        myId?.takeIf { it.isNotBlank() }?.let { id ->
            overwrites.firstOrNull { it.targetType == "member" && sameId(it.targetId, id) }
                ?.let { value = applyOverwrite(value, it, perm) }
        }
        return value
    }

    /** Может ли участник писать в канал — то, что нужно композеру. */
    fun canSend(
        channel: Channel?,
        myRoles: List<ServerRole>,
        myId: String?,
        isServerAdmin: Boolean
    ): Boolean {
        if (channel == null) return true // личные чаты и запасной путь
        return can("send_messages", channel, myRoles, myId, isServerAdmin)
    }

    private fun applyOverwrite(value: Boolean, row: ChannelOverwrite?, perm: String): Boolean {
        row ?: return value
        if (row.deny[perm] == true) return false
        if (row.allow[perm] == true) return true
        return value
    }

    /** ID на сервере числовые, в приложении — строки; сравниваем без типа. */
    private fun sameId(a: String?, b: String?): Boolean {
        val x = a?.trim().orEmpty()
        val y = b?.trim().orEmpty()
        if (x == y) return true
        return x.toLongOrNull() != null && y.toLongOrNull() != null && x.toLong() == y.toLong()
    }
}
