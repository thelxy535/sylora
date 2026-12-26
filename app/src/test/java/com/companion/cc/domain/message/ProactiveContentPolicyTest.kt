package com.companion.cc.domain.message

import com.companion.cc.domain.character.InnerState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveContentPolicyTest {
    @Test fun `never revive a stale question or publish a model nudge`() {
        val state = InnerState(unfinishedThought = "能讲给我听吗？", lastInteractionMeaning = "昨天的私事")
        assertFalse(ProactiveContentPolicy.continuity(state, recent = true).contains("讲给我听"))
        assertTrue(ProactiveContentPolicy.continuity(state, recent = false).isEmpty())
        for (line in listOf("[动作: 微笑]", "怎么不回消息", "今天过得好吗？", "说过了")) {
            assertTrue(ProactiveContentPolicy.parseGenerated(line, listOf("说过了")) == null)
        }
    }

    @Test
    fun `does not ask the model to invent a topic without a continuity cue`() {
        assertTrue(ProactiveContentPolicy.continuity(InnerState(), recent = true).isBlank())
    }

    @Test
    fun `uses the type of thread without replaying a subsequently suppressed detail`() {
        val cue = ProactiveContentPolicy.continuity(
            InnerState(unfinishedThought = "想把昨晚没说完的电影结局讲完", caringAbout = "私事"), recent = true
        )
        assertTrue(cue.isNotBlank())
        assertFalse(cue.contains("电影结局") || cue.contains("私事"))
        assertTrue(ProactiveContentPolicy.parseGenerated("你上次说过考试成功了。", emptyList()) == null)
    }
}
