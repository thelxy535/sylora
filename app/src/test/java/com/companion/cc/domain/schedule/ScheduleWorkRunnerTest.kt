package com.companion.cc.domain.schedule

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.entity.ScheduleEntity
import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import java.time.ZonedDateTime
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class ScheduleWorkRunnerTest {
    @Test fun `a quiet window defers without fulfillment and revoked consent never counts as sent`() = runBlocking {
        val due = ScheduleEntity("s", "u", "c", "【承诺】提醒", "ONCE", 1, createdAt = 1, updatedAt = 1)
        suspend fun run(result: ScheduleDelivery) = ScheduleWorkRunner({ listOf(due) }, { result }).run(2)
        assertEquals(ScheduleWorkResult.RETRY, run(ScheduleDelivery.DEFER))
        assertEquals(ScheduleWorkResult.SUCCESS, run(ScheduleDelivery.INVALIDATED))
        assertEquals(null, due.afterDelivery(ScheduleDelivery.DEFER, 2))
        assertEquals(null, due.afterDelivery(ScheduleDelivery.INVALIDATED, 2))
        assertEquals("MISSED", due.afterDelivery(ScheduleDelivery.MISSED, 2)?.status)
        assertEquals("REMINDED", due.afterDelivery(ScheduleDelivery.SENT, 2)?.status)
        assertEquals("COMPLETED", due.copy(prompt = "普通提醒").afterDelivery(ScheduleDelivery.SENT, 2)?.status)
    }

    @Test
    fun `advances recurring schedule instead of leaving it immediately due`() = runBlocking {
        val due = ScheduleEntity("s1", "u1", "c1", "hello", "DAILY", 1L, createdAt = 1L, updatedAt = 1L)
        val updated = due.afterDelivery(ScheduleDelivery.SENT, 2L)
        assertEquals(86_400_002L, updated?.nextRunAt)
        assertEquals("ACTIVE", updated?.status)
    }
    @Test
    fun `propagates cancellation instead of converting it to retry`() = runBlocking {
        val due = ScheduleEntity("s1", "u1", "c1", "hello", "ONCE", 1L, createdAt = 1L, updatedAt = 1L)
        val runner = ScheduleWorkRunner(
            loadDue = { listOf(due) },
            execute = { throw CancellationException("worker stopped") }
        )

        try {
            runner.run(now = 2L)
            fail("CancellationException should be propagated")
        } catch (error: CancellationException) {
            assertEquals("worker stopped", error.message)
        }
    }

    @Test fun `account switch quiet window mute and unanswered proactive notes block scheduled delivery`() = runBlocking {
        val now = ZonedDateTime.parse("2026-12-24T14:00:00Z")
        val at = now.toInstant().toEpochMilli()
        val due = ScheduleEntity("s", "u", "c", "【承诺】提醒", "ONCE", at, createdAt = 1, updatedAt = 1)
        val identity = mock<CurrentUserProvider>()
        val settings = mock<SettingsManager>()
        val messages = mock<MessageRepository>()
        val states = mock<InnerStateRepository>()
        val executor = ScheduleActionExecutor(mock(), mock(), mock(), messages, settings, identity, mock(), states, mock())
        val user = Message("1", "u", "c", MessageRole.USER, "好", 1)
        val reply = user.copy(id = "2", role = MessageRole.ASSISTANT, timestamp = 2)
        val chat = listOf(user, reply)
        whenever(identity.requireUserId()).thenReturn("other", "u")
        whenever(settings.isNotificationEnabled()).thenReturn(true)
        whenever(settings.isConversationMuted("u", "c")).thenReturn(true, false)
        whenever(settings.quietHours()).thenReturn(13 to 15, 22 to 8)
        whenever(states.load("u", "c")).thenReturn(InnerState())
        whenever(messages.getLatestMessagesOnce("u", "c", 16)).thenReturn(chat + reply.copy(origin = "proactive", timestamp = 3), chat)
        suspend fun block() = executor.blocked(due, CompanionRhythm(), now)
        assertEquals(ScheduleDelivery.DEFER, block())
        assertEquals(ScheduleDelivery.MISSED, block())
        assertEquals(ScheduleDelivery.DEFER, block())
        assertEquals(ScheduleDelivery.MISSED, block())
        assertEquals(null, block())
        assertEquals(ScheduleDelivery.MISSED, executor.blocked(due, CompanionRhythm(), now.plusDays(1)))
    }
}
