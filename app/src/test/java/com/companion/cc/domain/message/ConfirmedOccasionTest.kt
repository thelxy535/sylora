package com.companion.cc.domain.message

import com.companion.cc.data.local.dao.MemoryEvidenceDao
import com.companion.cc.data.local.dao.MemoryNodeDao
import com.companion.cc.data.local.dao.MemorySourceDao
import com.companion.cc.data.local.dao.MemoryVersionDao
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MemoryEvidenceEntity
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.data.local.entity.MemoryVersionEntity
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class ConfirmedOccasionTest {
    private val now = ZonedDateTime.parse("2027-01-01T10:00:00+08:00")
    private val today = now.toLocalDate()

    @Test fun `only explicit dated personal plans on their own day qualify`() {
        val source = today.minusDays(1)
        assertEquals("考试", ConfirmedOccasion.topicOn("我明天有考试。", source, today))
        assertEquals("面试", ConfirmedOccasion.topicOn("我2027-01-01要参加面试", source, today))
        for (text in listOf("他明天有考试", "我明天没有考试", "我明天有考试吗？", "我后天有考试", "我今天参加比赛", "我明天要去医院")) {
            assertNull(text, ConfirmedOccasion.topicOn(text, source, today))
        }
    }

    @Test fun `confirmed source is scoped current and visible and never leaks its raw wording`() = runTest {
        val db = mock<AppDatabase>()
        val nodes = mock<MemoryNodeDao>()
        val versions = mock<MemoryVersionDao>()
        val evidence = mock<MemoryEvidenceDao>()
        val sources = mock<MemorySourceDao>()
        whenever(db.memoryNodeDao()).thenReturn(nodes)
        whenever(db.memoryVersionDao()).thenReturn(versions)
        whenever(db.memoryEvidenceDao()).thenReturn(evidence)
        whenever(db.memorySourceDao()).thenReturn(sources)
        val scope = MemoryScopeKey.forCharacter("u", "c")
        val ms = now.toInstant().toEpochMilli()
        val text = "我明天有考试"
        val node = MemoryNodeEntity("n", scope, "event", "user", "user", "考试", text, validFrom = 1, createdAt = 1, updatedAt = 1)
        val version = MemoryVersionEntity("n", 1, "event", "考试", text, 50, 1.0, 1, null, "accepted", "user", 1)
        whenever(nodes.findActiveByKind(any(), any(), eq(ms), eq(12))).thenReturn(emptyList())
        whenever(nodes.findActiveByKind(scope, "event", ms, 12)).thenReturn(listOf(node))
        whenever(versions.findForNodeInScope(scope, "n")).thenReturn(listOf(version))
        whenever(evidence.findForNodeInScope(scope, "n")).thenReturn(listOf(MemoryEvidenceEntity("n", "s", createdAt = 1)))
        val source = MemorySourceEntity("s", scope, "m", "user: $text", "message", ms - 24 * HOUR_MS, "hash", ms)
        whenever(sources.findByIdForScope(scope, "s")).thenReturn(source)
        val note = requireNotNull(ConfirmedOccasion.find(db, "u", "c", now))
        assertTrue("考试" in note.encouragement("muse") && text !in note.encouragement("muse"))
        assertNull(ConfirmedOccasion.find(db, "other", "c", now))
        assertNull(ConfirmedOccasion.find(db, "u", "other", now))
        for (invalid in listOf(node.copy(status = "do_not_recall"), node.copy(validUntil = ms), node.copy(subjectRole = "assistant"))) {
            assertFalse(db.confirmedByUser(invalid, scope, ms))
        }
        whenever(sources.findByIdForScope(scope, "s")).thenReturn(source.copy(contentSnapshot = "assistant: $text"), source)
        assertNull(ConfirmedOccasion.find(db, "u", "c", now))
        assertEquals(note, ConfirmedOccasion.find(db, "u", "c", now))
        whenever(versions.findForNodeInScope(scope, "n")).thenReturn(listOf(version.copy(actor = "policy:auto-capture")))
        assertNull(ConfirmedOccasion.find(db, "u", "c", now))
    }

    @Test fun `a reason may tip the balance but cannot override quiet hours conflict or silence`() {
        fun decide(confirmed: Boolean, hour: Double = 14.0, stage: String = "熟悉") = ProactiveEngine.decide(
            TemperamentProfile(), EmotionalState.default(), 6 * HOUR_MS, hour,
            innerState = InnerState(relationshipStage = stage), confirmedOccasion = confirmed
        ).shouldReachOut
        assertFalse(decide(false))
        assertTrue(decide(true))
        assertFalse(decide(true, 22.0))
        assertFalse(decide(true, stage = "需要修复"))
        val user = Message("u", "u", "c", MessageRole.USER, "别打扰我", 1)
        val reply = user.copy(id = "a", role = MessageRole.ASSISTANT, content = "好。", timestamp = 2)
        val thanks = user.copy(content = "谢谢", timestamp = 3)
        assertNull(ProactiveInteraction.from(listOf(user, reply, thanks, reply.copy(timestamp = 4))))
        assertNull(ProactiveInteraction.from(listOf(thanks, reply.copy(timestamp = 4, content = "想聊吗～"))))
        assertNull(ProactiveInteraction.from(listOf(thanks, reply.copy(timestamp = 4), reply.copy(timestamp = 5, origin = "proactive"))))
    }
}
