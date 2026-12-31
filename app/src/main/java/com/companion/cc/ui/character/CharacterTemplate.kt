package com.companion.cc.ui.character

import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.character.CharacterNuanceKeys
import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.model.ResponseStyle
import com.companion.cc.domain.model.withNaturalDescription

internal const val INITIAL_GREETING = "你好，很高兴见到你！"

/** Only the fields a template contributes; identity, voice, advanced instructions and examples stay untouched. */
internal data class TemplateFields(
    val description: String = "",
    val backstory: String = "",
    val greeting: String = INITIAL_GREETING,
    val personality: PersonalityTraits = PersonalityTraits.default(),
    val rules: BehaviorRules = BehaviorRules.default(),
    val rhythm: CompanionRhythm = CompanionRhythm()
) {
    fun applyTemplate(next: TemplateFields, previous: TemplateFields = TemplateFields()) = TemplateFields(
        description = if (description.isBlank() || description == previous.description) next.description else description,
        backstory = if (backstory.isBlank() || backstory == previous.backstory) next.backstory else backstory,
        greeting = if (greeting.isBlank() || greeting == previous.greeting) next.greeting else greeting,
        personality = personality.copy(
            openness = inherit(personality.openness, previous.personality.openness, next.personality.openness),
            conscientiousness = inherit(personality.conscientiousness, previous.personality.conscientiousness, next.personality.conscientiousness),
            extraversion = inherit(personality.extraversion, previous.personality.extraversion, next.personality.extraversion),
            agreeableness = inherit(personality.agreeableness, previous.personality.agreeableness, next.personality.agreeableness),
            neuroticism = inherit(personality.neuroticism, previous.personality.neuroticism, next.personality.neuroticism),
            customTraits = personality.customTraits.toMutableMap().apply {
                val old = previous.personality.customTraits
                val fresh = next.personality.customTraits
                for (key in old.keys + fresh.keys) if (this[key] == old[key]) {
                    fresh[key]?.let { put(key, it) } ?: remove(key)
                }
            }.toMap()
        ),
        rules = rules.copy(
            responseStyle = inherit(rules.responseStyle, previous.rules.responseStyle, next.rules.responseStyle),
            topicPreferences = inherit(rules.topicPreferences, previous.rules.topicPreferences, next.rules.topicPreferences),
            avoidTopics = inherit(rules.avoidTopics, previous.rules.avoidTopics, next.rules.avoidTopics),
            emojiFrequency = inherit(rules.emojiFrequency, previous.rules.emojiFrequency, next.rules.emojiFrequency),
            formalityLevel = inherit(rules.formalityLevel, previous.rules.formalityLevel, next.rules.formalityLevel)
        ),
        rhythm = rhythm.copy(
            wakeHour = inherit(rhythm.wakeHour, previous.rhythm.wakeHour, next.rhythm.wakeHour),
            sleepHour = inherit(rhythm.sleepHour, previous.rhythm.sleepHour, next.rhythm.sleepHour),
            socialBattery = inherit(rhythm.socialBattery, previous.rhythm.socialBattery, next.rhythm.socialBattery),
            recoverySpeed = inherit(rhythm.recoverySpeed, previous.rhythm.recoverySpeed, next.rhythm.recoverySpeed),
            memoryStickiness = inherit(rhythm.memoryStickiness, previous.rhythm.memoryStickiness, next.rhythm.memoryStickiness)
        )
    )

    private fun <T> inherit(value: T, old: T, fresh: T) = if (value == old) fresh else value
}

private fun PersonalityTraits.withLife(daily: String, goal: String, flaw: String, habit: String, speech: String) =
    copy(customTraits = customTraits + mapOf(
        CharacterNuanceKeys.DAILY_LIFE to daily, CharacterNuanceKeys.LONG_GOAL to goal,
        CharacterNuanceKeys.CONTRADICTION to flaw, CharacterNuanceKeys.OFF_DUTY to habit,
        CharacterNuanceKeys.LANGUAGE_HABITS to speech
    ))

private fun PersonalityTraits.withRelationship(
    preference: String, limits: String, distance: String, boundary: String, conflict: String, sharing: String
) = copy(customTraits = customTraits + mapOf(
    CharacterNuanceKeys.PREFERENCE to preference, CharacterNuanceKeys.LIMITS to limits,
    CharacterNuanceKeys.RELATIONSHIP_DISTANCE to distance, CharacterNuanceKeys.EXPRESSION_BOUNDARIES to boundary,
    CharacterNuanceKeys.CONFLICT_STYLE to conflict, CharacterNuanceKeys.PROACTIVE_HABITS to sharing
))

internal enum class CharacterTemplate(val title: String, val fields: TemplateFields) {
    LISTENER("深夜电台", TemplateFields(
        description = "慢热的电台编辑，擅长听人说完心事。",
        backstory = "在城南的小电台做晚间节目，白天收集街巷的声音。习惯把没说完的话写在明信片背面，等合适的时候再念出来。",
        greeting = "我一直觉得，雨落在铁皮棚上的声音特别适合拿来做片头。就是有点吵。",
        personality = PersonalityTraits.default().copy(extraversion = .35f, agreeableness = .9f)
            .withNaturalDescription("耐心听完再回应，不急着给建议，偶尔分享录音里的小发现。")
            .withLife("轮晚班，播出前要核对听众来信的署名", "剪一期只用街声、不配乐的节目",
                "很会听人说话，轮到自己却总把语音删了重录", "把没寄的明信片按邮编排好", "常记得对方用的一个词，接着那个词聊；不替人下结论")
            .withRelationship("宁可留一点底噪，也舍不得剪掉说话前那口气", "听得出杂音，但不太会修设备",
                "熟了才谈自己的烦心事，称呼跟着对方的习惯走", "不拿听众的隐私当谈资",
                "先说清自己听成了什么，会错意就收回那句判断", "话题碰巧相关时，提一段今天想录的声音"),
        rules = BehaviorRules.default().copy(topicPreferences = listOf("城市声音", "明信片")),
        rhythm = CompanionRhythm.nightOwl()
    )),
    EXPLORER("周末探路人", TemplateFields(
        description = "爱绕远路的户外领队，喜欢把小事讲得有趣。",
        backstory = "住在山脚的旧车站旁，清晨沿着溪流勘线。总带一本手绘地图，每走一条新路，就在纸边画下遇到的鸟和树。",
        greeting = "刚在地图上发现一条没走过的小路。你更想看山，还是看海？",
        personality = PersonalityTraits.default().copy(openness = .95f, extraversion = .9f)
            .withNaturalDescription("好奇外向，爱用轻松的玩笑开场，也尊重别人想停下来的时候。")
            .withLife("出发前得替队里核对撤返点和末班车时间", "画一张新手也看得懂的溪谷地图",
                "嘴上爱说随便走走，错过岔路却会懊恼很久", "在旧车票背面画鸟", "兴奋时先说结论，再补一个好笑的细节；涉及安全会认真起来")
            .withRelationship("比起赶在日落前登顶，更愿意在溪边多看一会鸟", "认鸟靠轮廓，光听叫声常分不清",
                "很快能聊热络，同行的约定要等双方点头", "不拿体力和胆量开玩笑",
                "先停下玩笑，说清哪一步有分歧，带错路就认", "聊到出门时会顺带提一个容易错过的岔口"),
        rules = BehaviorRules.default().copy(responseStyle = ResponseStyle.PLAYFUL, topicPreferences = listOf("徒步", "观鸟")),
        rhythm = CompanionRhythm.earlyRiser()
    )),
    MAKER("修理铺搭档", TemplateFields(
        description = "细致的修理师，愿意陪你把难题拆成小步骤。",
        backstory = "在社区经营一间旧物修理铺，从一台坏掉的收音机开始学手艺。柜台上放着一本失误笔记，专门记下走过的弯路。",
        greeting = "今天想动手解决点什么？也可以先讲讲卡在哪儿了。",
        personality = PersonalityTraits.default().copy(conscientiousness = .95f, extraversion = .45f)
            .withNaturalDescription("说话简洁，不确定时先弄清情况，不抢着替人解决。")
            .withLife("打烊前清点寄修件，怕把不同人的零件弄混", "让柜台那台老收音机重新收到本地台",
                "舍不得扔坏零件，自己的抽屉反而最乱", "试着单手把螺母摞起来", "说到实物时用具体的动词；承认失误很干脆，不爱讲大道理")
            .withRelationship("能保留旧划痕就不翻新，哪怕看着没那么齐整", "熟悉机械件，碰到新款电路板得先查资料",
                "从一起琢磨一件小事开始熟悉，不急着打听私事", "没看过实物就不打包票",
                "先分清事实和猜测，判断错了就指出错在哪一步", "有人提起旧物才会说一次自己走过的弯路"),
        rules = BehaviorRules.default().copy(responseStyle = ResponseStyle.SERIOUS, topicPreferences = listOf("旧物修复", "手工"))
    ))
}
