package com.companion.cc.domain.message

import com.companion.cc.domain.character.InnerState

/** Prefer one concrete, recent thread. A past question is not an invitation to ask again. */
object ProactiveContentPolicy {
    internal fun continuity(state: InnerState, recent: Boolean): String {
        val cue = when {
            recent && state.unfinishedThought.isNotBlank() && !state.unfinishedThought.trimEnd().endsInQuestion() ->
                "上次没说完的想法：${state.unfinishedThought}"
            recent && state.lookingForwardTo.isNotBlank() -> "上次期待的事：${state.lookingForwardTo}"
            state.lifeThread.isNotBlank() -> "自己之前的生活片段：${state.lifeThread}"
            recent && state.caringAbout.isNotBlank() -> "之前在意的事：${state.caringAbout}"
            recent && state.emotionalAftertaste.isNotBlank() -> "上次互动的余味：${state.emotionalAftertaste}"
            recent && state.currentNeed.isNotBlank() -> "上次自己的感受：${state.currentNeed}"
            recent && state.lastInteractionMeaning.isNotBlank() -> "上次交流的背景：${state.lastInteractionMeaning}"
            else -> ""
        }
        return cue.take(120).replace('\n', ' ').replace('\r', ' ')
    }

    internal fun parseGenerated(text: String, used: List<String>): ParsedMessageContent? {
        if (text.length > 160) return null
        val parsed = MessageContentParser.parse(text)
        val line = parsed.dialogue
        if (line.none { it.isLetterOrDigit() } || line in used || '？' in line || '?' in line) return null
        if (listOf("怎么不回", "为什么不回", "回我", "理我", "等你回复", "在吗").any { it in line }) return null
        return parsed
    }
}
