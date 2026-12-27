package com.companion.cc.domain.group

data class GroupRoom(
    val id: String,
    val name: String,
    val memberIds: List<String>,
    val mode: GroupMode,
    val updatedAt: Long
)

enum class GroupMode { CHAT, STORY, ROLEPLAY }

data class GroupLine(
    val id: String,
    val senderId: String?,
    val senderName: String,
    val text: String,
    val createdAt: Long,
    val remembered: Boolean = false
)

/** Only lines may enter the transcript. Progress is an anonymous projection for this speaker. */
data class GroupTurnContext(
    val lines: List<GroupLine> = emptyList(),
    val activity: com.companion.cc.domain.character.RecentActivity? = null,
    val lastSpokeAt: Long? = null
)

/** Shared validation and bounded-window rules for group chat storage and backup import. */
object GroupRules {
    const val NAME_MAX = 40
    const val MEMBERS_MIN = 2
    const val MEMBERS_MAX = 8
    const val CONTEXT_RECENT_LIMIT = 20
    const val CONTEXT_REMEMBERED_LIMIT = 10
    const val PRIVATE_MEMORY_LINE_LIMIT = 12
    const val PRIVATE_MEMORY_MAX_CHARS = 1200

    fun validName(raw: String): String {
        val name = raw.trim()
        require(name.codePointCount(0, name.length) in 1..NAME_MAX) {
            "群名长度需为 1..$NAME_MAX 个字符"
        }
        return name
    }

    fun validMemberIds(raw: List<String>, restoring: Boolean = false): List<String> {
        val ids = raw.map { it.trim() }
        // A character deletion can leave a readable room awaiting replacement members.
        val minimum = if (restoring) 0 else MEMBERS_MIN
        require(ids.size in minimum..MEMBERS_MAX) {
            "群成员需为 $MEMBERS_MIN..$MEMBERS_MAX 个角色"
        }
        require(ids.all { it.isNotEmpty() }) { "群成员不能为空" }
        require(ids.distinct().size == ids.size) { "群成员不能重复" }
        return ids
    }

    fun validMode(raw: String): GroupMode =
        GroupMode.entries.firstOrNull { it.name == raw }
            ?: throw IllegalArgumentException("群聊模式无效")
}
