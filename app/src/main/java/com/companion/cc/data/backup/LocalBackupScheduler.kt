package com.companion.cc.data.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.companion.cc.data.privacy.PrivacyPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps WorkManager in sync with the "periodic local backup" toggle. Call
 * [sync] once from Application startup and whenever the toggle changes; it is
 * idempotent (unique work).
 */
@Singleton
class LocalBackupScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PrivacyPreferences
) {
    fun sync(): Operation {
        val workManager = WorkManager.getInstance(context)
        if (!preferences.periodicBackupEnabled.value) {
            return workManager.cancelUniqueWork(WORK_NAME)
        }
        val request = PeriodicWorkRequestBuilder<LocalBackupWorker>(
            INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .addTag(WORK_NAME)
            .build()
        return workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    companion object {
        const val WORK_NAME = "sylora-local-backup"
        const val INTERVAL_HOURS = 24L
    }
}