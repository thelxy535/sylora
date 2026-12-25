package com.companion.cc.domain.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryInboxNotificationPolicyTest {
    @Test
    fun `first reminder waits for enough items and a backlog never bypasses cooldown`() {
        assertFalse(MemoryInboxNotificationPolicy.shouldNotify(1, now = 86_400_001, lastNotifiedAt = 0))
        assertTrue(MemoryInboxNotificationPolicy.shouldNotify(3, now = 100, lastNotifiedAt = 0))
        assertFalse(MemoryInboxNotificationPolicy.shouldNotify(10, now = 86_400_099, lastNotifiedAt = 100))
        assertTrue(MemoryInboxNotificationPolicy.shouldNotify(3, now = 86_400_100, lastNotifiedAt = 100))
        assertFalse(MemoryInboxNotificationPolicy.shouldNotify(2, now = 86_400_101, lastNotifiedAt = 100))
    }

    @Test fun `quiet reminders need five items and three days`() {
        val quiet = MemoryCapturePreference.LOW_DISTURBANCE
        fun notify(count: Int, elapsed: Long) = MemoryInboxNotificationPolicy.shouldNotify(
            count, 100 + elapsed, 100, quiet.notificationThreshold, quiet.notificationCooldownMs
        )
        assertFalse(notify(4, 259_200_000))
        assertFalse(notify(5, 259_199_999))
        assertTrue(notify(5, 259_200_000))
    }
}
