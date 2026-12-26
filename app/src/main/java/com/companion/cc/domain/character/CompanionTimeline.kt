package com.companion.cc.domain.character

import com.companion.cc.domain.model.CustomCharacter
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
    val resting: Boolean
) {
    internal fun guidance(continuing: Boolean): String = buildString {
        append("仅属于角色的生活底色：$mood。兴趣：$interest；长期想$longGoal。")
        if (!continuing) append("作息倾向：$activity。")
        append("这一生活日的小事：$event。下一步想$shortPlan。")
        append("计划还没完成。这些不是用户经历或共同记忆，不改变当前场景；只有被问起或恰好相关时才带出一点。")
    }
}

internal fun CustomCharacter.lifeInterests(): List<String> {
    val rules = behaviorRules ?: return emptyList()
    return rules.topicPreferences.filter { topic ->
        topic.isNotBlank() && rules.avoidTopics.none { it.isNotBlank() && topic.contains(it, ignoreCase = true) }
    }
}

/** Project a week of small steps from the wake date, not the number of app launches. */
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

    fun project(id: String, life: CompanionLife, now: LocalDateTime, state: InnerState, elapsedMs: Long): CompanionLifeSummary {
        val hour = now.hour + now.minute / 60f
        val rhythm = life.rhythm
        val day = now.toLocalDate().toEpochDay() - if (hour < rhythm.wakeHour) 1 else 0
        val offset = day + Math.floorMod(id.hashCode(), 7)
        val week = Math.floorDiv(offset, 7L)
        val step = Math.floorMod(offset, 7L).toInt()
        fun List<String>.rotation(): String = get(Math.floorMod(week, size.toLong()).toInt())
        val project = when (id) {
            "muse" -> reading(listOf("停摆的怀表", "缺了一角的车票", "没寄出的明信片", "写错日期的借书卡").rotation())
            "xiaocan" -> photos(listOf("面包店的木招牌", "橙色小风车", "窗边的玻璃杯", "路边的小雏菊").rotation())
            else -> journal(life.interests.takeIf { it.isNotEmpty() }?.rotation()?.trim()?.take(28) ?: "日常观察",
                listOf("一个意外的小发现", "最初的印象", "一个容易忽略的角落").rotation())
        }
        val beat = project.steps[step]
        val resting = rhythm.isRestingAt(hour)
        val mood = when {
            resting -> "安静休息"
            life.stage == "需要修复" -> "想慢慢理清心情"
            elapsedMs in 0L until 4 * 3_600_000L && state.emotionalAftertaste.isNotBlank() -> when {
                "疲惫" in state.emotionalAftertaste -> "略显疲惫"
                "牵挂" in state.emotionalAftertaste -> "有些牵挂"
                "亮了" in state.emotionalAftertaste -> "心情轻快"
                else -> "慢慢平静下来"
            }
            (hour - rhythm.wakeHour + 24f) % 24f < 1.5f -> "慢慢清醒"
            (rhythm.sleepHour - hour + 24f) % 24f <= 1.5f -> "有点困了"
            else -> beat.mood
        }
        return CompanionLifeSummary(life.activity(now, project.interest), beat.event, project.interest,
            beat.next, project.goal, mood, life.stage, resting)
    }
}
