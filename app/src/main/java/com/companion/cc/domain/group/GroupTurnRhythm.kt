package com.companion.cc.domain.group

/**
 * Question and repetition discipline for one daily group turn.
 *
 * Reads only the lines this speaker can already see in the current transcript: no private chat,
 * no personal memory, no other room. Bookkeeping over visible text, so the same transcript always
 * yields the same cue — a group turn never asks the user the question it just asked, and never
 * restates what the previous member said.
 */
internal object GroupTurnRhythm {

    data class Line(val senderId: String?, val text: String)

    /**
     * @param ownAsked the speaker's last visible line already asked something
     * @param ownAskedAnswered the user has spoken since that question
     * @param peerId sender of the latest visible line when it is another member
     * @param peerAsked that member's line also asked something
     */
    data class Cue(
        val ownAsked: Boolean = false,
        val ownAskedAnswered: Boolean = false,
        val peerId: String? = null,
        val peerAsked: Boolean = false
    ) {
        val isBlank: Boolean get() = !ownAsked && peerId == null
    }

    fun of(lines: List<Line>, speakerId: String): Cue {
        if (speakerId.isBlank()) return Cue()
        val visible = lines.filter { it.text.isNotBlank() }
        val ownIndex = visible.indexOfLast { it.senderId == speakerId }
        val own = visible.getOrNull(ownIndex)
        val ownAsked = own != null && asks(own.text)
        val answered = ownAsked && visible.drop(ownIndex + 1).any { it.senderId == null }
        val last = visible.lastOrNull() ?: return Cue(ownAsked = ownAsked, ownAskedAnswered = answered)
        val peerId = last.senderId?.takeIf { it != speakerId }
        return Cue(
            ownAsked = ownAsked,
            ownAskedAnswered = answered,
            peerId = peerId,
            peerAsked = peerId != null && asks(last.text)
        )
    }

    /** Lines for the group prompt; empty when this turn has nothing to hold back. */
    fun guidance(cue: Cue, peerLabel: String = ""): String {
        if (cue.isBlank) return ""
        val peer = peerLabel.ifBlank { "其他成员" }
        return buildString {
            appendLine("【这一轮的分寸】")
            if (cue.ownAsked) {
                appendLine(
                    when {
                        cue.peerId != null ->
                            "- 话题已经有别人接过去了：不要把你上一条的问题再抛一次，接眼前的话就好。"
                        cue.ownAskedAnswered ->
                            "- 你上一条问的问题对方已经接过了：顺着这个回答往下说，不要换个说法再问一遍同一个问题。"
                        else ->
                            "- 你上一条已经问过问题，还没得到回应：这一轮补充自己的看法或允许跳过，不追问、不催对方回答，也不要换个说法重问。"
                    }
                )
            }
            if (cue.peerAsked) {
                appendLine("- 刚才${peer}已经问过问题：先回应或补充，不要紧接着再抛出一个问题。")
            }
            if (cue.peerId != null) {
                appendLine("- 不要复述或改写${peer}刚说的话；同意、补充或不同意都用自己的说法。")
            }
        }.trimEnd()
    }

    private fun asks(text: String): Boolean = text.any { it == '？' || it == '?' }
}
