package com.companion.cc.domain.character

import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.message.ParsedMessageContent
import com.companion.cc.domain.message.withCheckedStage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class ActivityConflict : Exception("回复与刚才的活动进度冲突，未保存这条回复。")

/** A disposable projection. No source text, name, room or location can cross conversations. */
class RecentActivity private constructor(
    val at: Long,
    val updatedAt: Long,
    private val phase: Phase,
    private val current: Set<Kind>,
    private val itinerary: Set<Kind>,
    private val party: Party?,
    private val departure: Boolean,
    private val snapshot: Boolean = false,
    private val outside: Boolean = false,
    private val correction: Boolean = false,
    private val phaseAt: Long = updatedAt,
    private val earlierMealAt: Long? = null,
    private val soloStep: Boolean = false,
    // The plan, a later observation and an explicit departure have independent clocks.
    private val departedAt: Long? = null,
    // A later meal update supersedes the status, not the lower bound on the remaining trip.
    private val mealWaitAt: Long? = if (phase == Phase.MEAL_QUEUE) phaseAt else null
) {
    // Null means the speaker did not say. An explicit party declaration replaces the old one.
    private data class Party(val together: Boolean, val at: Long)

    private enum class Kind(val label: String, val cue: Regex) {
        MEAL("吃饭", Regex("食堂|餐厅|吃(?:个|点)?(?:早|午|晚|夜)?饭|吃[早午晚]餐|吃夜宵|打饭|用餐|干饭|拿到饭|吃完|吃饱|吃好|用完餐")),
        CLASS("上课", Regex("上课|去教室|听课|下课")), STUDY("学习", Regex("自习|学习|复习|写作业|去图书馆")),
        WORK("工作", Regex("上班|工作|加班|去公司|下班")), MEETING("开会", Regex("开会|去会议室|散会")),
        EXERCISE("运动", Regex("跑步|健身|打球|锻炼|运动")), HOME("回家", Regex("回(?:到|了|去)?(?:家|宿舍)|到家")),
        SLEEP("睡觉", Regex("睡觉|午睡|睡了|睡醒")), COOK("做饭", Regex("做饭|做[早午晚]餐|下厨")),
        READ("看书", Regex("看书|读书|看小说")), WALK("散步", Regex("散步|遛弯|遛狗")),
        PHOTO("拍照", Regex("拍(?:照|摄|照片|视频|风景|花草|树叶|落叶|银杏|完|了?[一二两三几\\d]+张)|摄影|修图|选片"))
    }
    private enum class Phase(val label: String) {
        PLAN("准备"), TRAVEL("在路上，目的为"), ACTIVE("正在"), QUEUE("正在排队"), MEAL_QUEUE("排队等餐"), OTHER_QUEUE("为另一件事排队"), PHOTO_TAKEN("拍过一张照片"), ENDED("已结束")
    }

    private val isQueue get() = phase == Phase.QUEUE || phase == Phase.MEAL_QUEUE || phase == Phase.OTHER_QUEUE
    // Keep the original plan window, but don't count time before a known departure as travel.
    private val outingStart get() = departedAt ?: at
    private fun isFresh(now: Long) = departure && now - outingStart < 60_000L

    /** Inputs are current-speaker declarations in chronological order from the same visibility scope. */
    fun advance(next: RecentActivity): RecentActivity {
        if (next.updatedAt < updatedAt) return this
        if (next.updatedAt - at >= WINDOW_MS || incidentalPhoto) return next
        // Finishing dinner doesn't establish a return. An incidental picture can still
        // belong to that trip, but a new activity replaces the finished meal as usual.
        if (phase == Phase.ENDED && (mealWaitAt == null || !next.incidentalPhoto)) return next
        if (next.correction) {
            if (next.phase == Phase.PLAN && next.party != null && next.current == current)
                return RecentActivity(at, next.updatedAt, phase, current, itinerary, next.party, departure,
                    snapshot, outside, phaseAt = phaseAt, earlierMealAt = earlierMealAt, soloStep = soloStep,
                    departedAt = departedAt, mealWaitAt = mealWaitAt)
            // A location correction does not cancel dinner or silently replace the companion.
            if (next.phase == Phase.PLAN && next.current.isEmpty()) return RecentActivity(at, next.updatedAt,
                Phase.PLAN, current, itinerary, party, departure = true)
            return next
        }
        // Taking one picture is a moment within an outing, not a new destination.
        if (next.incidentalPhoto && (departure || phase == Phase.ACTIVE || isQueue || mealWaitAt != null)) return RecentActivity(at, next.updatedAt,
            phase, current, itinerary + Kind.PHOTO, party, departure, snapshot = true,
            outside = outside || next.outside, phaseAt = phaseAt, earlierMealAt = earlierMealAt, soloStep = soloStep,
            departedAt = departedAt, mealWaitAt = mealWaitAt)
        if (next.phase == Phase.OTHER_QUEUE || next.phase == Phase.QUEUE && Kind.MEAL !in current) {
            // Keep the meal as an earlier plan only. Its clock, companion and departure
            // constraints are not evidence about the new errand.
            val mealAt = earlierMealAt ?: at.takeIf { Kind.MEAL in itinerary } ?: return next
            return RecentActivity(next.at, next.updatedAt, next.phase, next.current, next.itinerary,
                next.party, departure = false, earlierMealAt = mealAt, soloStep = next.soloStep)
        }
        if (next.current.isNotEmpty() && next.current.none { it in itinerary }) return next
        val mealUpdate = Kind.MEAL in next.current && (next.phase == Phase.ACTIVE || next.phase == Phase.ENDED)
        return RecentActivity(at, next.updatedAt, next.phase, next.current.ifEmpty { current },
            itinerary + next.itinerary, next.party ?: party, departure, snapshot || next.snapshot, outside || next.outside,
            soloStep = next.soloStep, departedAt = departedAt ?: next.departedAt,
            mealWaitAt = next.mealWaitAt ?: if (mealUpdate) mealWaitAt else null)
    }

    internal val incidentalPhoto get() = phase == Phase.PHOTO_TAKEN

    fun guidance(now: Long): String {
        val elapsed = now - at
        if (elapsed !in 0 until WINDOW_MS) return ""
        if (incidentalPhoto) return "\n【近期提到的事】${elapsed / 1000} 秒前拍过照片。这是一次已发生的动作，不代表现在还在拍摄，也不能凭它确定当前安排。"
        return buildString {
            append("\n【你的实际进度】")
            if (isQueue) {
                if (phaseAt != at) append("${elapsed / 1000} 秒前开始这段安排。")
                append("${(now - phaseAt) / 1000} 秒前最后确认正在排队")
                when (phase) {
                    Phase.MEAL_QUEUE -> append("等餐。等了多久未知；吃完、返回等后续步骤只能从这次确认之后算起。")
                    Phase.OTHER_QUEUE -> append("办理另一件事。")
                    else -> append("。未说明排队目的。")
                }
                if (phase != Phase.MEAL_QUEUE && (Kind.MEAL in itinerary || earlierMealAt?.let { now - it in 0 until WINDOW_MS } == true))
                    append("先前提过用餐安排，但没有确认排队是为了用餐，也没有说明取消用餐。")
                append("这是当时的进度，不代表现在仍在排队或事情已经办完。")
            } else if (phase == Phase.TRAVEL && current.isEmpty()) {
                append("${elapsed / 1000} 秒前明确出发，未说明目的地。")
            } else append("${elapsed / 1000} 秒前开始这段安排。最近一次明确进度：${phase.label}${current.joinToString("和") { it.label }.ifBlank { "之前的活动" }}。")
            if (departedAt != null && departedAt != at) append("${(now - departedAt) / 1000} 秒前明确出发。")
            if (mealWaitAt != null && phase != Phase.MEAL_QUEUE) {
                append("${(now - mealWaitAt) / 1000} 秒前还在等餐，${(now - phaseAt) / 1000} 秒前更新了用餐进度。不要把等餐前的时间算进后续行程。")
            }
            if (snapshot && Kind.PHOTO !in current) append(when {
                phase == Phase.ENDED -> "已经拍过照片，不能凭照片推断已经返回。"
                outside -> "途中已经拍过照片，原安排并未因此结束。"
                else -> "已经拍过照片，但不能凭这一点推断已出门。"
            })
            if (departure && phase == Phase.PLAN) append(if (outside) "你已经在途中，不要从头再出发。" else "这只是先前的安排；既不要重报刚要出门，也不要编造已经取到餐。可以接着聊，无需报告位置。")
            val remaining = if (snapshot) itinerary - current - Kind.PHOTO else itinerary - current
            if (remaining.isNotEmpty()) append("同一安排还提到${remaining.joinToString("和") { it.label }}，不要当作已经完成。")
            if (soloStep) append("上次确认是独自排队，这只描述排队这一步。")
            if (party != null) when {
                !party.together -> append("${(now - party.at) / 1000} 秒前明确独行，不要沿用旧的同行安排。")
                soloStep -> append("原安排仍有同行者，不能把短暂分开当成取消同行。")
                phase == Phase.QUEUE && current.isNotEmpty() -> append("先前安排中有同行者，但未说明谁在一起排队。")
                else -> append("这段安排有同行者，后续承接同一位同行者，不替其发言。")
            }
            if (isFresh(now)) append("还不到一分钟，可以排队、刚到或刚开始；不能说已经完成整段安排、返回或改做别的事。")
            else append("按实际经过的时间承接，不自动推断完成或返回。")
            append("不要报秒数或提及信息来源。")
        }
    }

    companion object {
        const val WINDOW_MS = 30 * 60_000L
        private val clause = Regex("[，,。！!；;\\n]|(?<=[？?])")
        private val quoted = Regex("“[^”]*”|「[^」]*」|『[^』]*』|\"[^\"]*\"")
        private val notOwnStatus = Regex("[？?]|^(?:你|她|他|如果|假如|也许|大概|可能|或许|要不|有人说|听说)|(?:昨天|以前|上次我|明天|要不要|吗|嘛|吧$)")
        private val pronoun = Regex("^(?:我们俩?|我俩|我|咱们俩?|咱俩)")
        private val jointAction = Regex("^(?:正在|还在|在|准备|打算|正要|要)?(?:一起|一块)")
        private const val JUST_LEFT = "(?:刚刚?|刚才|才|现在刚)(?:出发|出门)"
        private val justLeft = Regex("^$JUST_LEFT(?:去|往|前往|[了啦]?$)")
        private val companion = Regex("^(?:和|跟|陪|同)[^，。！？；;]{1,12}?(?=一起|一块|还在|正在|已经|准备|打算|正要|$JUST_LEFT|去|走|拍|吃)")
        private val solo = Regex("^(?:一个人|独自|独个儿)")
        private val modifiers = Regex("^(?:一起|一块|也|这会儿|现在|正好|刚好|都|早就|就|先|已经|刚刚|刚才|刚|才)+")
        private val notYet = Regex("^(?:还没|没|不想|不去(?!了)|不会|别|先别|并未|还未|从未)")
        private val deferred = Regex("^(?:等|晚点|稍后|之后|以后|再|一会儿|将来|明天|约好)|(?:再(?:聊|给|发|说|回)|的话|以后|之前|后再|才能)")
        private val sequence = Regex("然后|接着|再去|顺路|顺便|之后|随后")
        private val plan = Regex("^(?:正准备|准备|打算|正要|马上要|计划|要(?!是)|快去|出发去|去)")
        private val travel = Regex("(?:路上|途中)|^(?:快到|正往|正去|正在去|走向|前往|赶往)")
        private val active = Regex("^(?:正在|还在|在|正|开始|到了?|走到|拿到|排队|拍了)")
        private val queuing = Regex("^(?:(?:仍然|依然|仍|还|正)?在)?(?:一起|一块)?(?:食堂|餐厅)?排(?:着)?队")
        // Classify the complement of 排队, not the previous plan or the venue. Only a
        // positive meal object confirms dining; never project arbitrary errands as raw text.
        private val mealObject = Regex("^(?:去|来|等着|准备)?(?:等|等候|打|点|取|领|拿|买|吃)(?:我的|我们(?:的)?|今天的)?(?:早|午|晚)?(?:饭|餐)(?:呢|了|啦|啊)?$")
        private val purposeAction = Regex("^(?:去|来|为了|准备)?(?:取|拿|领|买|交|办|换|送|寄|还|领取|办理|参加|提交).+")
        private fun queuePhase(words: String): Phase? {
            val prefix = queuing.find(words) ?: return null
            val purpose = words.substring(prefix.range.last + 1).trim()
            return when {
                mealObject.matches(purpose) -> Phase.MEAL_QUEUE
                purposeAction.containsMatchIn(purpose) -> Phase.OTHER_QUEUE
                else -> Phase.QUEUE
            }
        }
        private val quickPhoto = Regex("^(?:(?:在|从|隔着)?(?:窗边|窗前|窗台|阳台|路边|途中|窗户)|顺路|顺手|顺便|路上|随手)?拍(?:了|下了?|完)?[一二两三几\\d]+张")
        private val canceled = Regex("^(?:取消(?:了)?|不(?:再)?(?:去)?(?:食堂)?吃(?:饭|[早午晚]餐)了|不去(?:食堂)?了)")
        private val ended = Regex("^(?:吃完|吃好|吃饱|用完餐|拍完(?!了?[一二两三几\\d]+张)|修完|看完|写完|练完|跑完|做完|开完会|下课|下班|散会|睡醒|结束了|取消了|不去了|回[去来]了|回(?:到|了|去)?(?:宿舍|家|学校|公司)|到家了)")
        private val switchPeer = Regex("(?:换(?:成|了|个)(?:同行者|同伴|搭子)|换成.{1,8}(?:陪|一起|同行)|改(?:和|跟)|(?:跟|和|找)(?:别人|另一个人)|另一个人(?:陪|一起))")
        private val resetOrigin = Regex("(?:还没(?:有)?|尚未|根本没)(?:出门|出发|动身|离开)|(?:刚刚?|才|现在才)(?:开始)?(?:准备|打算|要)(?:[去走动]|出门|出发|动身)|还在(?:家里|宿舍)(?:没走|没出发)")
        private val correctionCue = Regex("^(?:我(?:们|俩)?)?(?:其实|纠正一下|更正一下|说错了|改主意了|改变主意了|计划有变|临时有事|临时决定|改成|决定不)")
        private val acquiredMeal = Regex("(?:已经|刚|才)?(?:拿到|取到|领到|打好)(?:了)?(?:早|午|晚)?(?:饭|餐)")
        private val roadside = Regex("路边|街边|途中|半路|路旁|路上")
        private val oldOrIndoor = Regex("旧照|老照|转发|翻出|相册里|前天|之前拍|上次拍|窗边|窗台|窗前|窗外|隔着窗|阳台")
        private val indoors = Regex("^(?:宿舍|寝室|家|卧室|家里)$")
        private val editing = Regex("^(?:正在|在|开始)?(?:修图|选片)")
        private val finishedOuting = Regex("^(?:饭吃完|吃完|吃饱|用完餐|拍完(?!了?[一二两三几\\d]+张))")
        private val arrival = Regex("回(?:到|了|去)?(?:宿舍|寝室|家)|回去[了啦]|到家")
        private val arrivalThenEdit = Regex("回(?:到|了|去)?(?:宿舍|寝室|家)(?:后|来|开始)?(?:修图|选片)")
        private const val SINCE_DEPARTURE = "(?:从|自从|距离?)(?:我们|我)?(?:刚才|这次)?(?:出发|出门)(?:到现在|至今|以来|算起)?"
        private const val SINCE_ARRIVAL = "(?:自?从)?(?:我们|我)?这次(?:到达?|到了|来到)(?:食堂|餐厅)(?:以后|后|以来)"
        private const val MEAL_WAIT = "(?:我们|我)?(?:都?已经|已|都)?(?:在(?:这里|这儿|现场|食堂|餐厅))?(?:排着?队(?:等[餐饭])?|等[餐饭]?)了?"
        private const val MINUTES = "(\\d{1,4}|[一二两三四五六七八九]|[一二三四五六七八九]?十[一二三四五六七八九]?)\\s*分钟"
        private const val HOURS = "(?:[一二两三四五六七八九十几好]+|\\d+)(?:个)?(?:小时|钟头|天)"
        // A bare jump of hours cannot fit inside the 30-minute window. The time spent
        // on another task, or waiting before the first observation, is not such a jump.
        private val elapsedHours = Regex("(?:一转眼|转眼间?|不知不觉|时间|到现在)?" +
            "(?:(?:(?:都?已经|已|都)?(?:过去了?|过了)|已经|都)(?:足足|整整|大约|快)?$HOURS|$HOURS(?:已经|都|就)?过去了?)[了啦呢]?[.]?")
        private val walkingHours = Regex("(?:我们|我)?(?:都?已经|已|都)?走了(?:足足|整整|大约|快)?$HOURS[了啦呢]?[.]?")
        private val afterPhoto = Regex("^(?:我们|我)?拍完(?:照片|照)?(?:后|到现在)?")
        private val departureOrigin = Regex("^$SINCE_DEPARTURE")
        private val originPause = Regex("($SINCE_DEPARTURE|$SINCE_ARRIVAL(?=[，,]\\s*$MEAL_WAIT))[，,]\\s*")
        private val elapsedMinutes = Regex("(?:都?已经|已|都)?(?:过去了?|过了|走了|有)?\\s*$MINUTES[了啦呢]?[.]?")
        private val onSiteWait = Regex("$SINCE_ARRIVAL$MEAL_WAIT\\s*(?:$HOURS|$MINUTES)[了啦呢]?[.]?")

        private fun impossibleElapsed(raw: String, activity: RecentActivity, now: Long): Boolean {
            if (elapsedHours.matches(raw)) return true
            if (Kind.PHOTO in activity.itinerary) {
                val end = afterPhoto.find(raw)
                if (end != null && elapsedHours.matches(raw.substring(end.range.last + 1))) return true
            }
            val departedAt = activity.departedAt ?: return false
            val origin = departureOrigin.find(raw)
            val number = if (origin != null) {
                val span = raw.substring(origin.range.last + 1).trimStart()
                if (elapsedHours.matches(span) || walkingHours.matches(span)) return true
                elapsedMinutes.matchEntire(span)?.groupValues?.get(1) ?: return false
            } else {
                if (walkingHours.matches(raw)) return true
                // Only a wait explicitly after this arrival is bounded by the trip. We don't
                // know when the speaker joined a queue, online or otherwise.
                if (Kind.MEAL !in activity.itinerary) return false
                val wait = onSiteWait.matchEntire(raw) ?: return false
                wait.groups[1]?.value ?: return true // Hours exceed the entire activity window.
            }
            fun digit(c: Char) = if (c == '两') 2 else "零一二三四五六七八九".indexOf(c)
            val minutes = number.toIntOrNull() ?: when {
                '十' !in number -> digit(number.first())
                else -> (if (number.first() == '十') 1 else digit(number.first())) * 10 +
                    (if (number.last() == '十') 0 else digit(number.last()))
            }
            // Allow colloquial rounding and a small gap between setting off and posting.
            return minutes * 60_000L > now - departedAt + 2 * 60_000L
        }
        private fun kinds(words: String) = Kind.entries.filterTo(linkedSetOf()) { it.cue.containsMatchIn(words) }
        private fun predicate(raw: String) = companion.replaceFirst(pronoun.replaceFirst(raw, ""), "")
        private fun words(raw: String) = modifiers.replaceFirst(predicate(raw), "")
        // A plural owner (我们学校) and a modifier inside an object (大家一起发的照片)
        // are not the subject of the outing. Require a predicate after the subject.
        private fun startsActivity(w: String) = active.containsMatchIn(w) || queuing.containsMatchIn(w) ||
            plan.containsMatchIn(w) || travel.find(w)?.range?.first == 0 || Kind.entries.any {
                val cue = it.cue.find(w)
                cue != null && cue.range.first == 0 && cue.value != "食堂" && cue.value != "餐厅"
            }

        private fun hasCompany(statement: String, predicate: String): Boolean {
            val speaker = pronoun.find(statement)?.value.orEmpty()
            val rest = statement.drop(speaker.length)
            return (speaker.length > 1 || companion.containsMatchIn(rest) || jointAction.containsMatchIn(rest)) && startsActivity(predicate)
        }

        private fun clauses(text: String) = quoted.replace(text, "").splitToSequence(clause).map { it.trim() }
            .filter { it.isNotEmpty() && !notOwnStatus.containsMatchIn(it) && !remembered.containsMatchIn(it) }

        // Preserve the original leading evidence range. A second window observes the end;
        // touching/overlapping windows are one contiguous message, never two fragments.
        private const val EDGE_CHARS = 600
        private const val OPEN = "“「『\"[（("
        private const val CLOSE = "”」』\"]）)"

        // Scan from a known outer edge. A full stop inside a quote, tag or parenthesis
        // cannot turn the cut end of that construct into a standalone declaration.
        private fun completeEdge(sample: String, tail: Boolean): String {
            val open = if (tail) CLOSE else OPEN
            val close = if (tail) OPEN else CLOSE
            val stack = StringBuilder()
            var boundary = if (tail) sample.length else 0
            for (i in if (tail) sample.lastIndex downTo 0 else sample.indices) {
                val c = sample[i]
                val expected = stack.lastOrNull()
                if (c == expected) {
                    stack.setLength(stack.length - 1)
                    // A complete, explicitly labelled trailing field needs no preceding full stop.
                    if (stack.isEmpty()) {
                        if (tail && c == '[' && MessageContentParser.startsStage(sample, i)) boundary = i
                        if (!tail && c == ']' && MessageContentParser.startsStage(sample, sample.lastIndexOf('[', i))) boundary = i + 1
                    }
                    continue
                }
                if (expected != null && expected in "“”「」『』\"") continue
                val pos = open.indexOf(c)
                when {
                    pos >= 0 -> stack.append(close[pos])
                    c in close -> if (tail) return "" else break
                    stack.isEmpty() && c in "。！？?!；;\n" -> boundary = i + 1
                }
            }
            return if (tail) sample.substring(boundary) else sample.substring(0, boundary)
        }

        // Remove quoted examples before the stage parser can promote a quoted tag to an action.
        private val quotedEvidence = Regex("“[^”]*(?:”|$)|「[^」]*(?:」|$)|『[^』]*(?:』|$)|\"[^\"]*(?:\"|$)")
        private fun evidence(text: String) = MessageContentParser.parse(quotedEvidence.replace(text, " "))

        fun fromReply(text: String, at: Long): RecentActivity? {
            if (text.length <= 2 * EDGE_CHARS) return fromParts(evidence(text), at)
            val head = completeEdge(text.take(EDGE_CHARS), tail = false)
            val tail = completeEdge(MessageContentParser.beforeIncompleteStage(text.takeLast(EDGE_CHARS)), tail = true)
            return fromEvidence(at, evidence(head), evidence(tail))
        }

        internal fun fromParts(parsed: ParsedMessageContent, at: Long): RecentActivity? = fromEvidence(at, parsed)

        private fun fromEvidence(at: Long, vararg parts: ParsedMessageContent): RecentActivity? {
            var result: RecentActivity? = null
            for (index in 0..2) for (part in parts) {
                val source = when (index) { 0 -> part.dialogue; 1 -> part.action; else -> part.scene?.activity }
                if (source.isNullOrBlank()) continue
                // A stage direction can supply missing evidence, not reverse a spoken correction or queue.
                if (index > 0 && result?.let { it.party?.together == false || it.isQueue } == true) return result
                var explicitCorrection = false
                var canContinue = parts.size == 1
                for (raw in clauses(source)) {
                    val cue = correctionCue.find(raw)
                    if (cue != null) explicitCorrection = true
                    val statement = if (cue == null) raw else raw.drop(cue.value.length)
                    val action = predicate(statement)
                    val declaration = modifiers.replaceFirst(action, "")
                    val alone = solo.find(declaration)
                    val w = if (alone == null) declaration else declaration.substring(alone.range.last + 1)
                    if (explicitCorrection && resetOrigin.containsMatchIn(raw) && result == null) {
                        result = RecentActivity(at, at, Phase.PLAN, emptySet(), emptySet(), null, true, correction = true)
                    }
                    val prior = result
                    if (notYet.containsMatchIn(w) && !canceled.containsMatchIn(w)) continue
                    if (canContinue && prior != null && prior.phase == Phase.PLAN && sequence.find(w)?.range?.first == 0 && !quickPhoto.containsMatchIn(w)) {
                        result = RecentActivity(at, at, prior.phase, prior.current, prior.itinerary + kinds(w), prior.party, prior.departure, prior.snapshot, prior.outside, prior.correction, departedAt = prior.departedAt)
                        continue
                    }
                    if (deferred.containsMatchIn(w) && !plan.containsMatchIn(w)) continue
                    val first = if (quickPhoto.containsMatchIn(w)) w else sequence.split(w, limit = 2).first()
                    val queue = queuePhase(first)
                    val started = justLeft.containsMatchIn(action) && !deferred.containsMatchIn(w)
                    val phase = queue ?: when {
                        started -> Phase.TRAVEL
                        quickPhoto.containsMatchIn(first) -> Phase.PHOTO_TAKEN
                        travel.containsMatchIn(first) -> Phase.TRAVEL
                        plan.containsMatchIn(first) -> Phase.PLAN
                        ended.containsMatchIn(first) || canceled.containsMatchIn(first) -> Phase.ENDED
                        active.containsMatchIn(first) || alone != null && Kind.entries.any { it.cue.find(first)?.range?.first == 0 } ||
                            index == 2 || first.endsWith("呢") -> Phase.ACTIVE
                        else -> continue
                    }
                    val current = when (queue) {
                        Phase.MEAL_QUEUE -> setOf(Kind.MEAL)
                        null -> kinds(first)
                        else -> emptySet()
                    }
                    if (current.isEmpty() && !started && queue == null && phase != Phase.ENDED && phase != Phase.PHOTO_TAKEN) continue
                    val party = when {
                        alone != null && phase != Phase.PHOTO_TAKEN && queue == null && phase != Phase.ENDED -> Party(false, at)
                        alone == null && hasCompany(statement, first) -> Party(true, at)
                        else -> null
                    }
                    val next = RecentActivity(at, at, phase, current, if (queue == null) kinds(w) else current, party, phase == Phase.TRAVEL || phase == Phase.PLAN,
                        snapshot = quickPhoto.containsMatchIn(first),
                        outside = phase == Phase.TRAVEL || quickPhoto.containsMatchIn(first) && roadside.containsMatchIn(first) && !oldOrIndoor.containsMatchIn(source),
                        correction = explicitCorrection || canceled.containsMatchIn(first), soloStep = alone != null && queue != null,
                        departedAt = if (started) at else null)
                    result = result?.advance(next) ?: next
                    canContinue = true
                }
            }
            return result
        }

        private val remembered = Regex("^(?:我)?(?:回忆|想起|记得|记起|回想)")
        private val stageParty = Regex("^(?:(?:正在|正|在)?(?:和|与|跟|同)[^，。！？；;]{1,12}?(?:一起|一块|(?=吃))|我们(?:一起|一块))")
        private fun presentWords(raw: String): String? {
            val clean = quoted.replace(raw.trim(), "")
            if (clean.isBlank() || notOwnStatus.containsMatchIn(clean) || remembered.containsMatchIn(clean)) return null
            val w = words(clean)
            return w.takeUnless { deferred.containsMatchIn(it) || plan.containsMatchIn(it) || notYet.containsMatchIn(it) }
        }

        // Split only outside quotations. Preserve the wording of accepted clauses, including quoted commas.
        private val stageClauses = Regex("(?:“[^”]*”|「[^」]*」|\"[^\"]*\"|[^，,。！!；;\\n])+|[，,。！!；;\\n]+")
        private fun checkedStage(parsed: ParsedMessageContent, now: Long): ParsedMessageContent {
            val scene = parsed.scene
            if (parsed.action == null && scene == null) return parsed
            val actionParts = parsed.action?.let { stageClauses.findAll(it).map { m -> m.value }.toList() }.orEmpty()
            val stage = actionParts + listOfNotNull(scene?.location, scene?.room, scene?.activity, scene?.posture, scene?.heldItem, scene?.clothing)
            val speech = fromParts(ParsedMessageContent(parsed.dialogue, null), now)
            val stageOnly = speech == null
            val anchor = speech ?: stage.asSequence().mapNotNull { fromReply(it, now) }
                .firstOrNull { it.party?.together == false || it.isQueue } ?: return parsed
            val solo = anchor.party?.together == false
            if (!solo && !anchor.isQueue) return parsed
            fun sharesOuting(raw: String): Boolean {
                if (!solo || presentWords(raw) == null) return false
                val unquoted = quoted.replace(raw.trim(), "")
                val subject = modifiers.replaceFirst(if (unquoted.startsWith("我们")) unquoted else unquoted.removePrefix("我"), "")
                val peer = stageParty.find(subject) ?: return false
                if (peer.value.any { it == '没' || it == '不' }) return false
                val predicate = subject.substring(peer.range.last + 1).removePrefix("正在")
                return anchor.current.any { it.cue.find(predicate)?.range?.first == 0 }
            }
            fun home(raw: String) = presentWords(raw)?.let { indoors.matches(it) || arrival.find(it)?.range?.first == 0 } == true
            fun edit(raw: String) = presentWords(raw)?.let { editing.containsMatchIn(it) || arrivalThenEdit.find(it)?.range?.first == 0 } == true
            val returnedToEdit = anchor.isQueue && stage.any(::home) && stage.any(::edit)
            if (!returnedToEdit && stage.none(::sharesOuting)) return parsed
            fun conflicts(part: String): Boolean {
                if (sharesOuting(part) || returnedToEdit && (home(part) || edit(part))) return true
                if (!stageOnly) return false
                // Without spoken evidence, neither of two incompatible stage claims outranks the other.
                val declaration = fromReply(part, now) ?: return false
                return solo && declaration.party?.together == false || returnedToEdit && declaration.isQueue
            }
            val safeAction = if (actionParts.none(::conflicts)) parsed.action else buildString {
                var separator = ""
                for (part in actionParts) when {
                    part.first() in "，,。！!；;\n" -> if (isNotEmpty()) separator = part
                    !conflicts(part) -> { append(separator); append(part); separator = "" }
                }
            }.ifBlank { null }
            fun safe(value: String) = if (conflicts(value)) "" else value
            val safeScene = scene?.copy(location = safe(scene.location), room = safe(scene.room), activity = safe(scene.activity),
                posture = safe(scene.posture), heldItem = safe(scene.heldItem), clothing = safe(scene.clothing))?.takeUnless { it.isEmpty() }
            return parsed.copy(action = safeAction, scene = safeScene)
        }

        /** Protected replies are validated before the first emission. No retry, rewrite or second request. */
        fun checkedReply(activity: RecentActivity?, now: Long, source: Flow<String>, publicTurn: Boolean = false): Flow<String> {
            if (activity == null || activity.incidentalPhoto || now - activity.at !in 0 until WINDOW_MS)
                return source.withCheckedStage({ checkedStage(it, now) }, { throw ActivityConflict() })
            val fresh = activity.isFresh(now)
            return flow {
                val buffer = StringBuilder()
                source.collect { buffer.append(it) }
                val text = MessageContentParser.beforeIncompleteStage(buffer.toString())
                if (text.isBlank()) return@flow
                val parsed = MessageContentParser.parseComplete(text)
                if (checkedStage(parsed, now) != parsed) throw ActivityConflict()
                val scene = parsed.scene
                var conflict = false
                var finished = false
                var returned = scene != null && (indoors.matches(scene.location) || indoors.matches(scene.room))
                var edits = false
                for (sourceText in listOf(parsed.dialogue, parsed.action.orEmpty(), scene?.activity.orEmpty())) {
                    var corrected = false
                    val statements = if (('，' in sourceText || ',' in sourceText) &&
                        ("出发" in sourceText || "出门" in sourceText || "这次" in sourceText))
                        originPause.replace(sourceText, "$1") else sourceText
                    for (raw in clauses(statements)) {
                        val cue = correctionCue.find(raw)
                        if (cue != null) corrected = true
                        val w = words(if (cue == null) raw else raw.drop(cue.value.length))
                        if (impossibleElapsed(raw, activity, now)) conflict = true
                        if (activity.departure && !corrected && !deferred.containsMatchIn(raw) && resetOrigin.containsMatchIn(raw)) conflict = true
                        if (deferred.containsMatchIn(w) || plan.containsMatchIn(w) || notYet.containsMatchIn(w) || canceled.containsMatchIn(w)) continue
                        if (publicTurn && activity.phase == Phase.PLAN && !activity.outside && !corrected && fresh && acquiredMeal.containsMatchIn(w)) conflict = true
                        // words() strips a leading companion, including an explicit replacement.
                        if (activity.party?.together == true && (switchPeer.containsMatchIn(w) ||
                            switchPeer.find(pronoun.replaceFirst(raw, ""))?.range?.first == 0 && startsActivity(w))) conflict = true
                        if (fresh && (ended.containsMatchIn(w) || editing.containsMatchIn(w))) conflict = true
                        finished = finished || finishedOuting.containsMatchIn(w)
                        returned = returned || arrival.containsMatchIn(w)
                        edits = edits || editing.containsMatchIn(w) || arrivalThenEdit.containsMatchIn(w)
                    }
                }
                // Count a meal already finished in a previous turn on the same trip. Time
                // before the last confirmed wait cannot pay for any of the subsequent legs.
                val wait = activity.mealWaitAt
                if (wait != null && activity.phase == Phase.ENDED && returned) finished = true
                if ((activity.departure || wait != null) && (returned && (finished || edits) || finished && edits)) {
                    val start = wait ?: activity.outingStart
                    val minimum = (if (wait != null || activity.phase == Phase.ACTIVE || activity.isQueue) 0L else 45_000L) +
                        (if (finished) 60_000L else 0L) + (if (returned) 60_000L else 0L) + (if (edits) 30_000L else 0L)
                    if (now - start < minimum) conflict = true
                }
                val jumped = fresh && (scene != null && (indoors.matches(scene.location) || indoors.matches(scene.room)) ||
                    activity.itinerary.isNotEmpty() && fromReply(text, now)?.let { it.phase == Phase.ACTIVE && !it.correction && !it.incidentalPhoto && it.current.none(activity.itinerary::contains) } == true)
                if (conflict || jumped) throw ActivityConflict()
                emit(text)
            }
        }
    }
}
