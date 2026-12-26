package com.companion.cc.ui.settings

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.domain.inference.LocalBenchmarkResult
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.model.LocalModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class LocalPerformanceViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun dismissingImmediatelyDoesNotLeaveTheNextModelStuckRunning() = runTest(main.dispatcher) {
        val engine = mock<LocalInferenceEngine>()
        val first = LocalModel("one", "first", "one.gguf", 10, "one", 1024, 0)
        val second = first.copy(id = "two", filePath = "two.gguf", contextSize = 4096)
        val result = LocalBenchmarkResult(5.0, 10, 8.0, 100)
        whenever(engine.benchmark(first)).doSuspendableAnswer { awaitCancellation() }
        whenever(engine.benchmark(second)).thenReturn(result)
        val vm = LocalPerformanceViewModel(mock(), engine)
        try {
            vm.start(first)
            vm.cancel()
            runCurrent()
            assertNull(vm.state)
            vm.start(second)
            runCurrent()
            assertEquals(BenchmarkState.Complete(second, result), vm.state)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
