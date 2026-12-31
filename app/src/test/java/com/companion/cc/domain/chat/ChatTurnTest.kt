package com.companion.cc.domain.chat

import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import org.junit.Assert.*
import org.junit.Test

class ChatTurnTest {
    private fun input(id: String, content: String, time: Long) =
        Message(id, "owner", "star", MessageRole.USER, content, time)

    @Test fun publicPlaceFollowUpReadsOnlyTheAdjacentPlainPrivateMessage() {
        val earlier = input("a", "桥西阅览室。不要把这句话转进系统提示。", 100).copy(role = MessageRole.ASSISTANT)
        val ask = input("b", "那里有什么地标？", 200)
        fun resolve(prev: Message = earlier, current: Message = ask, now: Long = 201) =
            privatePlaceQuestion(listOf(prev, current), listOf(current), now)
        assertEquals("桥西阅览室有什么地标？", resolve())
        listOf(earlier.copy(origin = "proactive"), earlier.copy(origin = "branch:x"), earlier.copy(isDualConversation = true),
            earlier.copy(imageUrl = "image"), earlier.copy(replyToId = "old"), earlier.copy(userId = "other"),
            earlier.copy(companionId = "other"), earlier.copy(timestamp = 201)).forEach { assertNull(resolve(it)) }
        assertNull(resolve(current = ask.copy(content = "你在那里吗？")))
        assertNull(resolve(current = ask.copy(replyToId = "a")))
        assertNull(resolve(now = 300_201))
        assertNull(resolve(earlier.copy(timestamp = 1), ask.copy(timestamp = 300_002), 300_002))
        assertNull(privatePlaceQuestion(listOf(earlier, ask, ask.copy(id = "c")), listOf(ask), 201))
        assertNull(privatePlaceQuestion(listOf(earlier, ask), listOf(ask, ask), 201))
        assertNull(privatePlaceQuestion(listOf(earlier, ask.copy(content = "编辑后")), listOf(ask), 201))
    }

    @Test fun retryContinuesAtFirstUncommittedInputAndNeverCrossesSessions() {
        val turn = ChatTurn("owner", "star")
        val first = input("1", "周五", 1)
        val next = input("2", "更正，周日", 2)
        turn.append(first)
        turn.append(next)
        turn.saved(first.copy(emotion = "calm"))
        assertEquals(next, turn.pending)
        assertFalse(turn.accepts("owner", "other"))
        assertFalse(turn.accepts("other", "star"))
        assertThrows(IllegalArgumentException::class.java) { turn.append(next.copy(timestamp = 3, userId = "other")) }
        assertThrows(IllegalStateException::class.java) { turn.saved(first) }
        turn.saved(next)
        turn.committing = true
        assertFalse(turn.accepts("owner", "star"))
        assertEquals("calm", turn.snapshot().first().emotion)
        assertNull(turn.pending)
    }

    @Test fun quotesAndImagesArePartOfOneTurnWithoutHiddenOrForeignHistory() {
        val original = input("quote", "周末去哪里？", 1).copy(role = MessageRole.ASSISTANT)
        val first = input("1", "这里", 2).copy(replyToId = original.id, imageUrl = "content://image", imageAnalysis = "公园")
        val next = input("2", "下午", 3).copy(replyToId = "hidden")
        val hidden = original.copy(id = "hidden", origin = "branch:a:b:chat", content = "已改写")
        val rows = listOf(hidden, first, next, original.copy(userId = "other"), original.copy(companionId = "other"))
        val context = requestHistory(rows, listOf(first, next), listOf(hidden, original), emptySet())
        assertEquals("user", context.single()["role"])
        assertEquals("[引用你的消息：周末去哪里？]\n这里\n[图片中看到的内容：公园]\n下午", context.single()["content"])
    }

    @Test fun sharedMemoriesKeepRecentEntriesButNeverDisplaceThePrivateQuestion() {
        val memories = "群聊「周末」· 小璨：" + "旧".repeat(700) + "\n群聊「周末」· 白夜：最新的约定"
        fun request(body: String) = requestHistory(emptyList(), listOf(input("a", body, 1)), emptyList(),
            emptySet(), memories).single().getValue("content")
        assertTrue(request("我们约在哪？").contains("白夜：最新的约定"))
        val longQuestion = "问".repeat(2700) + "最后的问题"
        assertEquals(longQuestion, request(longQuestion))
    }

    @Test fun unequalInputsThatFitAreKeptInFull() {
        val rows = listOf(input("a", "字".repeat(2100) + "周六", 1), input("b", "还是周日", 2))
        val body = requestHistory(emptyList(), rows, emptyList(), emptySet()).single().getValue("content")
        assertEquals(rows.first().content + "\n还是周日", body)
    }

    @Test fun oversizedBurstRetainsTheCorrectionAndNeverSplitsASurrogatePair() {
        val rows = listOf(input("a", "字".repeat(1498) + "\uD840\uDC00" + "字".repeat(2000), 1), input("b", "改成明天", 2))
        val body = requestHistory(emptyList(), rows, emptyList(), emptySet()).single().getValue("content")
        assertTrue(body.endsWith("\n改成明天"))
        assertFalse(body.substringBefore('\n').last().isHighSurrogate())
        assertTrue(ConversationContextBuilder.estimateTokens(body) <= 3000)
    }

    @Test fun segmentationPreservesMarkdownAndCapsParagraphsWithoutDroppingTheEnd() {
        assertEquals(listOf("第一段", "第二段"), dialogueBubbles("第一段\r\n\n第二段"))
        val markdown = "列表\n- 甲\n- 乙"
        assertEquals(listOf(markdown), dialogueBubbles(markdown))
        val paragraphs = (1..10).joinToString("\n") { "第${it}段" }
        val result = dialogueBubbles(paragraphs)
        assertEquals(6, result.size)
        assertEquals(paragraphs, result.joinToString("\n"))
    }
}
