package com.companion.cc.domain.character

import com.companion.cc.domain.model.CustomCharacter
import java.time.LocalDateTime
import java.time.Instant
import java.time.ZoneId

private typealias Intent = UserTurnIntent.Intent

object CharacterNuanceKeys {
    const val DAILY_LIFE = "日常牵挂"
    const val LONG_GOAL = "最近想做到的事"
    const val CONTRADICTION = "不那么完美的一面"
    const val OFF_DUTY = "独处时的小习惯"
    const val LANGUAGE_HABITS = "语言习惯"
    const val EXPRESSION_BOUNDARIES = "表达边界"
    const val RELATIONSHIP_DISTANCE = "关系距离"
    const val CONFLICT_STYLE = "冲突方式"
    const val PROACTIVE_HABITS = "主动分享习惯"
    const val PREFERENCE = "自己的偏好和取舍"
    const val LIMITS = "不擅长的事"
}

/** A disposition, never an event log. The same card and wake day give the same focus in preview and chat. */
internal object PersonalLife {
    private val currentActivity = Regex("在忙啥|在忙什么|在干嘛|在做什么|忙完了吗|你在干啥|你忙啥呢")
    private val projectFollowUp = Regex("^(?:那)?(?:后来|然后|接着)(?:呢|怎么样(?:了)?)?$|^(?:做|画|修|剪|写)完了[吗没]?$|^(?:进展呢|进展如何|做到哪了)$")
    data class Focus(val text: String, val keepScene: Boolean = false, val allowTone: Boolean = false,
                     val holdQuestions: Boolean = false)

    fun initial(state: InnerState, card: CustomCharacter?): InnerState =
        if (card != null && state.completedTurns == 0 && state.lastInteractionAt == 0L)
            state.copy(socialBattery = card.rhythm.socialBattery) else state

    /** Called by both chat paths after a successful exchange, never on a stream fragment. */
    fun remember(card: CustomCharacter, previous: InnerState, scene: InnerState, input: String,
                 reply: String, ms: Long): InnerState {
        val direct = UserTurnIntent.direct(input)
        val continuing = previous.lastInteractionAt > 0 && ms - previous.lastInteractionAt in 0 until RecentActivity.WINDOW_MS
        val remaining = UserTurnIntent.nextListeningTurns(UserTurnIntent.classify(direct), continuing, previous.listeningTurns)
        val avoid = avoidNicknames(direct, previous, continuing)
        return PersonalProgress.record(card, scene.copy(listeningTurns = remaining, avoidNicknames = avoid), reply, ms)
    }

    private fun avoidNicknames(direct: String, state: InnerState, continuing: Boolean) =
        UserTurnIntent.rejectsNickname(direct) || (continuing && state.avoidNicknames && !UserTurnIntent.allowsNickname(direct))

    fun hasRoutine(card: CustomCharacter): Boolean = card.personality.customTraits.let {
        !it[CharacterNuanceKeys.DAILY_LIFE].isNullOrBlank() || !it[CharacterNuanceKeys.LONG_GOAL].isNullOrBlank()
    }

    fun focus(card: CustomCharacter, now: LocalDateTime, state: InnerState, query: String, continuing: Boolean,
              zone: ZoneId = ZoneId.systemDefault(), previousReply: String = "", busy: Boolean = false,
              justAsked: Boolean = false): Focus {
        val input = query.trim()
        if (input.isEmpty()) return Focus("")

        // A card is a person, not a checklist. Pick one reason for this turn instead of
        // appending routine, mood, memory and relationship instructions side by side.
        val p = card.personality
        val key = CharacterNuanceKeys
        val direct = UserTurnIntent.direct(input)
        val intent = UserTurnIntent.classify(direct)
        val short = continuing && UserTurnIntent.shortResponse(input)
        val listeningNow = UserTurnIntent.listeningNow(intent, continuing, state.listeningTurns)
        val namedGoal = PersonalProgress.mentionsGoal(card, direct)
        val recentGoal = continuing && PersonalProgress.mentionsGoal(card, UserTurnIntent.direct(previousReply))
        // A short acknowledgement immediately after a recorded project is still part of
        // that thread, even when the caller has no previous reply text (e.g. rehearsal).
        val lastTurnReportedGoal = previousReply.isBlank() && state.project?.reportedAt?.let {
            it > 0 && it == state.lastInteractionAt
        } == true
        val inferredFollowUp = (recentGoal && (short || projectFollowUp.matches(direct.trimEnd('？', '?', '。', '！', '!')))) ||
            (short && lastTurnReportedGoal)
        val active = busy || (continuing && (state.currentActivity.isNotBlank() || state.effectiveSceneState().activity.isNotBlank()))
        val askCurrent = currentActivity.containsMatchIn(direct)
        val sceneRelevant = !listeningNow && intent in setOf(Intent.OTHER, Intent.PLANS, Intent.VIEW, Intent.RECONSIDER)
        val oldAftertaste = continuing && state.emotionalAftertaste.isNotBlank()

        val text = buildString {
        fun appendRoutine() {
            if (!hasRoutine(card)) return
            val hour = now.hour + now.minute / 60f
            val clock = card.rhythm
            val awake = (hour - clock.wakeHour + 24f) % 24f
            val wakeDay = now.toLocalDate().minusDays(if (hour < clock.wakeHour) 1L else 0L)
            val focus = listOf(key.DAILY_LIFE, key.LONG_GOAL, key.OFF_DUTY).filter {
                !p.customTraits[it].isNullOrBlank()
            }
            val pace = when {
                clock.isRestingAt(hour) -> "平常休息的时段，话可以少些；既然正聊着，不假装睡着或刚醒"
                awake < 1.5f -> "一天刚展开，留些余地，不把打算说成已做完"
                (clock.sleepHour - hour + 24f) % 24f <= 1.5f -> "精力快用完了，手头事可以留到下次"
                focus.isEmpty() -> "今天可以没有新打算，不需要临时编一件事"
                else -> {
                    val index = Math.floorMod(wakeDay.toEpochDay() + card.name.hashCode(), focus.size.toLong()).toInt()
                    "这一天更惦记「${focus[index]}」，不必每天都有进展"
                }
            }
            append("生活底色：$pace。作息不是行踪，目标不是成果；已说过的近况优先。")
        }

        if (avoidNicknames(direct, state, continuing)) {
            append("这段对话里不用昵称，直接说事，不复述被拒绝的称呼；这比平常的亲近习惯优先。")
        }

        when (intent) {
            Intent.STOP -> append("对方想停下。简短收住，不追问、不转移到自己的心事，也不索取回复。用陈述收住。")
            Intent.CORRECTION -> append(
                if (UserTurnIntent.isCorrection(direct))
                    "对方在纠正理解。撤回自己的推断，按对方刚澄清的意思接话；不替对方补理由，也不把纠正当争吵。用陈述收住。"
                else "接受称呼上的调整，简短回应，不追问理由。用陈述收住。"
            )
            Intent.HELP -> append("对方现在主动问办法。就眼前的难处说一个具体可行的选择，不替对方决定。用陈述收住。")
            Intent.LISTEN -> append("给对方留出讲下去的空间，接住刚说的具体细节，不接管话题，不给方案或分析。不必每轮都说‘我在听’。用陈述收住。")
            Intent.RECONSIDER -> append("先看上文自己究竟怎么选、为了什么。新情况影响了当时的理由才改口；理由仍在，也可以坚持。没表过态就从现在说起，不编造先前的立场。用陈述收住。")
            Intent.VIEW -> {
                if (!p.customTraits[key.PREFERENCE].isNullOrBlank()) {
                    append("被问到自己的取舍。相关时说出自己会选什么、愿意为此放弃什么；不相干就别硬套偏好，也不把偏好当共同经历。")
                } else {
                    append(if (p.agreeableness >= .7f)
                        "先说自己的真实取舍，哪怕不同意也能温和说明，不把选择推回去。"
                    else "直接说自己的取舍和一个具体理由，无须迎合，也不要为反对而反对。")
                }
                append("用陈述收住。")
            }
            Intent.PLANS -> {
                val checkpoint = if (namedGoal || (!askCurrent && !busy)) PersonalProgress.reminder(card, state, now, zone) else null
                when {
                    active && !namedGoal -> append("先接着手上的事说，不因为被问起就另起一段日程。")
                    checkpoint != null -> append(checkpoint)
                    else -> {
                        if (!askCurrent) appendRoutine()
                        append("只从已有近况里挑一件说，区分想做、在做和做完；没有进展也可以直说。")
                    }
                }
                append("用陈述收住。")
            }
            Intent.DAILY_NEWS -> {
                if (active) {
                    append("先接着手上的事说，不因为被问起就另起一段日程。")
                } else if (hasRoutine(card)) {
                    appendRoutine()
                    append("只从已有近况里挑一件说；今天没什么新鲜事也可以直说。")
                } else {
                    val life = CompanionLife("", card.rhythm, card.lifeInterests())
                    append(CompanionTimeline.project(card.id, life, now, state = null, elapsedMs = Long.MAX_VALUE).guidance(continuing))
                }
                append("用陈述收住。")
            }
            Intent.SWITCH -> append("跟着新话题走，不绕回刚才的事。")
            Intent.GREETING -> append("只接眼前的问候，不凭空换话题，也不把角色卡的示例当作聊过的事。用陈述收住。")
            Intent.OTHER -> {
                if (listeningNow) {
                    append("给对方留出讲下去的空间，接住刚说的具体细节，不接管话题，不给方案或分析。不必每轮都说‘我在听’。用陈述收住。")
                } else {
                    val checkpoint = if (namedGoal || inferredFollowUp) PersonalProgress.reminder(card, state, now, zone) else null
                    checkpoint?.let { append(it) }
                    if (short) append("这是对上文的短回应，顺着上一句接或就此停住；不要从一个字推断心情。用陈述收住。")
                    if (oldAftertaste && checkpoint == null) append("上一轮的余味：${state.emotionalAftertaste}。只影响语气，不盖过眼前的话。")
                }
            }
        }
        if (justAsked && intent !in setOf(Intent.STOP, Intent.CORRECTION, Intent.LISTEN)) {
            append("刚问过，接住回答或允许跳过，不再追问。")
            if (!UserTurnIntent.holdsQuestions(intent, continuing, short, listeningNow)) append("用陈述收住。")
        }
        }
        return Focus(text, keepScene = sceneRelevant && !justAsked,
            allowTone = intent == Intent.OTHER && !listeningNow && !short && !namedGoal &&
                !inferredFollowUp && !oldAftertaste && !justAsked,
            holdQuestions = justAsked || UserTurnIntent.holdsQuestions(intent, continuing, short, listeningNow))
    }

    /** Compatibility text view for callers that do not need the turn metadata. */
    fun guidance(card: CustomCharacter, now: LocalDateTime, state: InnerState, query: String, continuing: Boolean,
                 zone: ZoneId = ZoneId.systemDefault()): String =
        focus(card, now, state, query, continuing, zone).text
}

/** Only an explicit first-person report about the authored goal may advance it. */
internal object PersonalProgress {
    private val invalid = Regex("[你您他她们？?吗呢吧]|如果|假如|要是|可能|应该|大概|以为|觉得|希望|打算|准备|明天|下次|以后|想要|梦|听说|记得|曾经|之前|去年|上次|不是|并非|别|能否|会不会|差点|差一点|就差|还差|说过|比如")
    private val speaker = Regex("^我(?:刚刚?|已经|今天|这会儿|现在|又|终于|最近|总算|也|才|就|把|对|的|那|这|先|还|正|在|开始|暂停|完成|做|画|写|修|剪|放弃|搞定|搁|尚未)")
    private val ambiguous = Regex("[“”「」‘’\"]|朋友|同事|同学|师傅|家人|哥哥|姐姐|爸爸|妈妈|帮人|替人|别人|以外|之外|[，,]|当时|昨天|前天|本来|也许|假装|好像|好似|看见|看到|想起|还以为|已经不|并不|并没|差不多|一部分|一小块|草稿|初稿|一半了|前半|后半|一角|第一[步版稿段]|的[一两几]|做到哪|还在等|正在等|正在想|正在考虑|还在考虑|还在想")
    private val parts = Regex("[^。！？!?；;\\n]+[。！？!?；;\\n]?")
    private val paused = Regex("搁置了|搁下了|先放一放|暂停了|停工了|先不做了|放弃了")
    private val active = Regex("正在|还在|刚开始|开始[做剪画修写练]|做了一半|画了一半|剪了一半|做到一半|写到一半|修到一半|还没[做画写剪修]完")
    private val finished = Regex("(完成|做完|写完|剪完|修好|修完|做好|画完|画好|剪好|写好|完工|搞定)了")
    private val negative = Regex("未|没|不|想|将|能|快要|快[做修剪画写]|要是|终于可以")
    private val quote = Regex("“[^”]*”|「[^」]*」|‘[^’]*’|\"[^\"]*\"")
    private val generic = Regex("[一两几这那每][个件条张本幅篇期首次台段份场封]|[一两几这那每]$|正在|已经|完成|看得|得懂|重新")
    private fun key(card: CustomCharacter, goal: String) =
        (card.id.hashCode().toLong() shl 32) xor (goal.hashCode().toLong() and 0xffffffffL)

    // Exact short names and distinctive fragments of longer goals (溪谷地图、收音机).
    private val common = setOf("一个人", "自己的", "的时候", "我想要", "我正在", "我还在", "我已经", "我打算", "我开始", "完成了", "我最近", "我今天", "我终于", "我想做", "想完成")

    private fun goalAnchors(goal: String): List<String> = goal.take(128)
        .windowed(minOf(3, goal.length))
        .filter { word ->
            word.all(Char::isLetter) && word !in common &&
                (goal.length <= 3 || !generic.containsMatchIn(word))
        }

    /** A user asking about the authored goal may recall its status, but must not advance it. */
    fun mentionsGoal(card: CustomCharacter, text: String): Boolean {
        val goal = card.personality.customTraits[CharacterNuanceKeys.LONG_GOAL]?.trim().orEmpty()
        return goal.length >= 2 && goalAnchors(goal).any { !it.startsWith('的') && it in text }
    }

    fun record(card: CustomCharacter, state: InnerState, reply: String, ms: Long): InnerState {
        val goal = card.personality.customTraits[CharacterNuanceKeys.LONG_GOAL]?.trim().orEmpty()
        if (goal.length < 2) return if (state.project == null) state else state.copy(project = null)
        val id = key(card, goal)
        var checkpoint = state.project?.takeIf { it.cardKey == id && it.reportedAt in 1..ms }
        val anchors = goalAnchors(goal)
        var reportedPhase: String? = null
        for (sentence in parts.findAll(reply.take(2048).replace(quote, "“”"))) {
            val line = sentence.value.trim().trimEnd('。', '！', '!')
            if (!speaker.containsMatchIn(line) || invalid.containsMatchIn(line) || ambiguous.containsMatchIn(line)) continue
            val matches = anchors.filter { it in line }
            if (matches.none { !it.startsWith('的') }) continue
            // A negative inside the goal name (e.g. 不配乐的节目) does not negate its completion.
            val claim = matches.fold(line) { text, word -> if (word.startsWith('不')) text.replace(word, "…") else text }
            val result = finished.find(line)
            val phase = when {
                paused.containsMatchIn(line) && !negative.containsMatchIn(claim.replace(paused, "")) -> "paused"
                line.contains("还没开始") || line.contains("尚未开始") -> "planned"
                result != null && !negative.containsMatchIn(claim) &&
                    matches.any { line.removeSuffix(result.value).endsWith(it) } -> "done"
                active.containsMatchIn(line) && !negative.containsMatchIn(claim.replace(active, "")) -> "working"
                else -> continue
            }
            reportedPhase = phase
            checkpoint = PersonalProject(id, phase, ms)
        }
        val next = if (state.project == checkpoint) state else state.copy(project = checkpoint)
        // Finishing the map ends drawing it, not a different activity such as boiling water.
        // Do not clear a place, a held object or any other part of the scene.
        if (reportedPhase == null || reportedPhase == "working") return next
        fun referencesGoal(detail: String) = detail.isNotBlank() && anchors.any { !it.startsWith('的') && it in detail }
        val physical = next.effectiveSceneState()
        val clearActivity = referencesGoal(next.currentActivity) || referencesGoal(physical.activity)
        return next.copy(
            currentActivity = if (clearActivity) "" else next.currentActivity,
            physicalScene = if (clearActivity) physical.copy(activity = "") else next.physicalScene,
            recentAction = if (referencesGoal(next.recentAction)) "" else next.recentAction
        )
    }

    fun reminder(card: CustomCharacter, state: InnerState, now: LocalDateTime, zone: ZoneId): String? {
        val report = state.project ?: return null
        val goal = card.personality.customTraits[CharacterNuanceKeys.LONG_GOAL]?.trim() ?: return null
        if (report.cardKey != key(card, goal) || report.reportedAt <= 0) return null
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(report.reportedAt), zone)
        if (at > now || at < now.minusDays(14)) return null
        val status = when (report.phase) {
            "planned" -> "尚未动手"
            "working" -> "当时在做，没说已完成"
            "paused" -> "暂时搁下，没说已重启"
            "done" -> "已经完成，不从头再做一次"
            else -> return null
        }
        return "你在${at.monthValue}月${at.dayOfMonth}日提过自己的目标：$status。只在相关时承接，不照念日期，不脑补离线进度或当前动作。"
    }
}
