package com.companion.cc.domain.character

/**
 * Keeps small physical details coherent without turning the character into a
 * deterministic stage manager. A scene changes only when the reply contains
 * an explicit transition; ordinary location words are not enough.
 */
object SceneContinuityPolicy {
    private val transition = Regex("已经出门|刚出门|走出门|回到家|回家了|进了厨房|走进厨房|回到书桌|坐到书桌|上床|躺到床上|在外面|在厨房|在自己的桌边|在房间里|在床上")
    private val secondClause = Regex("(?=然后|接着|但是|不过|而是|却又|再去|准备|打算|明天|晚点|之后|待会|等会|想要|[你您他她]又?要|(?:却|但|还)?(?:没(?:有)?|不(?:想|会|要)?)(?:在|拿|放|走|穿|换|坐|躺|回|上床))")
    private val gesture = Regex("起身|站起|躺下|躺到|坐下|坐到|换上|穿上|穿好|放下|放回|搁下|拿起|端起|握住")
    private val momentary = Regex("点了?点?头|摇了?摇?头|眨眼|眨了眨眼|抬眼|垂眼|抿嘴|抿了抿|笑了|轻笑|叹了口气|停顿|愣了|看了[一两]眼|揉了揉|挑眉|皱眉")
    private val objectTail = Regex("(?:又|再|然后|接着|顺手|轻轻|慢慢|低头|喝了|喝一|抿了|抿一|看了|翻了|放到|放在|走进|走出|坐在|回到|递给)")
    private val displacedObject = Regex("(?:把|将)([^，]{1,12}?)上?$")
    private val nonPresent = Regex("如果|假如|要是|等到|等我|准备|打算|一会|待会|明[天早晚]|昨[天晚]|上次|曾经|之前|记得|以为|梦见|想象|说过|听说|建议|提醒|是不是|要不要|[没不别想要会将让请该能]")
    private val quoted = Regex("“[^”]*”|「[^」]*」|‘[^’]*’|\"[^\"]*\"")
    private val clauses = Regex("[^，,。！？!?；;\\n]+[，,。！？!?；;\\n]?")
    private val otherPerson = Regex("朋友|同事|同学|妈妈|爸爸|我妈|我爸|妹妹|哥哥|姐姐|弟弟|室友|邻居|店长|老板|客人|别人|有人|大家|我们|小[王李张陈刘赵]|[猫狗咪]")
    private val nonEvent = Regex("以前|平时|平常|总是|每次|每天|前天|那天|上周|去年|刚才还|当时|差点|差一点|要不|想过|过几天|可能|好像|也许|看见|看着|看到|盯着|听见|问我|告诉我|说我|提醒我|听到|发现|过去常|希望|晚点|小时候|比如|假装|担心")
    private val hypothetical = Regex("^(?:如果|假如|倘若|要是|等到|等我|明[天早晚]|昨[天晚]|上次|上周|那天|以前|前天|去年|当时|以后|下次|平时|每次|每天)")

    // Only infer from the speaker's own present-tense clauses. Keep the subject across a comma
    // (你回到家，坐下吧), but let a new explicit subject take over (你呢，我在厨房).
    private fun observable(text: String, narration: Boolean): String {
        var blocked = false
        var conditional = false
        val accepted = mutableListOf<String>()
        for (part in clauses.findAll(text.replace(quoted, "").replace(secondClause, "，"))) {
            val clause = part.value.trim()
            val body = clause.trimEnd('，', ',', '。', '！', '!', '；', ';').trim()
            val verb = listOfNotNull(transition.find(body), gesture.find(body)).minOfOrNull { it.range.first }
            val lead = body.take(verb ?: body.length)
            if (lead.startsWith("现在我") || lead.startsWith("我现在")) conditional = false
            if (hypothetical.containsMatchIn(lead)) conditional = true
            if (lead.startsWith('我') || lead.startsWith("现在我")) blocked = false
            val other = lead.any { it in "你您" } || (!narration && lead.any { it in "他她" }) ||
                otherPerson.containsMatchIn(lead)
            blocked = blocked || conditional || other || nonEvent.containsMatchIn(lead) || nonPresent.containsMatchIn(lead) || body.endsWith('？') ||
                body.endsWith('?') || body.endsWith('吗') || body.endsWith('吧') || body.contains("了没")
            if (!blocked && (narration || verb != null)) accepted += body
            if (clause.lastOrNull() !in listOf('，', ',')) { blocked = false; conditional = false }
        }
        return accepted.joinToString("，")
    }

    fun update(
        previous: InnerState,
        assistantText: String,
        action: String?,
        now: Long,
        declaredScene: SceneState? = null
    ): InnerState {
        val observedAction = action?.let { observable(it, narration = true) }?.takeIf { it.isNotBlank() }
        val combined = listOfNotNull(observable(assistantText, narration = false), observedAction).joinToString("，")
        val transitions = transition.findAll(combined).toList()
        val matchedTransition = transitions.lastOrNull()?.value
        val nextScene = if (matchedTransition != null) {
            when {
                matchedTransition.contains("回家") || matchedTransition.contains("到家") -> "刚回到家"
                matchedTransition.contains("厨房") -> "在厨房"
                matchedTransition.contains("书桌") || matchedTransition.contains("桌边") -> "在自己的桌边"
                matchedTransition.contains("床") -> "在房间里，状态放松"
                matchedTransition.contains("房间") -> "在房间里"
                matchedTransition.contains("已经出门") || matchedTransition.contains("刚出门") ||
                    matchedTransition.contains("走出门") || matchedTransition.contains("外面") -> "在外面"
                else -> previous.scene
            }
        } else previous.scene

        val base = previous.effectiveSceneState()
        val inferred = inferScene(base, combined, transitions, observedAction, now)
        val physicalScene = mergeDeclared(inferred, declaredScene, now)
        val moved = physicalScene.location != base.location || physicalScene.room != base.room
        return previous.copy(
            scene = if (declaredScene != null && moved) listOf(physicalScene.location, physicalScene.room)
                .filter(String::isNotBlank).distinct().joinToString(" · ") else nextScene,
            currentActivity = physicalScene.activity,
            recentAction = observedAction ?: if (moved || physicalScene.heldItem != base.heldItem ||
                physicalScene.posture != base.posture || physicalScene.clothing != base.clothing) "" else previous.recentAction,
            sceneUpdatedAt = if (moved || nextScene != previous.scene) now else previous.sceneUpdatedAt,
            physicalScene = physicalScene,
            updatedAt = now
        )
    }

    private fun inferScene(
        base: SceneState,
        combined: String,
        transitions: List<MatchResult>,
        action: String?,
        now: Long
    ): SceneState {
        var location = base.location
        var room = base.room
        var lastMove = -1
        for (match in transitions) {
            val step = match.value
            val oldLocation = location
            val oldRoom = room
            when {
                "回家" in step || "到家" in step -> { location = "家"; room = "" }
                "出门" in step || "外面" in step -> { location = "外面"; room = "" }
                else -> {
                    if (location == "外面") location = ""
                    room = when {
                        "厨房" in step -> "厨房"
                        "桌" in step -> "书房"
                        "床" in step -> "卧室"
                        else -> "房间"
                    }
                }
            }
            if (location != oldLocation || room != oldRoom) lastMove = match.range.first
        }
        val moved = lastMove >= 0
        var posture = if (moved) "" else base.posture
        var clothing = base.clothing
        var heldItem = base.heldItem
        val changes = gesture.findAll(combined).toList()
        for ((index, match) in changes.withIndex()) {
            val end = changes.getOrNull(index + 1)?.range?.first ?: combined.length
            val tail = combined.substring(match.range.last + 1, end).substringBefore('，').trim().removePrefix("了")
            val item = displacedObject.find(combined.substring(0, match.range.first))?.groupValues?.get(1)
                ?: tail.take(objectTail.find(tail)?.range?.first ?: tail.length).trimEnd('又', '再', '并').take(12)
            when (match.value) {
                "起身", "站起" -> if (match.range.first >= lastMove) posture = "站着"
                "躺下", "躺到" -> if (match.range.first >= lastMove) posture = "躺着"
                "坐下", "坐到" -> if (match.range.first >= lastMove) posture = "坐着"
                "换上", "穿上", "穿好" -> if (item.isNotBlank()) clothing = item
                "拿起", "端起", "握住" -> if (item.isNotBlank()) heldItem = item
                "放下", "放回", "搁下" -> if (item.isBlank() || heldItem.contains(item) || item.contains(heldItem)) heldItem = ""
            }
        }
        // A nod is useful for avoiding repetition, not the answer to “what are you doing?”.
        // Only the action after the last move can still be in progress in this room.
        val actionStart = combined.length - action.orEmpty().length
        val remaining = if (lastMove >= actionStart) combined.substring(lastMove) else action.orEmpty()
        val ongoing = remaining.split('，').filterNot { momentary.containsMatchIn(it) ||
            gesture.containsMatchIn(it) || transition.containsMatchIn(it) }.joinToString("，")
        return base.copy(
            location = location,
            room = room,
            posture = posture,
            clothing = clothing,
            heldItem = heldItem,
            activity = ongoing.ifBlank { if (moved) "" else base.activity },
            transitionedAt = if (moved) now else base.transitionedAt
        )
    }

    private fun mergeDeclared(base: SceneState, declared: SceneState?, now: Long): SceneState {
        if (declared == null) return base
        val location = declared.location.ifBlank { base.location }
        val room = declared.room.ifBlank { if (location != base.location) "" else base.room }
        val moved = location != base.location || room != base.room
        return base.copy(
            location = location,
            room = room,
            posture = declared.posture.ifBlank { if (moved) "" else base.posture },
            clothing = declared.clothing.ifBlank { base.clothing },
            heldItem = declared.heldItem.ifBlank { base.heldItem },
            activity = declared.activity.ifBlank { if (moved) "" else base.activity },
            transitionedAt = now
        )
    }
}
