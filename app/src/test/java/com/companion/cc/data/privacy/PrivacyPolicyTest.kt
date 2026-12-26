package com.companion.cc.data.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationContentPolicyTest {
    @Test
    fun visibleModeKeepsCompanionAndMessageContent() {
        val content = NotificationContentPolicy.incomingReply(
            companionName = "小璨",
            content = "今天也很想你",
            hideSensitive = false
        )

        assertEquals("小璨", content.title)
        assertEquals("今天也很想你", content.text)
        assertFalse(content.hideSensitive)
    }

    @Test
    fun hiddenModeRemovesCompanionAndMessageContent() {
        val content = NotificationContentPolicy.incomingReply(
            companionName = "小璨",
            content = "今天也很想你",
            hideSensitive = true
        )

        assertEquals(NotificationContentPolicy.HIDDEN_TITLE, content.title)
        assertFalse(content.title.contains("小璨"))
        assertFalse(content.text.contains("今天也很想你"))
        assertTrue(content.hideSensitive)
    }

    @Test
    fun hiddenModeRemovesMemoryCountsAndDays() {
        val review = NotificationContentPolicy.memoryReview(12, 3, hideSensitive = true)
        val inbox = NotificationContentPolicy.memoryInbox(9, hideSensitive = true)

        assertFalse(review.text.contains("12"))
        assertFalse(review.text.contains("3天"))
        assertFalse(inbox.text.contains("9"))
        assertTrue(review.hideSensitive)
        assertTrue(inbox.hideSensitive)
    }

    @Test
    fun visibleReminderAsksBeforeSavingAndShowsTheCount() {
        val review = NotificationContentPolicy.memoryReview(12, 3, hideSensitive = false)
        val inbox = NotificationContentPolicy.memoryInbox(9, hideSensitive = false)

        assertEquals("记忆回顾 📖", review.title)
        assertEquals("3天前你和小璨聊了 12 条消息", review.text)
        assertEquals("要记住吗？", inbox.title)
        assertTrue(inbox.text.contains("9 条"))
    }

    @Test
    fun proactiveNotificationsFollowTheSamePolicy() {
        val hidden = NotificationContentPolicy.proactive("小璨", "晚安", hideSensitive = true)
        val visible = NotificationContentPolicy.proactive("小璨", "晚安", hideSensitive = false)

        assertEquals(NotificationContentPolicy.HIDDEN_MESSAGE_TEXT, hidden.text)
        assertEquals("晚安", visible.text)
    }
}

class AppLockPolicyTest {
    @Test
    fun appLockCannotBeEnabledWithoutSecureDevice() {
        assertFalse(AppLockPolicy.canEnable(deviceSecure = false))
        assertTrue(AppLockPolicy.canEnable(deviceSecure = true))
    }

    @Test
    fun biometricRequestFallsBackToDeviceCredential() {
        assertEquals(
            AppLockMethod.BIOMETRIC_OR_DEVICE,
            AppLockPolicy.usableMethod(
                requested = AppLockMethod.BIOMETRIC_OR_DEVICE,
                deviceSecure = true,
                biometricAvailable = true
            )
        )
        assertEquals(
            AppLockMethod.DEVICE_CREDENTIAL,
            AppLockPolicy.usableMethod(
                requested = AppLockMethod.BIOMETRIC_OR_DEVICE,
                deviceSecure = true,
                biometricAvailable = false
            )
        )
        assertNull(
            AppLockPolicy.usableMethod(
                requested = AppLockMethod.BIOMETRIC_OR_DEVICE,
                deviceSecure = false,
                biometricAvailable = true
            )
        )
    }

    @Test
    fun reLockOnStopSkipsConfigurationChangeOnly() {
        assertTrue(AppLockPolicy.shouldRelockOnStop(lockEnabled = true, isChangingConfigurations = false))
        assertFalse(AppLockPolicy.shouldRelockOnStop(lockEnabled = true, isChangingConfigurations = true))
        assertFalse(AppLockPolicy.shouldRelockOnStop(lockEnabled = false, isChangingConfigurations = false))
    }
}