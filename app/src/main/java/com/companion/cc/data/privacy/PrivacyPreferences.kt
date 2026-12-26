package com.companion.cc.data.privacy

import android.content.Context
import com.companion.cc.util.NotificationHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Device-wide privacy controls. Notification delivery also reads them before UI startup. */
@Singleton
class PrivacyPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _appLockEnabled = MutableStateFlow(prefs.getBoolean(KEY_APP_LOCK_ENABLED, false))
    val appLockEnabled: StateFlow<Boolean> = _appLockEnabled.asStateFlow()

    private val _appLockMethod = MutableStateFlow(readMethod())
    val appLockMethod: StateFlow<AppLockMethod> = _appLockMethod.asStateFlow()

    private val _hideNotificationContent =
        MutableStateFlow(prefs.getBoolean(KEY_HIDE_NOTIFICATION_CONTENT, true))
    val hideNotificationContent: StateFlow<Boolean> = _hideNotificationContent.asStateFlow()

    private val _periodicBackupEnabled =
        MutableStateFlow(prefs.getBoolean(KEY_PERIODIC_BACKUP_ENABLED, false))
    val periodicBackupEnabled: StateFlow<Boolean> = _periodicBackupEnabled.asStateFlow()

    private val _lastBackupAt = MutableStateFlow(prefs.getLong(KEY_LAST_BACKUP_AT, 0L))
    val lastBackupAt: StateFlow<Long> = _lastBackupAt.asStateFlow()

    private val _lastBackupError = MutableStateFlow(prefs.getString(KEY_LAST_BACKUP_ERROR, null))
    val lastBackupError: StateFlow<String?> = _lastBackupError.asStateFlow()

    fun setAppLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
        _appLockEnabled.value = enabled
    }

    fun setAppLockMethod(method: AppLockMethod) {
        prefs.edit().putString(KEY_APP_LOCK_METHOD, method.name).apply()
        _appLockMethod.value = method
    }

    fun setHideNotificationContent(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_NOTIFICATION_CONTENT, hidden).apply()
        _hideNotificationContent.value = hidden
        if (hidden) NotificationHelper.clearNotifications(appContext)
    }

    fun setPeriodicBackupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PERIODIC_BACKUP_ENABLED, enabled).apply()
        _periodicBackupEnabled.value = enabled
    }

    fun recordBackupResult(completedAt: Long, error: String?) {
        val editor = prefs.edit().putString(KEY_LAST_BACKUP_ERROR, error)
        if (error == null) editor.putLong(KEY_LAST_BACKUP_AT, completedAt)
        editor.apply()
        if (error == null) _lastBackupAt.value = completedAt
        _lastBackupError.value = error
    }

    private fun readMethod(): AppLockMethod {
        val stored = prefs.getString(KEY_APP_LOCK_METHOD, null)
        return AppLockMethod.entries.firstOrNull { it.name == stored }
            ?: AppLockMethod.BIOMETRIC_OR_DEVICE
    }

    companion object {
        const val PREFS_NAME = "sylora_privacy"

        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_APP_LOCK_METHOD = "app_lock_method"
        private const val KEY_HIDE_NOTIFICATION_CONTENT = "hide_notification_content"

        private const val KEY_PERIODIC_BACKUP_ENABLED = "periodic_backup_enabled"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LAST_BACKUP_ERROR = "last_backup_error"

        fun isNotificationContentHidden(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HIDE_NOTIFICATION_CONTENT, true)

        fun isAppLockEnabled(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_APP_LOCK_ENABLED, false)
    }
}