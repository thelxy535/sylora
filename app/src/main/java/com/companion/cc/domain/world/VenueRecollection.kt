package com.companion.cc.domain.world

/** A person's visit is not a calendar lookup. Only identify the subject, never infer attendance. */
internal object VenueRecollection {
    private val personal = Regex("谁去|谁.*到场|去过|去了|去没去|有没有去|有去吗|没去成|到过|到场|参加|后来.{0,8}(?:去|到)|见到谁|碰到谁|谁.{0,12}(?:去|见|碰)")
    private val question = Regex("[？?]|(?:吗|么|没)[呀啊呢嘛]?[。！!…\\s]*$|有没有|去没去|(?:谁去|谁.{0,12}(?:去过|去了|到场|参加了)|见到谁|碰到谁)")
    private val venues = Neighborhood.venues.joinToString("|") { Regex.escape(it) }
    private val party = "(?:我们|咱们|你们|大家|你和我|我和你)"
    private val planCheck = Regex("(?:那|所以|对了[，,]?)?${party}(?:(?:之前|上次|昨天|今天|明天|原来|说好|约好|说要|要去|去|在)){0,4}(?:$venues)(?:见面|碰面|集合|见|碰头)?(?:的)?(?:约定|约|计划|安排)?(?:还算数|还作数|还去不去|还去|还照旧|取消了|改期了|改到哪天了|改到什么时候了)(?:吗|么|呢|了没)?[？?]?")

    fun isPlanCheck(text: String): Boolean = text.length in 3..240 && planCheck.matches(text.trim()) &&
        (question.containsMatchIn(text) || text.trimEnd().endsWith("呢") || "还去不去" in text || "改到哪天" in text || "改到什么时候" in text)

    fun subject(text: String): String? {
        if (text.length !in 3..240 || !(isPlanCheck(text) || question.containsMatchIn(text) && personal.containsMatchIn(text))) return null
        return Neighborhood.venues.singleOrNull { it in text }
    }

    // Only a literal, stand-alone change of plan. Don't classify quotations, questions,
    // another person's plans or a sentence which introduces a different subject.
    private val revision = Regex("(?:等等[，,]|算了[，,]|更新一下[，,]|临时有事[，,])?(?:我)?(?:还是不去了|不去了|没去成|去不了(?:了)?|改天再去|改天吧|改期了|这次取消了)[。！!…]?")
    fun isImmediateRevision(text: String): Boolean = text.length <= 40 && revision.matches(text.trim())

    fun privateGuidance(text: String): String? {
        if (subject(text) == null) return null
        return if (isPlanCheck(text))
            "【私聊中的约定核对】以双方在这段对话中的原话或已确认记忆为准，区分提议、答应、改期和取消。一个人临时退出不等于双方都取消；没有明确的新日期就不补。街区公告和此刻在做的事都不能证明约定成立或已赴约。"
        else "【私聊中的到访问题】只按这段对话和已确认的相关记忆回答，分清谁提议、谁实际去过。活动公告不能证明到场；没有可用线索就说记不清，不据此断言没去。"
    }

    fun guidance(hasPriorMention: Boolean, planCheck: Boolean = false): String = if (planCheck) {
        if (hasPriorMention) "【群内约定核对】按可见旧话分别说明谁提议、谁答应，以及后来谁改期或退出。一个人的变动不代表全群取消；没确认的新日期不要补，公告不是约定。"
        else "【群内约定核对】这次可见的旧话不足以确认这个约定，不凭提问或公告声称已经答应、取消或赴约。可以询问对方指的是哪次。"
    } else if (hasPriorMention) {
        "【群中提及的地点】只按下方可见记录区分谁提议、谁自述去过、谁转述；按发言先后处理改期或取消。别人的自述不是你的亲历，说约好也不等于见过面。"
    } else {
        "【群中提及的地点】这次可见的旧话里没有提到所问场所。不能由公告或这句提问认定谁去过，也不能断言没人去过。"
    }
}
