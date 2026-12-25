package com.companion.cc

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterCleanupProcessor
import com.companion.cc.domain.character.CharacterCleanupWorker
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.message.ProactiveMessageWorker
import com.companion.cc.domain.memory.NarrativeEvolutionWorker
import com.companion.cc.domain.memory.ReflectionWorker
import com.companion.cc.util.NotificationHelper
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class CCApplication : Application(), Configuration.Provider {
    @Inject lateinit var currentUserProvider: CurrentUserProvider
    @Inject lateinit var settingsManager: SettingsManager
    @Inject lateinit var cleanupProcessor: CharacterCleanupProcessor
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var localInference: Lazy<LocalInferenceEngine>
    @Inject lateinit var backupScheduler: Lazy<com.companion.cc.data.backup.LocalBackupScheduler>

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            runCatching { settingsManager.primeCaches() }
        }
        NotificationHelper.createNotificationChannel(this)
        applicationScope.launch {
            enqueueCleanupWork()
            enqueueProactiveWork()
            enqueueReflectionWork()
            enqueueNarrativeEvolutionWork()
            backupScheduler.get().sync()
        }
        applicationScope.launch {
            runCatching { currentUserProvider.requireUserId() }
                .getOrNull()
                ?.let { userId -> cleanupProcessor.processPending(userId) }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Includes RUNNING_CRITICAL, UI_HIDDEN and all background pressure levels.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseLocalModel()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseLocalModel()
    }

    private fun releaseLocalModel() {
        // Off the main thread; unload waits for any in-flight generation to finish.
        applicationScope.launch { localInference.get().unload() }
    }

    private fun enqueueCleanupWork() {
        val request = OneTimeWorkRequestBuilder<CharacterCleanupWorker>()
            .setConstraints(Constraints.Builder().build())
            .setInitialDelay(CLEANUP_INITIAL_DELAY_MINUTES, TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                CLEANUP_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .build()

        WorkManager.getInstance(this).enqueueUniqueWork(
            CLEANUP_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    private fun enqueueProactiveWork() {
        // V9PM 主动消息：15min 粒度周期检查（时段窗口/静默/频率门控在 Worker 内）
        val request = PeriodicWorkRequestBuilder<ProactiveMessageWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            PROACTIVE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun enqueueReflectionWork() {
        val request = PeriodicWorkRequestBuilder<ReflectionWorker>(15, TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                15,
                TimeUnit.MINUTES
            )
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            REFLECTION_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun enqueueNarrativeEvolutionWork() {
        // V9PM 深度②：每日叙事自演化（无新对话时 Worker 内部快速空转）
        val request = PeriodicWorkRequestBuilder<NarrativeEvolutionWorker>(24, TimeUnit.HOURS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            NARRATIVE_EVOLUTION_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private companion object {
        const val CLEANUP_WORK_NAME = "character-cleanup"
        const val CLEANUP_INITIAL_DELAY_MINUTES = 15L
        const val CLEANUP_BACKOFF_MINUTES = 15L
        const val PROACTIVE_WORK_NAME = "proactive-message"
        const val REFLECTION_WORK_NAME = "memory-reflection"
        const val NARRATIVE_EVOLUTION_WORK_NAME = "narrative-evolution"
    }
}
