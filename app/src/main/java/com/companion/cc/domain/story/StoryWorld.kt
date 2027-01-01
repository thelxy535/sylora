package com.companion.cc.domain.story

import com.companion.cc.domain.chat.safePrefix
import kotlinx.serialization.Serializable

@Serializable
data class StoryActor(val id: String, val name: String, val description: String, val sourceCharacterId: String? = null)

/** 玩家这一句想做什么：说、做、想、以旁白身份写，或把这一轮交给角色自己演。 */
@Serializable
enum class StoryIntent(val label: String) {
    SPEAK("说"), ACT("做"), THINK("想"), DIRECT("导演"), PASS("旁观")
}

@Serializable
data class StoryAction(
    val id: String,
    val actorId: String,
    val text: String,
    val intent: StoryIntent = StoryIntent.ACT,
    val targetId: String? = null
)

@Serializable
data class StoryBeat(val actorId: String?, val text: String)

/** 场面：在哪里、什么时候、谁在场。角色可以进出，进出会写进那一回。 */
@Serializable
data class StoryScene(
    val location: String = "",
    val time: String = "",
    val present: List<String> = emptyList()
)

@Serializable
data class StoryTurn(
    val action: StoryAction,
    val beats: List<StoryBeat>,
    /** 这一回结束时的场面快照；旧存档没有这一段时为 null。 */
    val scene: StoryScene? = null
)

/** 世界书条目：正文里的关键词出现时，把设定补进这一轮请求。 */
@Serializable
data class StoryLore(
    val id: String,
    val keys: List<String>,
    val text: String,
    val enabled: Boolean = true
)

@Serializable
enum class StoryPov { SECOND, FIRST, THIRD }

@Serializable
enum class StoryPace { BRIEF, STANDARD, RICH }

/** 写作设置：视角、节奏、额外文风要求、内容尺度。 */
@Serializable
data class StoryDirective(
    val pov: StoryPov = StoryPov.SECOND,
    val pace: StoryPace = StoryPace.STANDARD,
    val tone: String = "",
    val mature: Boolean = false
) {
    fun clipped(): StoryDirective = copy(tone = tone.trim().safePrefix(StoryLimits.TONE))
}

@Serializable
data class StoryWorld(
    val id: String,
    val title: String,
    val setting: String,
    val opening: String,
    val cast: List<StoryActor>,
    val protagonistId: String,
    val playerId: String,
    val turns: List<StoryTurn> = emptyList(),
    val pending: StoryAction? = null,
    val updatedAt: Long,
    val directive: StoryDirective = StoryDirective(),
    val lore: List<StoryLore> = emptyList(),
    val favorite: Boolean = false,
    val suggestions: List<String> = emptyList(),
    val scene: StoryScene = StoryScene()
) {
    /** 旧档的空名单表示全员在场，不是空舞台。 */
    fun presentActors(): List<StoryActor> = if (scene.present.isEmpty()) cast else cast.filter { it.id in scene.present }

    fun isPresent(actorId: String): Boolean = cast.any { it.id == actorId } &&
        (scene.present.isEmpty() || actorId in scene.present)

    internal fun maySpeak(actorId: String) = actorId != playerId && isPresent(actorId)

    // Older versions let a role switch or a rewind leave the player outside the scene.
    // Only repair the current scene, never rewrite recorded turns or silently change the addressee.
    internal fun resumePlayable(): StoryWorld = resumeWith(pending?.targetId)

    private fun resumeWith(targetId: String?): StoryWorld {
        val player = pending?.actorId ?: playerId
        var next = scene
        if (next.present.isNotEmpty()) {
            if (player !in next.present && cast.any { it.id == player }) next = next.copy(present = next.present + player)
            if (targetId != null && targetId !in next.present && cast.any { it.id == targetId }) {
                next = next.copy(present = next.present + targetId)
            }
        }
        return if (player == playerId && next === scene) this else copy(playerId = player, scene = next)
    }

    fun enterScene(actorId: String, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再调整在场角色" }
        require(cast.any { it.id == actorId }) { "角色不在这部故事中" }
        if (isPresent(actorId)) return this
        return copy(scene = scene.copy(present = scene.present + actorId), updatedAt = now)
    }

    fun exitScene(actorId: String, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再调整在场角色" }
        check(actorId != playerId) { "你扮演的角色不能离场" }
        check(isPresent(actorId)) { "角色已经离场" }
        val remaining = presentActors().map { it.id } - actorId
        check(remaining.isNotEmpty()) { "场上至少要留下一个角色" }
        return copy(scene = scene.copy(present = remaining), updatedAt = now)
    }

    fun withScene(location: String, time: String, now: Long): StoryWorld = copy(
        scene = scene.copy(location = location.trim().safePrefix(StoryLimits.LOCATION), time = time.trim().safePrefix(StoryLimits.TIME)),
        updatedAt = now
    )

    internal fun saveScene(next: StoryScene, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再调整场面" }
        val ids = next.present
        check(ids.isEmpty() || (playerId in ids && ids.distinct().size == ids.size && ids.all { id -> cast.any { it.id == id } })) {
            "在场角色已变化，请重新设置"
        }
        return copy(scene = next.copy(location = next.location.trim().safePrefix(StoryLimits.LOCATION),
            time = next.time.trim().safePrefix(StoryLimits.TIME)), updatedAt = now, suggestions = emptyList())
    }

    internal fun addActor(actor: StoryActor, now: Long): StoryWorld {
        check(pending == null && cast.size < StoryLimits.CAST) { "请先处理待续写行动或检查角色数量" }
        check(cast.none { it.id == actor.id || (actor.sourceCharacterId != null && it.sourceCharacterId == actor.sourceCharacterId) }) {
            "角色已在这部故事中"
        }
        // Freeze implicit rosters before expanding the cast, including on pre-scene saves.
        val previous = cast.map { it.id }
        val history = turns.map { turn ->
            val snapshot = turn.scene ?: StoryScene()
            if (snapshot.present.isEmpty()) turn.copy(scene = snapshot.copy(present = previous)) else turn
        }
        val next = if (scene.present.isEmpty()) scene else scene.copy(present = scene.present + actor.id)
        return copy(cast = cast + actor, turns = history, scene = next, suggestions = emptyList(), updatedAt = now)
    }

    fun stage(action: StoryAction, now: Long): StoryWorld {
        check(pending == null) { "还有一条行动待续写" }
        check(turns.size < StoryLimits.TURNS) { "这部故事已达到存档上限" }
        validateAction(action)
        return copy(pending = action, suggestions = emptyList(), updatedAt = now)
    }

    fun revisePending(expected: StoryAction, replacement: StoryAction, now: Long): StoryWorld {
        check(pending == expected && expected.actorId == playerId) { "这条待续写行动已经变化" }
        validateAction(replacement)
        check(replacement.id != expected.id) { "请重新提交这条行动" }
        return copy(pending = replacement, updatedAt = now)
    }

    private fun validateAction(action: StoryAction) {
        check(action.intent == StoryIntent.DIRECT || action.intent == StoryIntent.PASS || action.actorId == playerId) { "你已换角，请重新发送" }
        check(isPresent(playerId) && isPresent(action.actorId)) { "角色不在场上" }
        check(action.text.isNotBlank() && action.text.length <= StoryLimits.ACTION) { "请把行动控制在 ${StoryLimits.ACTION} 字以内" }
        action.targetId?.let { target ->
            check(action.intent == StoryIntent.SPEAK && maySpeak(target)) { "请重新选择在场的说话对象" }
        }
    }

    fun finish(action: StoryAction, beats: List<StoryBeat>, now: Long, suggestions: List<String> = emptyList()): StoryWorld {
        check(pending == action && (playerId == action.actorId || action.intent == StoryIntent.DIRECT || action.intent == StoryIntent.PASS)) {
            "这条待续写行动已经变化"
        }
        check(beats.size in 1..StoryLimits.BEATS && beats.all {
            it.text.isNotBlank() && it.text.length <= StoryLimits.BEAT &&
                (it.actorId == null || maySpeak(it.actorId))
        }) { "续写包含玩家、已离场角色或无效内容，请重试" }
        val next = suggestions.map { it.trim() }.filter { it.isNotEmpty() && it.length <= StoryLimits.SUGGESTION }
            .distinct().take(StoryLimits.SUGGESTIONS)
        return copy(turns = turns + StoryTurn(action, beats, scene), pending = null, suggestions = next, updatedAt = now)
    }

    fun switchRole(actorId: String, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再换角" }
        require(cast.any { it.id == actorId }) { "角色不在这部故事中" }
        check(isPresent(actorId)) { "请先在「场面」中让角色入场" }
        return copy(playerId = actorId, suggestions = emptyList(), updatedAt = now)
    }

    fun reviseDetails(title: String, setting: String, opening: String, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再修改设定" }
        val nextTitle = title.trim()
        val nextSetting = setting.trim()
        val nextOpening = opening.trim()
        require(nextTitle.isNotEmpty() && nextTitle.length <= StoryLimits.TITLE) { "故事名需要 1 到 ${StoryLimits.TITLE} 字" }
        require(nextSetting.isNotEmpty() && nextSetting.length <= StoryLimits.SETTING) { "世界设定需要 1 到 ${StoryLimits.SETTING} 字" }
        require(nextOpening.length <= StoryLimits.OPENING) { "开场一幕不超过 ${StoryLimits.OPENING} 字" }
        return copy(title = nextTitle, setting = nextSetting, opening = nextOpening, updatedAt = now)
    }

    fun reviseDirective(directive: StoryDirective, now: Long): StoryWorld = copy(directive = directive.clipped(), updatedAt = now)

    fun withLore(lore: List<StoryLore>, now: Long): StoryWorld =
        copy(lore = lore.filter { it.text.isNotBlank() && it.keys.any(String::isNotBlank) }.take(StoryLimits.LORE), updatedAt = now)

    fun toggleFavorite(now: Long): StoryWorld = copy(favorite = !favorite, updatedAt = now)

    /** 撤回最后一个回合：旁白移除，行动回到待续写，可原样重试、修改或丢弃。 */
    fun undoLastTurn(now: Long): StoryWorld {
        check(pending == null) { "还有一条行动待续写" }
        val last = turns.lastOrNull() ?: error("还没有可撤回的回合")
        return atTurn(last, turns.dropLast(1), now).copy(pending = last.action)
    }

    /** 从指定回合重写：该回合及其之后的剧情被移除，原行动随结果返回，供输入框预填。 */
    fun rewindBefore(actionId: String, now: Long): Pair<StoryWorld, StoryAction> {
        check(pending == null) { "请先处理待续写行动，再重写剧情" }
        val index = turns.indexOfFirst { it.action.id == actionId }
        check(index >= 0) { "找不到这一回合" }
        val turn = turns[index]
        return atTurn(turn, turns.take(index), now) to turn.action
    }

    private fun atTurn(turn: StoryTurn, history: List<StoryTurn>, now: Long) = copy(
        turns = history, scene = turn.scene ?: StoryScene(), playerId = turn.action.actorId,
        suggestions = emptyList(), updatedAt = now
    ).resumeWith(turn.action.targetId)

    /** 把当前进度复制成一部独立的新故事，用于分支存档；原故事不受影响。 */
    fun branch(upToTurnId: String?, newId: String, title: String, now: Long): StoryWorld {
        check(pending == null) { "请先处理待续写行动，再分出新故事" }
        val base = if (upToTurnId == null) this else {
            val index = turns.indexOfFirst { it.action.id == upToTurnId }
            check(index >= 0) { "找不到这一回合" }
            atTurn(turns[index], turns.take(index + 1), now)
        }
        return base.copy(id = newId, title = title.trim().safePrefix(StoryLimits.TITLE).ifBlank { "分支故事" },
            suggestions = emptyList(), favorite = false, updatedAt = now)
    }

    /** 命中关键词的世界书条目，最多 LIMITS.LORE 条，按输入顺序拼接。 */
    fun loreFor(text: String): List<StoryLore> {
        if (text.isBlank()) return emptyList()
        val lower = text.lowercase()
        return lore.filter { entry ->
            entry.enabled && entry.keys.any { key -> key.isNotBlank() && lower.contains(key.lowercase()) }
        }.take(StoryLimits.LORE)
    }

    /** Keep the opening and the most recent complete summary lines, not a truncated first page. */
    fun recap(): String {
        val end = turns.size - StoryLimits.RECENT
        if (end <= 0) return ""
        val opener = opening.ifBlank { setting }.safePrefix(StoryLimits.RECAP_OPENING)
        var remaining = StoryLimits.RECAP - opener.length
        val lines = ArrayDeque<String>()
        for (i in end - 1 downTo 0) {
            val beats = turns[i].beats
            val beat = beats.firstOrNull { it.actorId == null } ?: beats.firstOrNull() ?: continue
            val speaker = beat.actorId?.let { id -> cast.find { it.id == id }?.name }?.let { "$it：" }.orEmpty()
            val line = "第 ${i + 1} 回：$speaker${firstSentence(beat.text)}"
            remaining -= line.length + 1
            if (remaining < 0) break
            lines.addFirst(line)
        }
        lines.addFirst(opener)
        return lines.joinToString("\n")
    }

    /** 纯文本全文，用于复制或分享；不含内部编号或普通聊天内容。 */
    fun transcript(): String {
        val names = cast.associate { it.id to it.name }
        fun StoryAction.line(): String {
            val name = names.getValue(actorId)
            val author = when (intent) {
                StoryIntent.SPEAK -> targetId?.let { "$name 对${names.getValue(it)}说" } ?: "$name 说"
                StoryIntent.ACT -> name
                StoryIntent.THINK -> "$name（心想）"
                StoryIntent.DIRECT, StoryIntent.PASS -> "【${intent.label}】"
            }
            return "$author：$text"
        }
        val lines = buildList {
            add(title)
            add("【世界设定】$setting")
            if (opening.isNotBlank()) add("【开场】$opening")
            if (cast.isNotEmpty()) add("【登场角色】" + cast.joinToString("、") {
                if (it.description.isBlank()) it.name else "${it.name}（${it.description}）"
            })
            add("【我扮演】${names[playerId].orEmpty()} · 主角 ${names[protagonistId].orEmpty()}")
            turns.forEachIndexed { index, turn ->
                add("")
                add("—— 第 ${index + 1} 回 ——")
                turn.scene?.let { scene ->
                    val where = listOf(scene.location, scene.time).filter { it.isNotBlank() }.joinToString(" · ")
                    if (where.isNotBlank()) add("（$where）")
                }
                add(turn.action.line())
                turn.beats.forEach { add("${it.actorId?.let(names::get) ?: "旁白"}：${it.text}") }
            }
            pending?.let {
                add("")
                add("【待续写】${it.line()}")
            }
        }
        return lines.joinToString("\n")
    }

    private fun firstSentence(text: String): String {
        val end = text.indexOfFirst { it == '。' || it == '！' || it == '？' || it == '.' || it == '!' || it == '?' }
        val cut = if (end >= 0) text.take(end + 1) else text
        return cut.safePrefix(60)
    }
}

object StoryLimits {
    const val RECENT = 4
    const val WORLDS = 12
    const val CAST = 8
    const val NAME = 30
    const val ROLE = 280
    const val TITLE = 60
    const val SETTING = 900
    const val OPENING = 650
    const val ACTION = 480
    const val TURNS = 150
    const val BEATS = 4
    const val BEAT = 400
    const val SUGGESTIONS = 3
    const val SUGGESTION = 80
    const val LORE = 20
    const val LORE_KEYS = 8
    const val LORE_TEXT = 400
    const val TONE = 240
    const val RECAP = 1200
    const val RECAP_OPENING = 200
    const val LOCATION = 40
    const val TIME = 40
}
