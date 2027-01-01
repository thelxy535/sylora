package com.companion.cc.domain.character

import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.memory.MemoryRetrievalService
import com.companion.cc.domain.memory.RetrievalResult
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Built-in characters keep the same conversational boundaries as authored cards. */
class CharacterReplyAssemblerContinuityTest {
    private val now = System.currentTimeMillis()

    private suspend fun assembler(
        state: InnerState,
        lastReply: Message?,
        memory: MemoryRetrievalService = mock()
    ): CharacterReplyAssembler {
        val messages = mock<MessageRepository>()
        whenever(messages.lastChatReply(eq("u"), eq("xiaocan"), any())).thenReturn(lastReply)
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "xiaocan")).thenReturn(state)
        return CharacterReplyAssembler(
            memory, EmotionalEngine(), mock(), CharacterBookEngine(), messages,
            mock(), inner, mock(), mock()
        )
    }

    private fun asked(secondsAgo: Long = 60L) = Message(
        "r1", "u", "c", MessageRole.ASSISTANT,
        "你今天说话一直没什么力气，是不是没休息好？", now - secondsAgo * 1000
    )

    private fun state(secondsAgo: Long = 60L, listeningTurns: Int = 0) =
        InnerState(lastInteractionAt = now - secondsAgo * 1000, listeningTurns = listeningTurns)

    @Test
    fun `a built-in character that just asked is not invited to ask again`() = runTest {
        val query = "昨晚赶方案到三点半，今天整个人都是木的"
        val held = assembler(state(), asked()).assemble("角色", "u", "xiaocan", query)

        assertTrue(held.contains("上一轮已经问过"))
        assertFalse(held.contains("最多自然地问一个问题"))

        val free = assembler(state(), asked().copy(content = "我这边刚把水烧上。")).assemble("角色", "u", "xiaocan", query)
        assertTrue(free.contains("最多自然地问一个问题"))
    }

    @Test
    fun `a closing turn is not pulled back into old facts`() = runTest {
        val memory = mock<MemoryRetrievalService>()
        val prompt = assembler(state(), asked(), memory).assemble("角色", "u", "xiaocan", "别问了，我现在不想聊这个")

        assertTrue(prompt.contains("对方想先停下"))
        assertTrue(prompt.contains("不追问"))
        verify(memory, never()).retrieve(any(), any(), any(), any())
    }

    @Test
    fun `a correction withdraws the reading instead of recalling records`() = runTest {
        val memory = mock<MemoryRetrievalService>()
        val prompt = assembler(state(), asked(), memory).assemble("角色", "u", "xiaocan", "你记错了，我从来没养过猫。")

        assertTrue(prompt.contains("对方在纠正你的理解"))
        assertTrue(prompt.contains("撤回"))
        verify(memory, never()).retrieve(any(), any(), any(), any())
    }

    @Test
    fun `a listening request from the previous turn still holds this one`() = runTest {
        val prompt = assembler(state(listeningTurns = 2), null)
            .assemble("角色", "u", "xiaocan", "她今天在会上把我做的方案说成她的")

        assertTrue(prompt.contains("对方想被听见"))
        assertFalse(prompt.contains("最多自然地问一个问题"))
    }

    @Test
    fun `an ordinary question still recalls long-term memory`() = runTest {
        val memory = mock<MemoryRetrievalService>()
        whenever(memory.retrieve(any(), any(), any(), any())).thenReturn(RetrievalResult("trace", emptyList()))
        assembler(state(), null, memory).assemble("角色", "u", "xiaocan", "你还记得我生日是哪天吗？")

        verify(memory, times(1)).retrieve(any(), any(), any(), any())
    }

    @Test
    fun `a proactive opening recalls nothing and asks nothing back`() = runTest {
        val memory = mock<MemoryRetrievalService>()
        whenever(memory.retrieve(any(), any(), any(), any())).thenReturn(RetrievalResult("trace", emptyList()))
        // A proactive opening has no user turn to search, so nothing may be recalled or asked back.
        val prompt = assembler(state(), asked(), memory).assemble("角色", "u", "xiaocan")

        verify(memory, never()).retrieve(any(), any(), any(), any())
        assertFalse(prompt.contains("对方想先停下"))
    }
}
