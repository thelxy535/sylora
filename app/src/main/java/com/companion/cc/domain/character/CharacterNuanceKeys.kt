package com.companion.cc.domain.character

import com.companion.cc.domain.model.CustomCharacter
import java.time.LocalDateTime
import java.time.Instant
import java.time.ZoneId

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
    private val space = listOf("别问了", "别再问", "别追问", "不想说", "不想聊", "先不聊", "让我静静", "别打扰", "想一个人待", "到此为止", "先说到这")
    private val listening = listOf("听我说", "听我讲", "不用安慰", "别给建议", "别给我建议", "不用给建议", "不要建议", "别讲道理", "只是想吐槽", "只想吐槽", "想发发牢骚", "别分析", "听着就好", "听我吐槽", "让我说完")
    private val advice = Regex("怎么办|怎么做才好|怎么回[他她复]|怎么处理|该怎么|有啥办法|有什么办法|出个主意|给(?:我)?(?:点|个|些|一点)?建议|帮我(?:分析|想想|想个)")
    private val noAdvice = Regex("(?:别|不要|不用|不需要|不想听)(?:再|急着)?(?:给我?|帮我|告诉我)?(?:点|些|任何)?(?:建议|分析|想办法|该?怎么办|该怎么做)")
    private val revision = Regex("[，,。；;！!\\n]\\s*(?:不过|但|可|那)?(?:现在|这次|这回|还是|改主意了)")
    private val change = Regex("换个?话题|聊点别的|说点别的|说完了|吐槽完了|说回正事|不说这个|说说你|对了[，,]")
    private val reported = Regex("“[^”]*”|「[^」]*」|‘[^’]*’|\"[^\"]*\"|(?:他|她|朋友|同事|妈妈|爸爸|对方)(?:刚才|昨天|却|又|也|都)?(?:跟我|对我)?(?:说|问|叫|让我|不想|不肯|不愿|不听)[^，,。！？!?；;]*")
    private val negated = Regex("(?:并?不是|没有|并非|你不肯|你不愿|你不想|你没|你不|没人|不愿意|不想再?)(?:说|要|让你)?(?:不想[说聊]|听我[说讲]|别问了|给我建议|问怎么办)")
    // 这些不是新增字段，只是把同一张角色卡里已经写下的取舍，在自然问法里识别出来。
    private val ownView = Regex("你自己呢|你怎么看|你怎么想|你(?:更)?喜欢|你更想|你选(?:哪个|什么)|说实话|你觉得呢|换成你呢|如果是你呢")
    private val reconsider = Regex("你(?:还|会不会|会|现在|这次|刚才|又|突然|为什么|是|不是|依然|仍然|还是|愿意|想|要|也|打算)*(?:改主意|改变(?:主意|想法|看法|决定)|改口|坚持原来|选原来)|你(?:还是|依然|仍然|还)会?选|(?:^|[，,。])\\s*(?:还会选|还是会选|依然选|仍然选|为什么(?:又|突然)?改口)")
    private val plans = Regex("在忙啥|在忙什么|在干嘛|在做什么|有啥打算|什么安排|最近怎么样|有什么计划|忙完了吗|你在干啥|你忙啥呢|说说你(?:近况|最近)|(?:你(?:的)?(?:事|目标|计划|项目)?|)(?:进展如何|进展呢|做到哪了)")
    private val currentActivity = Regex("在忙啥|在忙什么|在干嘛|在做什么|忙完了吗|你在干啥|你忙啥呢")
    private val dailyNews = Regex("(?:你)?(?:今天|最近)(?:有(?:没)?有?|碰到什么|遇到什么|有什么样的)(?:什么|啥|些)?新鲜事")
    private val projectFollowUp = Regex("^(?:那)?(?:后来|然后|接着)(?:呢|怎么样(?:了)?)?$|^(?:做|画|修|剪|写)完了[吗没]?$|^(?:进展呢|进展如何|做到哪了)$")
    private val shortAnswer = setOf("嗯", "嗯嗯", "行", "好", "好的", "好呀", "对", "是", "不是", "随便", "哦", "没有", "还好", "算了")
    private val greeting = Regex("^(?:hi|hello|hey|嗨|你好|哈喽|在吗|早|早安|早上好|晚上好)[!！?？。,.，～~ ]*$", RegexOption.IGNORE_CASE)

    private val rejectName = Regex("(?:^|[，,。！？!；;\\n])\\s*(?:请|以后|麻烦你|你|请你|以后请|你以后)?(?:别|不要)再?" +
        "(?:这么叫我|这样叫我|用昵称(?:叫我)?|[叫喊]我(?:宝贝|宝宝|亲爱的|小可爱|老婆|老公|亲|昵称|小名))" +
        "[了啦啊]?(?=$|[，,。！!；;\\n])")
    private val allowName = Regex("^(?:现在|以后)?(?:可以用昵称|可以叫我昵称|可以用昵称叫我|可以这么叫我|可以这样叫我)了?[。！!~～]?$")
    private val corrected = Regex("(?:^|[，,。！？!?；;\\n])\\s*(?:你误会我了|你误会了|你理解错了|我不是那个意思|你记错了|我没这么说过)(?=$|[，,。！？!?；;\\n])")
    private enum class Request { STOP, LISTEN, HELP, SWITCH, CORRECTION, VIEW, RECONSIDER, PLANS, DAILY_NEWS, GREETING, OTHER }
    data class Focus(val text: String, val keepScene: Boolean = false, val allowTone: Boolean = false,
                     val holdQuestions: Boolean = false)

    private fun directSpeech(query: String) = query.replace(reported, " ").replace(negated, " ").trim()

    private fun request(direct: String): Request {
        val latest = revision.findAll(direct).lastOrNull()?.let { direct.substring(it.range.first) }
        return when {
            space.any(direct::contains) -> Request.STOP
            latest != null && advice.containsMatchIn(latest) && !noAdvice.containsMatchIn(latest) &&
                listening.none(latest::contains) -> Request.HELP
            listening.any(direct::contains) || noAdvice.containsMatchIn(direct) -> Request.LISTEN
            corrected.containsMatchIn(direct) || rejectName.containsMatchIn(direct) -> Request.CORRECTION
            advice.containsMatchIn(direct) -> Request.HELP
            reconsider.containsMatchIn(direct) -> Request.RECONSIDER
            ownView.containsMatchIn(direct) -> Request.VIEW
            dailyNews.containsMatchIn(direct) -> Request.DAILY_NEWS
            plans.containsMatchIn(direct) -> Request.PLANS
            change.containsMatchIn(direct) -> Request.SWITCH
            greeting.matches(direct) -> Request.GREETING
            else -> Request.OTHER
        }
    }

    private fun shortResponse(text: String) = text.trimEnd('。', '！', '!', '~', '～', '…', '.') in shortAnswer

    fun initial(state: InnerState, card: CustomCharacter?): InnerState =
        if (card != null && state.completedTurns == 0 && state.lastInteractionAt == 0L)
            state.copy(socialBattery = card.rhythm.socialBattery) else state

    /** Called by both chat paths after a successful exchange, never on a stream fragment. */
    fun remember(card: CustomCharacter, previous: InnerState, scene: InnerState, input: String,
                 reply: String, ms: Long): InnerState {
        val direct = directSpeech(input)
        val continuing = previous.lastInteractionAt > 0 && ms - previous.lastInteractionAt in 0 until RecentActivity.WINDOW_MS
        val remaining = when (request(direct)) {
            Request.LISTEN -> 3
            Request.OTHER -> if (continuing) (previous.listeningTurns - 1).coerceIn(0, 2) else 0
            else -> 0
        }
        val avoid = avoidNicknames(direct, previous, continuing)
        return PersonalProgress.record(card, scene.copy(listeningTurns = remaining, avoidNicknames = avoid), reply, ms)
    }

    private fun avoidNicknames(direct: String, state: InnerState, continuing: Boolean) =
        rejectName.containsMatchIn(direct) || (continuing && state.avoidNicknames && !allowName.matches(direct))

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
        val direct = directSpeech(input)
        val intent = request(direct)
        val short = continuing && shortResponse(input)
        val listeningNow = intent == Request.LISTEN ||
            (intent == Request.OTHER && continuing && state.listeningTurns > 0)
        val namedGoal = PersonalProgress.mentionsGoal(card, direct)
        val recentGoal = continuing && PersonalProgress.mentionsGoal(card, directSpeech(previousReply))
        // A short acknowledgement immediately after a recorded project is still part of
        // that thread, even when the caller has no previous reply text (e.g. rehearsal).
        val lastTurnReportedGoal = previousReply.isBlank() && state.project?.reportedAt?.let {
            it > 0 && it == state.lastInteractionAt
        } == true
        val inferredFollowUp = (recentGoal && (short || projectFollowUp.matches(direct.trimEnd('？', '?', '。', '！', '!')))) ||
            (short && lastTurnReportedGoal)
        val active = busy || (continuing && (state.currentActivity.isNotBlank() || state.effectiveSceneState().activity.isNotBlank()))
        val askCurrent = currentActivity.containsMatchIn(direct)
        val sceneRelevant = !listeningNow && intent in setOf(Request.OTHER, Request.PLANS, Request.VIEW, Request.RECONSIDER)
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
            Request.STOP -> append("对方想停下。简短收住，不追问、不转移到自己的心事，也不索取回复。用陈述收住。")
            Request.CORRECTION -> append(
                if (corrected.containsMatchIn(direct))
                    "对方在纠正理解。撤回自己的推断，按对方刚澄清的意思接话；不替对方补理由，也不把纠正当争吵。用陈述收住。"
                else "接受称呼上的调整，简短回应，不追问理由。用陈述收住。"
            )
            Request.HELP -> append("对方现在主动问办法。就眼前的难处说一个具体可行的选择，不替对方决定。用陈述收住。")
            Request.LISTEN -> append("给对方留出讲下去的空间，接住刚说的具体细节，不接管话题，不给方案或分析。不必每轮都说‘我在听’。用陈述收住。")
            Request.RECONSIDER -> append("先看上文自己究竟怎么选、为了什么。新情况影响了当时的理由才改口；理由仍在，也可以坚持。没表过态就从现在说起，不编造先前的立场。用陈述收住。")
            Request.VIEW -> {
                if (!p.customTraits[key.PREFERENCE].isNullOrBlank()) {
                    append("被问到自己的取舍。相关时说出自己会选什么、愿意为此放弃什么；不相干就别硬套偏好，也不把偏好当共同经历。")
                } else {
                    append(if (p.agreeableness >= .7f)
                        "先说自己的真实取舍，哪怕不同意也能温和说明，不把选择推回去。"
                    else "直接说自己的取舍和一个具体理由，无须迎合，也不要为反对而反对。")
                }
                append("用陈述收住。")
            }
            Request.PLANS -> {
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
            Request.DAILY_NEWS -> {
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
            Request.SWITCH -> append("跟着新话题走，不绕回刚才的事。")
            Request.GREETING -> append("只接眼前的问候，不凭空换话题，也不把角色卡的示例当作聊过的事。用陈述收住。")
            Request.OTHER -> {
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
        if (justAsked && intent !in setOf(Request.STOP, Request.CORRECTION, Request.LISTEN)) {
            append("刚问过，接住回答或允许跳过，不再追问。")
            if (!holdsQuestions(intent, continuing, short, listeningNow)) append("用陈述收住。")
        }
        }
        return Focus(text, keepScene = sceneRelevant && !justAsked,
            allowTone = intent == Request.OTHER && !listeningNow && !short && !namedGoal &&
                !inferredFollowUp && !oldAftertaste && !justAsked,
            holdQuestions = justAsked || holdsQuestions(intent, continuing, short, listeningNow))
    }

    /** Compatibility text view for callers that do not need the turn metadata. */
    fun guidance(card: CustomCharacter, now: LocalDateTime, state: InnerState, query: String, continuing: Boolean,
                 zone: ZoneId = ZoneId.systemDefault()): String =
        focus(card, now, state, query, continuing, zone).text

    private fun holdsQuestions(intent: Request, continuing: Boolean, short: Boolean, listeningNow: Boolean): Boolean =
        when (intent) {
            Request.STOP, Request.LISTEN, Request.HELP, Request.CORRECTION,
            Request.VIEW, Request.PLANS, Request.DAILY_NEWS, Request.RECONSIDER, Request.GREETING -> true
            Request.SWITCH -> false
            Request.OTHER -> continuing && (listeningNow || short)
        }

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
