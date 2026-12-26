package com.companion.cc.data.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.privacy.PrivacyPreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Periodic local snapshot (24h). Local-only, encrypted with the device key by
 * default. Disabled in preferences means the worker is a no-op.
 */
@HiltWorker
class LocalBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val preferences: PrivacyPreferences,
    private val manager: LocalBackupManager
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        if (!preferences.periodicBackupEnabled.value) return Result.success()
        return try {
            manager.backupNow()
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: BackupException) {
            retryOrFail()
        } catch (error: IOException) {
            Result.retry()
        } catch (error: Exception) {
            retryOrFail()
        }
    }

    private fun retryOrFail(): Result =
        if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()

    private companion object {
        const val MAX_RETRIES = 3
    }
}