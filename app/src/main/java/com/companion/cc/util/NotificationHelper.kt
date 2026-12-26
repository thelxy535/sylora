package com.companion.cc.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings
import android.widget.Toast
import android.annotation.SuppressLint
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.companion.cc.MainActivity
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.privacy.NotificationContentPolicy
import com.companion.cc.data.privacy.NotificationText
import com.companion.cc.data.privacy.PrivacyPreferences
import com.companion.cc.domain.memory.MemoryInboxNotificationPolicy
import com.companion.cc.domain.message.ProactiveEngine
import java.time.Instant
import java.time.ZoneId

/**
 * 通知管理器
 * 负责发送各种类型的通知
 */
object NotificationHelper {

    private const val CHANNEL_ID = "cc_switch_chat_v2"
    private const val CHANNEL_NAME = "弦曜消息"
    private const val CHANNEL_DESCRIPTION = "角色回复、主动联系和记忆提醒"
    private const val PROACTIVE_CHANNEL_ID = "cc_switch_proactive_v1"
    private const val PROACTIVE_CHANNEL_NAME = "主动消息"
    private const val PROACTIVE_CHANNEL_DESCRIPTION = "TA 想找你说话时的低打扰提醒"

    /**
     * 创建通知渠道（Android 8.0+）
     */
    fun createNotificationChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = CHANNEL_DESCRIPTION
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 100, 180)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
        // 主动消息不抢占注意力：无声、无振动、不弹横幅。
        notificationManager.createNotificationChannel(
            NotificationChannel(
                PROACTIVE_CHANNEL_ID,
                PROACTIVE_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = PROACTIVE_CHANNEL_DESCRIPTION
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    suspend fun sendProactiveMessageNotification(
        context: Context,
        settings: SettingsManager,
        companionName: String,
        content: String,
        companionId: String
    ) {
        if (isAppInForeground(context)) return
        post(context, settings, notificationIdFor(PROACTIVE_ID_BASE, companionId), PROACTIVE_CHANNEL_ID,
            "open_companion_id", companionId) { hidden ->
            NotificationContentPolicy.proactive(companionName, content, hidden)
        }
    }

    /** Quiet hours never block a reply to a conversation the user initiated. */
    suspend fun sendIncomingReplyNotification(
        context: Context,
        settings: SettingsManager,
        companionName: String,
        content: String,
        companionId: String
    ) {
        if (isAppInForeground(context)) return
        post(context, settings, notificationIdFor(REPLY_ID_BASE, companionId), CHANNEL_ID,
            "open_companion_id", companionId) { hidden ->
            NotificationContentPolicy.incomingReply(companionName, content, hidden)
        }
    }

    suspend fun sendMemoryInboxNotification(
        context: Context,
        settings: SettingsManager,
        scopeKey: String,
        pendingCount: Int,
        threshold: Int = MemoryInboxNotificationPolicy.DEFAULT_THRESHOLD,
        cooldownMs: Long = MemoryInboxNotificationPolicy.DEFAULT_COOLDOWN_MS,
        now: Long = System.currentTimeMillis()
    ) {
        val preferences = context.getSharedPreferences("memory_inbox_notifications", Context.MODE_PRIVATE)
        val key = "last:$scopeKey"
        val lastNotifiedAt = preferences.getLong(key, 0L)
        if (!MemoryInboxNotificationPolicy.shouldNotify(pendingCount, now, lastNotifiedAt, threshold, cooldownMs)) return
        val posted = post(context, settings, notificationIdFor(INBOX_ID_BASE, scopeKey), CHANNEL_ID,
            "memory_inbox_companion_id", scopeKey.substringAfter("companion:", ""), reminderAt = now) { hidden ->
            NotificationContentPolicy.memoryInbox(pendingCount, hidden)
        }
        if (posted) preferences.edit().putLong(key, now).apply()
    }

    // Invalidates a delivery suspended in DataStore while the user disables notifications.
    @Volatile private var generation = 0L

    @Synchronized
    internal fun clearNotifications(context: Context) {
        generation++
        manager(context).cancelAll()
    }

    @SuppressLint("NotificationPermission")
    private suspend inline fun post(
        context: Context,
        settings: SettingsManager,
        id: Int,
        channel: String,
        destination: String,
        companionId: String,
        reminderAt: Long? = null,
        render: (Boolean) -> NotificationText
    ): Boolean {
        val beforeRead = generation
        if (!settings.isNotificationEnabled() || !canPostNotifications(context)) return false
        if (reminderAt != null) {
            val (start, end) = settings.quietHours()
            val hour = Instant.ofEpochMilli(reminderAt).atZone(ZoneId.systemDefault()).hour
            if (ProactiveEngine.isInQuietHours(hour.toDouble(), start, end)) return false
        }
        val manager = manager(context)
        if (!manager.areNotificationsEnabled() || !manager.enabled(channel)) return false
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(destination, companionId)
        }
        val pendingIntent = PendingIntent.getActivity(context, id, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        synchronized(this) {
            if (generation != beforeRead) return false
            val text = render(PrivacyPreferences.isNotificationContentHidden(context))
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(text.title)
                .setContentText(text.text)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setVisibility(if (text.hideSensitive) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
            if (destination == "open_companion_id") {
                builder.setCategory(NotificationCompat.CATEGORY_MESSAGE)
                if (channel == PROACTIVE_CHANNEL_ID) builder.setSilent(true).setPriority(NotificationCompat.PRIORITY_LOW)
                else builder.setPriority(NotificationCompat.PRIORITY_HIGH)
                if (!text.hideSensitive) builder.setStyle(NotificationCompat.BigTextStyle().bigText(text.text))
            }
            try {
                manager.notify(id, builder.build())
            } catch (_: SecurityException) {
                // Permission may have been revoked between the check and the binder call.
                return false
            }
        }
        return true
    }

    private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun NotificationManager.enabled(id: String): Boolean =
        (getNotificationChannel(id)?.importance ?: NotificationManager.IMPORTANCE_NONE) != NotificationManager.IMPORTANCE_NONE

    internal fun areAllChannelsEnabled(context: Context): Boolean = canPostNotifications(context) &&
        manager(context).run { areNotificationsEnabled() && enabled(CHANNEL_ID) && enabled(PROACTIVE_CHANNEL_ID) }

    internal fun openNotificationSettings(context: Context, sound: Boolean = false) {
        val intent = Intent(if (sound) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (sound) intent.putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "请在系统设置中打开弦曜的通知设置", Toast.LENGTH_SHORT).show()
        }
    }

    private const val PROACTIVE_ID_BASE = 2_000
    private const val REPLY_ID_BASE = 3_000
    private const val INBOX_ID_BASE = 4_000

    /** Keeps notifications from different companions from overwriting each other. */
    private fun notificationIdFor(base: Int, key: String?): Int =
        if (key.isNullOrBlank()) base else base + (key.hashCode() and 0x1FF)

    internal fun canPostNotifications(context: Context): Boolean =
        !NotificationPermissionPolicy.requiresRuntimePermission() ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun isAppInForeground(context: Context): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.runningAppProcesses
            ?.any { process ->
                process.processName == context.packageName &&
                    process.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            } == true
}
