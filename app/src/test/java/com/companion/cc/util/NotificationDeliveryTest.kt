package com.companion.cc.util

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.privacy.PrivacyPreferences
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class NotificationDeliveryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val settings = mock<SettingsManager>()
    private val privacy = PrivacyPreferences(context)
    private val scope = "user:owner:companion:muse"

    @Before fun setUp() = runBlocking<Unit> {
        NotificationHelper.createNotificationChannel(context)
        whenever(settings.isNotificationEnabled()).thenReturn(true)
        whenever(settings.quietHours()).thenReturn(22 to 8)
    }

    private suspend fun remind(hour: Int) {
        val time = LocalDateTime.of(2026, 2, 10, hour, 0).atZone(ZoneId.systemDefault())
        NotificationHelper.sendMemoryInboxNotification(context, settings, scope, 7, now = time.toInstant().toEpochMilli())
    }

    @Test fun optOutAndQuietHoursNeverConsumeTheInboxCooldown() = runBlocking {
        remind(7)
        assertTrue(manager.activeNotifications.isEmpty())
        whenever(settings.isNotificationEnabled()).thenReturn(false)
        remind(8)
        assertTrue(manager.activeNotifications.isEmpty())
        whenever(settings.isNotificationEnabled()).thenReturn(true)
        remind(9)
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        remind(10)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun hidingContentClearsVisiblePreviewsAndRedactsSubsequentPosts() = runBlocking {
        privacy.setHideNotificationContent(false)
        remind(10)
        val visible = manager.activeNotifications.single().notification
        assertTrue(visible.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("7 条"))
        privacy.setHideNotificationContent(true)
        assertTrue(manager.activeNotifications.isEmpty())
        NotificationHelper.sendMemoryInboxNotification(context, settings, scope, 7, cooldownMs = 0,
            now = LocalDateTime.of(2026, 2, 10, 11, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        val hidden = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_SECRET, hidden.visibility)
        assertFalse(hidden.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("7 条"))
    }

    @Test fun failureDoesNotReplaceTheLastVerifiedBackupTime() {
        privacy.recordBackupResult(100L, null)
        privacy.recordBackupResult(200L, "无法写入")
        val reloaded = PrivacyPreferences(context)
        assertEquals(100L, reloaded.lastBackupAt.value)
        assertEquals("无法写入", reloaded.lastBackupError.value)
    }
}
