package com.companion.cc.domain.message

import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.character.contactPauseRequest
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole

internal const val HOUR_MS = 3_600_000L

/** Only completed chat turns can invite contact. Never copy user text into a notification. */
internal data class ProactiveInteraction(
    val lastChatAt: Long,
    val lastUserAt: Long,
    val tone: ProactiveTone
) {
    fun withinBudget(
        temperament: TemperamentProfile,
        now: Long,
        lastSent: Long,
        sentToday: Int,
        recentProactive: List<Message>
    ): Boolean {
        val cap = when {
            temperament.interruptionCost >= 0.7f -> 1
            temperament.interruptionCost >= 0.4f -> 2
            else -> 3
        }
        // Room survives preference loss/restore; the preference also covers a deleted message.
        if (sentToday >= cap || recentProactive.count { now - it.timestamp < 24 * HOUR_MS } >= cap) return false
        val latest = maxOf(lastSent, recentProactive.maxOfOrNull { it.timestamp } ?: 0L)
        val gap = (4.0 + temperament.interruptionCost * 3.0 - temperament.shareImpulse).coerceIn(3.0, 8.0)
        return lastUserAt > latest && now - latest >= gap * HOUR_MS
    }

    companion object {
        /** Repository order is oldest first. System entries and proactive notes are not chat activity. */
        fun from(messages: List<Message>): ProactiveInteraction? {
            val lastChat = messages.lastOrNull { it.origin == "chat" } ?: return null
            if (lastChat.role != MessageRole.ASSISTANT || lastChat.content.trimEnd().endsInQuestion()) return null
            val user = messages.lastOrNull { it.role == MessageRole.USER && it.origin == "chat" } ?: return null
            if (messages.any { it.origin == "proactive" && it.timestamp >= user.timestamp }) return null
            val paused = messages.asReversed().firstNotNullOfOrNull { message ->
                if (message.role != MessageRole.USER || message.origin != "chat") null
                else contactPauseRequest(message.content) ?: true.takeIf {
                    message.content.containsAny("别烦", "别找我", "别打扰", "不要打扰", "不用联系", "不想聊",
                        "想静静", "先别发", "别追问", "勿扰", "先别联系")
                }
            }
            if (paused == true) return null
            val text = user.content
            val tone = when {
                text.containsAny("晚安", "睡了", "去睡", "先睡") -> ProactiveTone.REST
                text.containsAny("在忙", "先忙", "开会", "回头聊", "晚点聊", "下次聊") -> ProactiveTone.BUSY
                text.containsAny("好累", "很累", "有点累", "难过", "焦虑", "压力大", "没精神", "不开心") -> ProactiveTone.GENTLE
                text.containsAny("谢谢", "想你了", "很开心", "好喜欢", "真好") -> ProactiveTone.WARM
                else -> ProactiveTone.NEUTRAL
            }
            return ProactiveInteraction(lastChat.timestamp, user.timestamp, tone)
        }
    }
}

enum class ProactiveTone(val waitHours: Int, val guidance: String) {
    NEUTRAL(2, ""),
    REST(8, "上次对方准备休息。不要假定已经醒来，也不要问睡得如何"),
    BUSY(6, "上次对方有事在忙。只留一句，不问事情的进展"),
    GENTLE(4, "上次对方有点疲惫或低落。留一点安静的陪伴，不分析、不给建议"),
    WARM(2, "上次的回应很温暖，顺着那点愉快分享一句，不夸大亲密程度")
}

internal fun String.endsInQuestion(): Boolean {
    val last = trimEnd(' ', '。', '！', '!', '~', '～', '”', '」', '…').lastOrNull()
    return last == '？' || last == '?' || last == '吗' || last == '么'
}
private fun String.containsAny(vararg words: String) = words.any { contains(it) }
