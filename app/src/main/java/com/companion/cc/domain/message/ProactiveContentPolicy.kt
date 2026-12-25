package com.companion.cc.domain.message

import com.companion.cc.domain.character.InnerState

/** Prefer one concrete, recent thread. A past question is not an invitation to ask again. */
object ProactiveContentPolicy {
    private val pressureOrAssumption = Regex("你|咱们|我们|回我|理我|不回|回消息|回复|在吗|等了|用户|对方")

    internal fun continuity(state: InnerState, recent: Boolean): String {
        val cue = when {
            !recent -> ""
            state.unfinishedThought.isNotBlank() && !state.unfinishedThought.trimEnd().endsInQuestion() ->
                "像接着一个没说完的念头，只谈自己的小事，不引用旧对话"
            state.lifeThread.isNotBlank() -> "从自己的兴趣切入，不补写上次的经历"
            state.emotionalAftertaste.isNotBlank() -> "延续上次的情绪，不复述旧事"
            else -> ""
        }
        return cue
    }

    internal fun parseGenerated(text: String, used: List<String>): ParsedMessageContent? {
        if (text.length > 160) return null
        val parsed = MessageContentParser.parse(text)
        val line = parsed.dialogue
        if (line.none { it.isLetterOrDigit() } || line in used || '？' in line || '?' in line) return null
        if (line.endsInQuestion() || pressureOrAssumption.containsMatchIn(text) || parsed.scene != null) return null
        return parsed
    }
}
