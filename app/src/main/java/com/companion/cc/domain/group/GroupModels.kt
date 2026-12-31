package com.companion.cc.domain.group

data class GroupRoom(
    val id: String,
    val name: String,
    val memberIds: List<String>,
    val mode: GroupMode,
    val updatedAt: Long,
    val autonomous: Boolean = false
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
    val lastSpokeAt: Long? = null,
    /** Ephemeral topic matches in this transcript, never promoted to shared/private memory. */
    val recalledIds: Set<String> = emptySet(),
    /** Current room only. No quotes or private state may enter these cues. */
    val peerTies: Map<String, PeerTie> = emptyMap(),
    val spontaneous: Boolean = false
)

enum class PeerTie(val cue: String) {
    MET("在群里直接聊过，可以自然接话，不装熟"),
    FAMILIAR("在不同日子有过几次来回，可以少些客套，也保留自己的看法"),
    RECONNECTING("以前在群里聊过，隔了很久，不假设熟悉对方近况"),
    GIVE_SPACE("对方明确想留点空间，先别主动追问，不假设已经和好"),
    KEEP_DISTANCE("你曾明确表示想留点空间，不必为了接话马上恢复亲近"),
    TRUSTED("在群里互相表达过支持或信任，可以坦诚一些，但不代表事事同意或知道对方的私事"),
    DISAGREEMENT("曾明确表达过不同意见，还没有双方说开的记录。可以保留分歧，不假定敌意或已经和好"),
    REPAIRED("有过分歧，后来一方道歉或提出和好、另一方明确接受。可以慢慢恢复默契，不必反复翻旧账")
}

/** Shared validation and bounded-window rules for group chat storage and backup import. */
object GroupRules {
    const val NAME_MAX = 40
    const val MEMBERS_MIN = 2
    const val MEMBERS_MAX = 8
    const val CONTEXT_RECENT_LIMIT = 20
    const val CONTEXT_REMEMBERED_LIMIT = 10
    const val CONTEXT_RECALL_LIMIT = 3
    const val PRIVATE_MEMORY_LINE_LIMIT = 12
    const val PRIVATE_MEMORY_MAX_CHARS = 1200

    /** Strip only leading addresses to members for topic lookup; keep the original transcript unchanged. */
    internal fun questionSubject(text: String, memberNames: Collection<String>): String {
        var rest = text.trimStart()
        if (!rest.startsWith('@') && !rest.startsWith('＠')) return rest
        val names = memberNames.map(String::trim).filter(String::isNotEmpty).sortedByDescending(String::length)
        while (rest.startsWith('@') || rest.startsWith('＠')) {
            val name = names.firstOrNull { rest.startsWith(it, 1, ignoreCase = true) } ?: break
            rest = rest.drop(1 + name.length).trimStart { it.isWhitespace() || it in "，,、：:" }
        }
        return rest
    }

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
