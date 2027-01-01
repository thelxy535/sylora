package com.companion.cc.domain.group

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupTurnRhythmTest {
    private fun user(text: String) = GroupTurnRhythm.Line(null, text)
    private fun member(id: String, text: String) = GroupTurnRhythm.Line(id, text)

    @Test
    fun `a speaker who already asked holds the question instead of repeating it`() {
        val cue = GroupTurnRhythm.of(listOf(user("在吗"), member("a", "你今天好像没休息好？")), "a")

        assertTrue(cue.ownAsked)
        assertFalse(cue.ownAskedAnswered)
        val guidance = GroupTurnRhythm.guidance(cue)
        assertTrue(guidance.contains("还没得到回应"))
        assertTrue(guidance.contains("不追问"))
        assertFalse(guidance.contains("已经接过"))
    }

    @Test
    fun `an answered question is not asked a second time`() {
        val cue = GroupTurnRhythm.of(
            listOf(member("a", "你最近在忙什么？"), user("在改一份稿子，改到第三版了")),
            "a"
        )

        assertTrue(cue.ownAsked && cue.ownAskedAnswered)
        val guidance = GroupTurnRhythm.guidance(cue)
        assertTrue(guidance.contains("已经接过"))
        assertFalse(guidance.contains("还没得到回应"))
    }

    @Test
    fun `a peer question right before this turn is not answered with another question`() {
        val cue = GroupTurnRhythm.of(listOf(user("今天好累"), member("b", "要不要一起去看展？")), "a")

        assertFalse(cue.ownAsked)
        assertTrue(cue.peerAsked)
        val guidance = GroupTurnRhythm.guidance(cue, "阿乐")
        assertTrue(guidance.contains("刚才阿乐已经问过问题"))
        assertTrue(guidance.contains("不要复述或改写阿乐刚说的话"))
        assertTrue(guidance.contains("先回应或补充"))
    }

    @Test
    fun `nothing is held when the turn carries no question and no peer line`() {
        val none = GroupTurnRhythm.of(listOf(user("今天天气不错")), "a")
        assertTrue(none.isBlank)
        assertTrue(GroupTurnRhythm.guidance(none).isEmpty())
        assertTrue(GroupTurnRhythm.of(emptyList(), "a").isBlank)
        assertTrue(GroupTurnRhythm.of(listOf(member("a", "我也这么想")), "a").isBlank)
        assertTrue(GroupTurnRhythm.of(emptyList(), "").isBlank)
    }

    @Test
    fun `a peer taking over the topic replaces the follow-up question`() {
        val cue = GroupTurnRhythm.of(
            listOf(member("a", "你周末打算做什么？"), user("可能去爬山"), member("b", "我也想去，带我一个")),
            "a"
        )

        assertTrue(cue.ownAsked && cue.ownAskedAnswered)
        val guidance = GroupTurnRhythm.guidance(cue, "阿乐")
        assertTrue(guidance.contains("不要把你上一条的问题再抛一次"))
        assertFalse(guidance.contains("已经接过"))
    }
}
