package com.companion.cc.domain.character

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.companion.cc.domain.identity.CurrentUserProvider
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CharacterCleanupWorkerTest {
    private lateinit var currentUserProvider: CurrentUserProvider
    private lateinit var processor: CharacterCleanupProcessor

    @Before
    fun setUp() {
        currentUserProvider = mock()
        processor = mock()
        whenever(currentUserProvider.userId).thenReturn(emptyFlow())
    }

    @Test
    fun successfulProcessorResultCompletesWorker() = runTest {
        whenever(currentUserProvider.requireUserId()).thenReturn("user-1")
        // The default timestamp is evaluated separately when the worker actually runs.
        whenever(processor.processPending(eq("user-1"), any())).thenReturn(
            CharacterCleanupResult(processedCount = 1, failedCount = 0)
        )

        val result = buildWorker().startWork().get()

        assertEquals(ListenableWorker.Result.success(), result)
        verify(processor).processPending(eq("user-1"), any())
    }

    @Test
    fun failedProcessorResultRequestsRetry() = runTest {
        whenever(currentUserProvider.requireUserId()).thenReturn("user-1")
        whenever(processor.processPending(eq("user-1"), any())).thenReturn(
            CharacterCleanupResult(processedCount = 1, failedCount = 1)
        )

        val result = buildWorker().startWork().get()

        assertEquals(ListenableWorker.Result.retry(), result)
        verify(processor).processPending(eq("user-1"), any())
    }

    @Test
    fun providerFailureRequestsRetry() = runTest {
        whenever(currentUserProvider.requireUserId())
            .thenThrow(IllegalStateException("missing user"))

        val result = buildWorker().startWork().get()

        assertEquals(ListenableWorker.Result.retry(), result)
        verifyNoInteractions(processor)
    }

    private fun buildWorker(): CharacterCleanupWorker =
        TestListenableWorkerBuilder<CharacterCleanupWorker>(
            RuntimeEnvironment.getApplication()
        )
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters
                ): ListenableWorker? = CharacterCleanupWorker(
                    appContext,
                    workerParameters,
                    currentUserProvider,
                    processor
                )
            })
            .setId(UUID.randomUUID())
            .build()
}
