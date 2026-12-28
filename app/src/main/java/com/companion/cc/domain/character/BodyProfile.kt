package com.companion.cc.domain.character

import com.companion.cc.domain.message.MessageContentParser
import java.time.Instant
import java.time.ZoneId

/** Rules belong to a card. No display name, chat text, or saved state is an identity. */
internal data class BodyNeed(val label: String, val hours: Double, val completion: String? = null)

internal class BodyProfile(
    val rhythm: CompanionRhythm,
    val needs: List<BodyNeed>,
    val excluded: Set<String>,
    val notes: List<String>,
    val human: Boolean = false
) {
    companion object {
        val food = BodyNeed("饥饱", 5.0)
        val water = BodyNeed("口渴", 3.0)
        val rest = BodyNeed("疲劳与休息", 12.0)
        val charge = BodyNeed("储能", 12.0)
        val standard = listOf(food, water, rest, charge)
        private val periodic = Regex("^(?:我)?(?:需要)?每(?:隔)?([0-9]+(?:\\.[0-9]+)?)小时(?:需要|必须)?([^，。；！？|｜]{2,24})[。]?$")
        // A card may state the species as a label ("物种：人类") or inside a sentence
        // ("设定为普通人类"). Requiring the whole line to be exactly "人类" silently dropped every
        // other phrasing, and the character then never became hungry.
        private val humanSpecies = Regex(
            "(?m)^(?:.{0,12}[：:])?\\s*(?:.{0,10}?(?:是|为|身为))?\\s*(?:一个|一名|一位)?\\s*(?:普通|寻常|正常)?人类\\s*[。.!！]?$"
        )
        private val otherOrHypothetical = Regex("他人|他是|她是|朋友|室友|同伴|我的家人|(?:不是|并非|不再是|非)(?:一个|一名|一位)?(?:普通|寻常|正常)?人类|如果|假如|举例|示例|[？?]")
        private val energyAction = Regex("(?:吸收|汲取|补充)(?:月光|阳光|星光|能量|魔力)|充电|充能")
        private val medical = Regex("药|病|诊|疗|针|注射|经期|月经|排卵|血糖|激素|胰岛素|剂量")
        private val authoredNeed = Regex("^生理需求[：:]\\s*([^|｜]{1,32})[|｜]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*[|｜]\\s*(.{1,48})$")
        private val relevant = Regex("生理|体质|体能|物种|种族|人类|机器人|身体|怕冷|怕热|畏寒|过敏|限制|禁忌|需要|作息|夜行|食|餐|口渴|补水|饮水|喝水|睡|醒|休息|疲劳|充能|充电|能量|周期|换羽|蜕皮|怕光|光敏|嗅觉|听觉|视力|耐力|敏感|忌口|不适应")
        private val noFood = Regex("(?:不(?:用|必|需要|能|会)|无需|无须|无法)(?:正常)?(?:进食|吃饭|用餐|吃东西)|不进食|不吃饭")
        private val noWater = Regex("(?:不(?:用|必|需要|能|会)|无需|无须|无法)(?:饮水|喝水|补水)|不喝水")
        private val noRest = Regex("(?:不(?:用|必|需要|能|会)|无需|无须|无法)(?:睡眠|睡觉|休息)|不知疲倦")
        private val noCharge = Regex("(?:不(?:用|必|需要|能)|无需|无须|无法)(?:充电|充能)")

        fun from(rhythm: CompanionRhythm, facts: List<String>, declared: List<String> = emptyList(),
            references: List<String> = emptyList()): BodyProfile {
            val lines = facts.flatMap { it.lineSequence().map(String::trim).filter(String::isNotEmpty).toList() }.distinct()
            val declarations = lines.mapNotNull { line -> periodic.matchEntire(line)?.destructured?.let { (hours, action) ->
                val interval = hours.toDoubleOrNull() ?: return@let null
                val task = action.replace("一次", "").trim()
                if (!energyAction.matches(task) || interval !in 0.25..168.0) null else BodyNeed(task, interval, "${task}了")
            } ?: authoredNeed.matchEntire(line)?.destructured?.let { (name, hours, verb) ->
                val interval = hours.toDoubleOrNull() ?: return@let null
                if (medical.containsMatchIn(line) || interval !in 0.25..168.0 || !BodyEvidence.completedWording(verb.trim())) null
                else BodyNeed(name.trim(), interval, verb.trim())
            } }
            // Never infer anatomy from an occupation, a name, an example dialogue or an omitted field.
            val text = lines.flatMap { it.split('。', '；', '，', ';', ',') }.filterNot { fragment ->
                otherOrHypothetical.containsMatchIn(fragment)
            }.joinToString("\n")
            val human = humanSpecies.containsMatchIn(text)
            val excluded = buildSet {
                if (noFood.containsMatchIn(text) || "不吃不喝" in text) add(food.label)
                if (noWater.containsMatchIn(text) || "不吃不喝" in text) add(water.label)
                if (noRest.containsMatchIn(text)) add(rest.label)
                if (noCharge.containsMatchIn(text)) add(charge.label)
            }
            val needs = buildList {
                addAll(standard.filter { it.label in declared })
                if (human || Regex("需要进食|需要吃饭|每日三餐|一日三餐|容易饿").containsMatchIn(text)) add(food)
                if (human || Regex("需要(?:饮水|喝水|补水)|容易口渴").containsMatchIn(text)) add(water)
                if (human || Regex("需要(?:睡眠|睡觉|休息)|容易疲劳|易疲劳|夜行性").containsMatchIn(text)) add(rest)
                if (Regex("(?:需要|依靠|靠|定期|必须)(?:定期)?(?:充电|充能)|电量不足").containsMatchIn(text)) add(charge)
                addAll(declarations)
            }.associateBy { it.label }.values.filterNot { it.label in excluded }
            return BodyProfile(rhythm, needs, excluded, (lines.filter { relevant.containsMatchIn(it) || periodic.matches(it) } + references).distinct(), human)
        }
    }
}

/** Only event timestamps leave the reader. Replaying the same persisted row is idempotent. */
internal class BodyEvidence(private val profile: BodyProfile) {
    private val last = mutableMapOf<String, Long>()
    // Excluded needs can never produce evidence, so a card that says "无需进食" stays hungry-free
    // even when the reply narrates eating. Undeclared-but-allowed needs may still appear once the
    // character actually completes the action — that is evidence, not inference.
    private val candidates = (profile.needs + BodyProfile.standard).distinctBy { it.label }.filterNot { it.label in profile.excluded }
    // Keep the completion beyond its due time; a week-long need must not turn unknown just as it comes due.
    val windowMs = (maxOf(24.0, 2 * (candidates.maxOfOrNull { it.hours } ?: 0.0)) * HOUR).toLong()
    private var exertionAt: Long? = null

    fun groupLine(text: String, at: Long) {
        // Discard quoted roleplay tags before the stage parser can promote them into physical acts.
        val parsed = MessageContentParser.parse(quoted.replace(text, "〈引用〉"))
        ownReply(parsed.dialogue, parsed.action, at)
    }

    fun ownReply(dialogue: String, action: String?, at: Long) {
        fun read(text: String) {
            for (sentence in quoted.replace(text, "〈引用〉").splitToSequence(sentenceEnd)) {
                if (uncertain.containsMatchIn(sentence)) continue
                var ownSubject = false
                for ((index, part) in sentence.splitToSequence('，', ',', '、').withIndex()) {
                    val trimmed = part.trim()
                    val continuation = ownSubject || trimmed.startsWith("我")
                    ownSubject = false
                    if (index > 0 && !continuation || otherSubject.containsMatchIn(trimmed)) continue
                    val clause = trimmed.replaceFirst(prefix, "").removeSuffix("啦").removeSuffix("呢")
                    if (!perfect.containsMatchIn(clause) && !recent.containsMatchIn(trimmed)) continue
                    if (exercise.matches(clause)) exertionAt = maxOf(exertionAt ?: at, at)
                    for (need in candidates) {
                        val matches = need.completion?.let { clause == it } ?: verbs[need.label]?.matches(clause) ?: false
                        if (matches) {
                            ownSubject = true
                            if (at > (last[need.label] ?: Long.MIN_VALUE)) last[need.label] = at
                        }
                    }
                }
            }
        }
        read(dialogue)
        if (action != null && !uncertain.containsMatchIn(quoted.replace(dialogue, "〈引用〉"))) read(action)
    }

    fun snapshot(now: Long, zone: ZoneId): BodySnapshot = BodySignals.project(profile, last, exertionAt, now, zone)

    fun guidance(now: Long, zone: ZoneId): String {
        val time = Instant.ofEpochMilli(now).atZone(zone)
        val hour = time.hour + time.minute / 60f
        val awake = (hour - profile.rhythm.wakeHour + 24f) % 24f
        val quiet = profile.rhythm.isRestingAt(hour)
        val current = candidates.mapNotNull { need ->
            val duration = if (need == BodyProfile.rest) need.hours * (0.75 + 0.5 * profile.rhythm.recoverySpeed.coerceIn(0f, 1f)) else need.hours
            val elapsed = last[need.label]?.let { (now - it) / HOUR.toDouble() }?.takeIf { it >= 0 && it < duration }
            // An undeclared need without evidence would be an invention, so it stays silent.
            if (elapsed == null && need !in profile.needs) return@mapNotNull null
            val cue = when {
                exertionAt?.let { now - it in 0 until HOUR && it > (last[need.label] ?: Long.MIN_VALUE) } == true && need == BodyProfile.rest -> "活动过后想歇一歇"
                exertionAt?.let { now - it in 0 until HOUR && it > (last[need.label] ?: Long.MIN_VALUE) } == true && need == BodyProfile.water -> "活动过后想补点水"
                elapsed != null && elapsed < duration / 3 -> when (need) {
                    BodyProfile.food -> "还有饱意"; BodyProfile.water -> "不太渴"; BodyProfile.rest -> "歇过后轻松一些"
                    BodyProfile.charge -> "能量刚补过"; else -> "近期已完成一次"
                }
                elapsed != null -> "上次补充的影响渐弱"
                need == BodyProfile.food -> if (!quiet && awake >= 3) "可能有些饿意" else "食欲不突出"
                need == BodyProfile.water -> if (!quiet && awake >= 2) "可能想喝点水" else "渴意不突出"
                need == BodyProfile.rest -> if (quiet || awake >= 11) "更想歇一歇" else "按自己的节奏活动"
                else -> "无近期补充依据，余量不明"
            }
            "${need.label}：$cue"
        }
        return buildString {
            append("【本人日常体感】")
            if (profile.notes.isNotEmpty()) append("\n角色卡原设定（长期特征、往事或限制，不是刚发生的事）：").append(profile.notes.joinToString("；"))
            if (current.isNotEmpty()) append("\n此刻倾向：").append(current.joinToString("；"))
            append("\n此刻怎么接话：").append(snapshot(now, zone).decision)
            append("\n只在话题相关时自然体现，不报数值或来源。以设定为准；未说明的物种、需求、病史和周期都不推断，不作诊断。作息、邀约或计划不证明已经做过。")
        }
    }

    companion object {
        private const val HOUR = 3_600_000L
        private val sentenceEnd = Regex("[。！!；;\\n]+|(?<=[？?])")
        private val quoted = Regex("“[^”]*(?:”|$)|「[^」]*(?:」|$)|『[^』]*(?:』|$)|\"[^\"]*(?:\"|$)|‘[^’]*(?:’|$)")
        private val uncertain = Regex("[？?]|吗|么|要不要|要不|如果|假如|假设|打算|准备|计划|等会|一会儿再|待会|明天|昨天|上次|以前|要是|假装|想象|比如|举例|要说|听说|他说|她说|你说|还没|没有|并没|不是|别当|〈引用〉|(?:吧|的话)\\s*$")
        internal fun completedWording(text: String) = !uncertain.containsMatchIn(text) &&
            !Regex("[，,。；;！!]|^(?:想|要|等|不|没|会|应该|可能|你|他|她)").containsMatchIn(text) && Regex("了|完毕|完成|完$|过$").containsMatchIn(text)
        private val prefix = Regex("^(?:我(?:自己)?|已经|刚刚|刚才|刚|才|也|又|随后|然后)+")
        private val otherSubject = Regex("^(?:你|他|她|朋友|同伴|别人|大家|我们)|(?:告诉我|跟我说|说过|问我|提到|回忆|想起|我想|我希望|我准备|我打算)")
        private val perfect = Regex("了|过|完毕|完成")
        private val recent = Regex("^(?:我(?:自己)?)?(?:已经|刚刚|刚才|刚|才)")
        private val exercise = Regex("跑完(?:了)?(?:步|[一二三四五六七八九十0-9]+公里)|跑了[一二三四五六七八九十0-9]+公里|锻炼完了|运动完了")
        private val verbs = mapOf(
            BodyProfile.food.label to Regex("吃(?:完|饱|好)(?:了)?(?:早饭|午饭|晚饭|饭|早餐|午餐|晚餐)?(?:了)?|吃(?:了|过)(?:早饭|午饭|晚饭|饭|早餐|午餐|晚餐)(?:了)?|用完(?:了)?餐"),
            BodyProfile.water.label to Regex("喝(?:了|过|完了?)(?:一?[杯口瓶]|几口|两口|点)?(?:水|温水|茶|牛奶)(?:了)?|喝(?:水|茶)了"),
            BodyProfile.rest.label to Regex("休息(?:了|过)(?:一会儿?|片刻)?|休息好了|歇(?:了|过)(?:一会儿?|片刻)|睡(?:了(?:一觉|一会儿?)|醒了|好了)|醒来(?:了)?"),
            BodyProfile.charge.label to Regex("充(?:满|好)(?:了)?(?:电|能量)?(?:了)?|充(?:电|能)(?:完成|完毕|了)|补充完(?:了)?能量")
        )
    }
}
