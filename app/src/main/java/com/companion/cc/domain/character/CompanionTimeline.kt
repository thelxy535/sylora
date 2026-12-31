package com.companion.cc.domain.character

import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.world.Neighborhood
import com.companion.cc.domain.world.NeighborhoodAlmanac
import com.companion.cc.domain.world.NeighborhoodRoutes
import java.time.LocalDateTime

/** Character-only projection. No user text, room details or memory content belongs in this card. */
data class CompanionLifeSummary(
    val activity: String,
    val event: String,
    val interest: String,
    val shortPlan: String,
    val longGoal: String,
    val mood: String,
    val relationshipStage: String,
    val resting: Boolean,
    val personalPace: String = "",
    val recollection: String = ""
) {
    internal fun guidance(continuing: Boolean): String = buildString {
        append("仅属于角色的生活底色：$mood。兴趣：$interest；长期想$longGoal。")
        if (!continuing) append("作息倾向：$activity。")
        append("这一生活日的小事：$event。下一步想$shortPlan。")
        append("计划还没完成。$personalPace")
        if (recollection.isNotBlank()) append("个人往事（不是现在，也不代表向别人讲过）：$recollection。")
        append("这些不是用户经历或共同记忆，不改变当前场景；和明确说过的近况冲突时以近况为准。只有被问起或恰好相关时才带出一点。")
    }
}

// Public context only: use the sampled wall time, not the character's wake day or archived events.
internal fun CompanionLifeSummary.neighborhoodGuidance(now: LocalDateTime, question: String?): String {
    question?.let { NeighborhoodRoutes.lookup(it, now) }?.let { return it }
    // An explicit date is a lookup, not an opportunity to introduce today's unrelated activity.
    return question?.let { NeighborhoodAlmanac.lookup(now, it) } ?: Neighborhood.at(now).prompt(interest, resting)
}

internal fun CustomCharacter.lifeInterests(): List<String> {
    val rules = behaviorRules ?: return emptyList()
    return lifeInterests(rules.topicPreferences, rules.avoidTopics)
}

private fun lifeInterests(topics: List<String>, avoid: List<String>) = topics.filter { topic ->
    topic.isNotBlank() && avoid.none { it.isNotBlank() && topic.contains(it, ignoreCase = true) }
}

/** The same wake-day and project as private chat, without its relationship or emotional history. */
internal fun ResolvedCharacterPrompt.publicRoutine(): CompanionLife {
    val topics = lifeInterests(config.personality.interests.orEmpty(), config.memoryPreferences.forgetTopics.orEmpty())
    return CompanionLife(stage = "", rhythm = rhythm, interests = topics)
}

internal fun ResolvedCharacterPrompt.publicLife(now: LocalDateTime): CompanionLifeSummary =
    CompanionTimeline.project(config.id, publicRoutine(), now, state = null, elapsedMs = Long.MAX_VALUE)

/** Reconstruct a personal project from local wake days, without timers or per-room state. */
internal object CompanionTimeline {
    private data class Step(val event: String, val next: String, val mood: String)
    private data class Project(val interest: String, val goal: String, val steps: List<Step>)

    private fun reading(clue: String) = Project("推理小说", "攒一本没有剧透的推理小说手记", listOf(
        Step("这一篇里，最让我在意的居然是$clue", "找找它第二次出现的地方", "有点好奇"),
        Step("又读到$clue，前后两处的说法对不上", "把两段话并排抄下来", "来了兴致"),
        Step("把那两段抄在一起，才发现中间少了一段时间", "试着补一条时间线", "专注"),
        Step("时间线画完了。完美地推翻了我自己的猜想", "换个视角重读一遍", "有点不服气"),
        Step("换了个视角看，${clue}倒像是个幌子", "写个不泄底的提示", "豁然开朗"),
        Step("写了三行提示，删到只剩一行，反而有意思了", "把这一行夹进手记", "有点得意"),
        Step("把那条提示夹进手记了，结局还是留在书里比较好", "为下一篇挑一条线索", "心满意足")
    ))

    private fun photos(subject: String) = Project("拍照修图", "做一本看得见四季的街角相册", listOf(
        Step("今天想拍的主角是$subject，越看越可爱", "试试拍它的影子", "跃跃欲试"),
        Step("拍了${subject}的影子，居然比主角还抢镜", "试试换个角度", "很开心"),
        Step("换个角度，画面边缘多了一小块暖光", "调两版颜色比一比", "有了灵感"),
        Step("调了两版颜色，好像还是原来的光更耐看", "把原图和影子那张拼在一起", "有点纠结"),
        Step("把两张照片拼起来，像在看一格小漫画", "给这两张配一句话", "轻快"),
        Step("给照片写的注脚太长啦，最后只留了几个字", "排进街角相册", "专注"),
        Step("相册又多了一页，最喜欢的还是那张影子", "挑个新的街角小主角", "满足")
    ))

    private fun journal(topic: String, detail: String) = Project(topic, "把喜欢的事慢慢攒成一本灵感手记", listOf(
        Step("给「$topic」留了新的一页，想从${detail}写起", "挑一个细节细看", "好奇"),
        Step("挑了一个和「$topic」有关的小细节，越想越有意思", "把第一印象记下来", "兴致不错"),
        Step("关于「$topic」的第一印象，写着写着就有了第二种想法", "试试另一种思路", "专注"),
        Step("换了个思路，反倒发现最初那个想法有可取之处", "把两种想法放在一起比较", "有些犹豫"),
        Step("对照了两版记录，终于想明白自己喜欢「$topic」的哪一点了", "把最喜欢的部分留下", "轻松"),
        Step("把最喜欢的一小段单独摘了出来，空白也挺好看", "整理好这一页手记", "安静"),
        Step("「$topic」这一页收好啦，还空了一角给以后的新发现", "给下一个灵感留一页", "满足")
    ))

    private fun music(topic: String, part: String) = Project(topic, "攒一张听得出自己口味的小歌单", listOf(
        Step("给新歌单挑开头，最先被${part}吸引了", "再听一遍开头", "好奇"),
        Step("重听开头，反而注意到一个很短的停顿", "找一首节奏相反的歌", "来了兴致"),
        Step("挑到一首节奏完全相反的，放在一起有点抢", "把两首的顺序倒过来听", "有点犹豫"),
        Step("顺序一换，那个停顿刚好能喘口气", "留一首给收尾", "轻快"),
        Step("选了一首很安静的曲子收尾", "从头连起来听听", "平静"),
        Step("连着听了一轮，中间有一首总想跳过", "试试删掉那一首", "挑剔起来"),
        Step("精简完的歌单短了几分钟，反倒愿意再听一遍了", "换个心情再选下一组", "满足")
    ))

    private fun projectFor(id: String, life: CompanionLife, cycle: Long): Project {
        fun List<String>.rotation(): String = get(Math.floorMod(cycle, size.toLong()).toInt())
        return when (id) {
            "muse" -> reading(listOf("停摆的怀表", "缺了一角的车票", "没寄出的明信片", "写错日期的借书卡").rotation())
            "xiaocan" -> photos(listOf("面包店的木招牌", "橙色小风车", "窗边的玻璃杯", "路边的小雏菊").rotation())
            else -> {
                val topic = life.interests.takeIf { it.isNotEmpty() }?.rotation()?.trim()?.take(28) ?: "日常观察"
                when {
                    listOf("音乐", "听歌", "歌单", "唱片").any { it in topic } ->
                        music(topic, listOf("一段低音", "很轻的鼓点", "几声钢琴").rotation())
                    topic == "推理小说" -> reading(listOf("一封回信", "两把相同的钥匙", "旧时刻表").rotation())
                    topic in listOf("摄影", "拍照", "拍照修图", "街拍") ->
                        photos(listOf("一盏路灯", "褪色的招牌", "窗台的花盆").rotation()).copy(interest = topic)
                    else -> journal(topic, listOf("一个意外的小发现", "最初的印象", "一个容易忽略的角落").rotation())
                }
            }
        }
    }

    private data class Day(val project: Project, val step: Int, val pause: Boolean) {
        val result get() = project.steps[step]
    }

    // Pause slots follow a real step. They retain its unfinished intention, never skip it.
    private fun dayAt(id: String, life: CompanionLife, day: Long): Day {
        val length = if (life.rhythm.recoverySpeed < 0.45f) 9L else 8L
        val offset = day + Math.floorMod(id.hashCode(), length.toInt())
        val cycle = Math.floorDiv(offset, length)
        val slot = Math.floorMod(offset, length).toInt()
        val firstBreak = 2 + Math.floorMod(cycle + id.hashCode(), 3L).toInt()
        val secondBreak = if (length == 9L) 6 else Int.MAX_VALUE
        val step = slot - (if (slot >= firstBreak) 1 else 0) - (if (slot >= secondBreak) 1 else 0)
        return Day(projectFor(id, life, cycle), step, slot == firstBreak || slot == secondBreak)
    }

    internal data class Window(val day: Long, val pending: Boolean, val paused: Boolean, val resting: Boolean)

    internal fun window(id: String, life: CompanionLife, now: LocalDateTime): Window {
        val hour = now.hour + now.minute / 60f
        val rhythm = life.rhythm
        val day = now.toLocalDate().toEpochDay() - if (hour < rhythm.wakeHour) 1 else 0
        val awake = (hour - rhythm.wakeHour + 24f) % 24f
        val awakeWindow = ((rhythm.sleepHour - rhythm.wakeHour + 24f) % 24f).takeIf { it > 0 } ?: 24f
        val focusAt = minOf(awakeWindow * 0.6f, 1.5f + (1f - rhythm.recoverySpeed.coerceIn(0f, 1f)) * 2f +
            Math.floorMod(day + id.hashCode(), 4L) * 0.25f)
        val pause = dayAt(id, life, day).pause
        val resting = rhythm.isRestingAt(hour)
        return Window(day, !resting && awake < focusAt && !pause, pause, resting)
    }

    internal data class Milestone(val interest: String, val event: String, val next: String, val goal: String)

    internal fun milestone(id: String, life: CompanionLife, day: Long): Milestone? {
        val beat = dayAt(id, life, day)
        if (beat.pause) return null
        return Milestone(beat.project.interest, beat.result.event, beat.result.next, beat.project.goal)
    }

    fun project(id: String, life: CompanionLife, now: LocalDateTime, state: InnerState?, elapsedMs: Long): CompanionLifeSummary {
        val hour = now.hour + now.minute / 60f
        val rhythm = life.rhythm
        val (day, pending, _, resting) = window(id, life, now)
        val today = dayAt(id, life, day)
        val previous = dayAt(id, life, day - 1)
        val beat = if (pending) previous.result else today.result
        val project = if (pending) previous.project else today.project
        val event = when {
            today.pause -> "今天想空一空，停在上次这一步：${beat.event}"
            pending -> "还没动手，上次的进展是：${beat.event}"
            else -> beat.event
        }
        val pace = when {
            resting -> "现在在休息，醒来再打算，不推进新进度。"
            today.pause -> "今天给自己放个短假，把这件事留到下次，不用为了接话答应马上做。"
            pending -> "刚开始新的一天，先按自己的节奏来，不提前讲结果。"
            previous.pause -> "歇了一天才接着做；之前搁下的打算是${previous.result.next}。"
            today.step == 0 -> "上一段已经收尾，刚换了一个小目标。"
            else -> "这是接着上次想做的事（${previous.result.next}）往下走的。"
        }
        val mood = when {
            resting -> "安静休息"
            life.stage == "需要修复" -> "想慢慢理清心情"
            state != null && elapsedMs in 0L until 4 * 3_600_000L && state.emotionalAftertaste.isNotBlank() -> when {
                "疲惫" in state.emotionalAftertaste -> "略显疲惫"
                "牵挂" in state.emotionalAftertaste -> "有些牵挂"
                "亮了" in state.emotionalAftertaste -> "心情轻快"
                else -> "慢慢平静下来"
            }
            (hour - rhythm.wakeHour + 24f) % 24f < 1.5f -> "慢慢清醒"
            (rhythm.sleepHour - hour + 24f) % 24f <= 1.5f -> "有点困了"
            today.pause -> "想给自己留点空闲"
            pending -> "还在酝酿"
            else -> beat.mood
        }
        return CompanionLifeSummary(life.activity(now, project.interest), event, project.interest,
            beat.next, project.goal, mood, life.stage, resting, pace)
    }
}
