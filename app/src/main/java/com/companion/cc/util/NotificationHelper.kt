package com.companion.cc.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.annotation.SuppressLint
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.companion.cc.MainActivity
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.privacy.NotificationContentPolicy
import com.companion.cc.data.privacy.PrivacyPreferences
import com.companion.cc.domain.memory.MemoryInboxNotificationPolicy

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

    /**
     * V9PM 主动消息通知（文案=消息内容本身，像微信）
     */
    @SuppressLint("NotificationPermission")
    fun sendProactiveMessageNotification(
        context: Context,
        companionName: String,
        content: String,
        companionId: String? = null
    ) {
        if (!SettingsManager.isNotificationPrefEnabled()) return
        if (isAppInForeground(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            companionId?.takeIf { it.isNotBlank() }?.let { putExtra("open_companion_id", it) }
        }
        val notificationId = notificationIdFor(PROACTIVE_ID_BASE, companionId)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = NotificationContentPolicy.proactive(
            companionName = companionName,
            content = content,
            hideSensitive = PrivacyPreferences.isNotificationContentHidden(context)
        )
        val builder = NotificationCompat.Builder(context, PROACTIVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(text.title)
            .setContentText(text.text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(
                if (text.hideSensitive) {
                    NotificationCompat.VISIBILITY_SECRET
                } else {
                    NotificationCompat.VISIBILITY_PRIVATE
                }
            )
        if (!text.hideSensitive) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(text.text))
        }
        val notification = builder.build()
        if (!canPostNotifications(context)) return
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
    }

    /** Shows a completed reply only when the user has left the app. */
    @SuppressLint("NotificationPermission")
    fun sendIncomingReplyNotification(
        context: Context,
        companionName: String,
        content: String,
        companionId: String
    ) {
        if (!SettingsManager.isNotificationPrefEnabled()) return
        if (isAppInForeground(context) || !canPostNotifications(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("open_companion_id", companionId)
        }
        val notificationId = notificationIdFor(REPLY_ID_BASE, companionId)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = NotificationContentPolicy.incomingReply(
            companionName = companionName,
            content = content,
            hideSensitive = PrivacyPreferences.isNotificationContentHidden(context)
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(text.title)
            .setContentText(text.text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(
                if (text.hideSensitive) {
                    NotificationCompat.VISIBILITY_SECRET
                } else {
                    NotificationCompat.VISIBILITY_PRIVATE
                }
            )
        if (!text.hideSensitive) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(text.text))
        }
        val notification = builder.build()

        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.notify(notificationId, notification)
    }

    /**
     * 发送记忆回顾通知
     */
    @SuppressLint("NotificationPermission")
    fun sendMemoryReviewNotification(context: Context, memoryCount: Int, daysAgo: Int) {
        // V7 设置页通知开关门控
        if (!SettingsManager.isNotificationPrefEnabled()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val text = NotificationContentPolicy.memoryReview(
            memoryCount = memoryCount,
            daysAgo = daysAgo,
            hideSensitive = PrivacyPreferences.isNotificationContentHidden(context)
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(text.title)
            .setContentText(text.text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(
                if (text.hideSensitive) {
                    NotificationCompat.VISIBILITY_SECRET
                } else {
                    NotificationCompat.VISIBILITY_PRIVATE
                }
            )
            .build()

        if (!canPostNotifications(context)) return
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(1002, notification)
    }

    /** Summarizes the inbox without exposing candidate text or evidence in a notification. */
    @SuppressLint("NotificationPermission")
    fun sendMemoryInboxNotification(
        context: Context,
        scopeKey: String,
        pendingCount: Int,
        threshold: Int = MemoryInboxNotificationPolicy.DEFAULT_THRESHOLD,
        cooldownMs: Long = MemoryInboxNotificationPolicy.DEFAULT_COOLDOWN_MS,
        now: Long = System.currentTimeMillis()
    ) {
        if (!SettingsManager.isNotificationPrefEnabled()) return
        val preferences = context.getSharedPreferences("memory_inbox_notifications", Context.MODE_PRIVATE)
        val key = "last:$scopeKey"
        val lastNotifiedAt = preferences.getLong(key, 0L)
        if (!MemoryInboxNotificationPolicy.shouldNotify(pendingCount, now, lastNotifiedAt, threshold, cooldownMs)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("open_memory_inbox", true)
            putExtra("memory_inbox_companion_id", scopeKey.substringAfter("companion:", ""))
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1004,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = NotificationContentPolicy.memoryInbox(
            pendingCount = pendingCount,
            hideSensitive = PrivacyPreferences.isNotificationContentHidden(context)
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(text.title)
            .setContentText(text.text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVisibility(
                if (text.hideSensitive) {
                    NotificationCompat.VISIBILITY_SECRET
                } else {
                    NotificationCompat.VISIBILITY_PRIVATE
                }
            )
            .build()

        if (!canPostNotifications(context)) return
        context.getSystemService(Context.NOTIFICATION_SERVICE)
            ?.let { (it as NotificationManager).notify(1004, notification) }
        preferences.edit().putLong(key, now).apply()
    }

    private const val PROACTIVE_ID_BASE = 2_000
    private const val REPLY_ID_BASE = 3_000

    /** Keeps notifications from different companions from overwriting each other. */
    private fun notificationIdFor(base: Int, key: String?): Int =
        if (key.isNullOrBlank()) base else base + (key.hashCode() and 0x1FF)

    internal fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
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
