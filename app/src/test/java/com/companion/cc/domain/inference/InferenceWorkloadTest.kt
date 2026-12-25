package com.companion.cc.domain.inference

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class InferenceWorkloadTest {
    @Test fun cancelledAndFailedJobsReleaseOnlyTheirOwnRenderingLimit() = runBlocking {
        val load = InferenceWorkload()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            load.duringGeneration { awaitCancellation() }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            load.duringGeneration { awaitCancellation() }
        }
        first.cancelAndJoin()
        assertEquals(1, load.sessions.value)
        val failure = runCatching { load.duringGeneration<Unit> { error("prefill failed") } }
        assertEquals("prefill failed", failure.exceptionOrNull()?.message)
        assertEquals(1, load.sessions.value)
        second.cancelAndJoin()
        assertEquals(0, load.sessions.value)
        assertEquals(1, load.duringGeneration { load.sessions.value })
        assertEquals(0, load.sessions.value)
    }
}
