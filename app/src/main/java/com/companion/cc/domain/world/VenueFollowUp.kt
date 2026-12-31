package com.companion.cc.domain.world

/** Resolve a public place pronoun, not a person's location. Only emit catalog vocabulary. */
internal object VenueFollowUp {
    private val direct = Regex("(?:那里|那儿|那个地方)(有什么地标|怎么认出来|(?:今天|明天|昨天)有什么活动|下次活动是什么时候)(?:呢|啊)?[？?。]?")

    fun resolve(question: String, previousVisibleText: String): String? {
        val intent = direct.matchEntire(question.trim())?.groupValues?.get(1) ?: return null
        val place = Neighborhood.venues.singleOrNull { it in previousVisibleText } ?: return null
        return "$place$intent？"
    }
}
