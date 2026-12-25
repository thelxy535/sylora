package com.companion.cc.ui.memory

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryRetrievalFeedbackEntity
import com.companion.cc.data.local.entity.MemoryRetrievalTraceEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryRetrievalTraceViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = mock<MemoryRepository>()
    private val users = object : CurrentUserProvider {
        override val userId = MutableStateFlow("user-1")
        var current: String? = null
        override suspend fun requireUserId() = current ?: userId.value
    }
    private val scope = MemoryScopeKey.forCharacter("user-1", "character-1")
    private val trace = MemoryRetrievalTraceEntity(
        id = "trace-1", scopeKey = scope, query = "tea", selectedNodeIdsJson = "[\"node-1\"]",
        explanationJson = "[\"lexical=2.0\"]", createdAt = 1L, durationMs = 12L
    )
    private val positive = MemoryRetrievalFeedbackEntity(trace.id, "node-1", "positive", createdAt = 2L)
    private var viewModel = MemoryRetrievalTraceViewModel(repository, users)
    private val content get() = viewModel.state as Content

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
    }

    private suspend fun stubTrace(record: MemoryRetrievalTraceEntity = trace) {
        whenever(repository.getRetrievalTrace(record.scopeKey, record.id)).thenReturn(record)
        whenever(repository.getNodesByIds(record.scopeKey, listOf("node-1"))).thenReturn(emptyList())
        whenever(repository.getRetrievalFeedback(record.scopeKey, listOf("node-1"))).thenReturn(emptyList())
    }

    @Test
    fun loadHydratesUniqueSelectionsAndOnlyLatestFeedbackFromThisTrace() = runTest(main.dispatcher) {
        val ids = listOf("node-1", "node-2")
        whenever(repository.getRetrievalTrace(scope, trace.id)).thenReturn(trace.copy(
            selectedNodeIdsJson = """["node-1",null,"","node-1","node-2"]""",
            explanationJson = """["lexical=2.0",null,"skip","duplicate","recency=1.0"]"""
        ))
        whenever(repository.getNodesByIds(scope, ids)).thenReturn(listOf(
            MemoryNodeEntity("node-1", scope, "fact", "user", "tea", "饮品", "喜欢喝茶",
                validFrom = 0L, createdAt = 1L, updatedAt = 1L)
        ))
        whenever(repository.getRetrievalFeedback(scope, ids)).thenReturn(listOf(
            positive.copy(traceId = "another", createdAt = 9L),
            positive.copy(feedback = "negative", createdAt = 5L),
            positive,
            positive.copy(nodeId = "node-2", traceId = "another"),
            positive.copy(nodeId = "unselected")
        ))
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()

        assertEquals("tea", content.query)
        assertEquals(listOf(
            MemoryRetrievalTraceSelection("node-1", "饮品", "喜欢喝茶", "lexical=2.0"),
            MemoryRetrievalTraceSelection("node-2", explanation = "recency=1.0")
        ), content.selections)
        assertEquals(mapOf("node-1" to "negative"), content.feedback)
    }

    @Test
    fun missingTraceReadFailureAndSuccessfulEmptyTraceAreDistinct() = runTest(main.dispatcher) {
        whenever(repository.getRetrievalTrace(scope, trace.id))
            .thenReturn(null).thenThrow(IllegalStateException("read failed"))
            .thenReturn(trace.copy(selectedNodeIdsJson = "[]"))
        viewModel.load("character-1", trace.id)
        assertEquals(MemoryRetrievalTraceState.Loading, viewModel.state)
        advanceUntilIdle()
        assertEquals(MemoryRetrievalTraceState.Missing, viewModel.state)
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        assertEquals(MemoryRetrievalTraceState.Error, viewModel.state)
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        assertEquals(emptyList<MemoryRetrievalTraceSelection>(), content.selections)
        verify(repository, never()).getRetrievalFeedback(any(), any())
    }

    @Test
    fun delayedOldCharacterCannotReplaceNewTraceEvenWhenIdsMatch() = runTest(main.dispatcher) {
        val other = MemoryScopeKey.forCharacter("user-1", "character-2")
        val gate = CompletableDeferred<Unit>()
        stubTrace()
        whenever(repository.getRetrievalFeedback(scope, listOf("node-1"))).doSuspendableAnswer {
            withContext(NonCancellable) { gate.await() }
            listOf(positive)
        }
        stubTrace(trace.copy(scopeKey = other, query = "coffee"))
        viewModel.load("character-1", trace.id)
        runCurrent()
        verify(repository).getRetrievalFeedback(scope, listOf("node-1"))
        viewModel.load("character-2", trace.id)
        runCurrent()
        assertEquals("coffee", content.query)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("coffee", content.query)
        assertEquals(emptyMap<String, String>(), content.feedback)
    }

    @Test
    fun accountSwitchClearsVotesAndIgnoresLateWriteFailure() = runTest(main.dispatcher) {
        val other = MemoryScopeKey.forCharacter("user-2", "character-1")
        val gate = CompletableDeferred<Unit>()
        stubTrace()
        stubTrace(trace.copy(scopeKey = other, query = "coffee"))
        whenever(repository.getRetrievalFeedback(scope, listOf("node-1"))).thenReturn(listOf(positive))
        whenever(repository.recordFeedback(any(), any())).doSuspendableAnswer {
            withContext(NonCancellable) { gate.await() }
            Result.failure(IllegalStateException("old failure"))
        }
        viewModel.load("character-1", trace.id)
        runCurrent()
        assertEquals("positive", content.feedback["node-1"])
        viewModel.submitFeedback("node-1", "negative")
        runCurrent()
        verify(repository).recordFeedback(any(), any())
        users.userId.value = "user-2"
        runCurrent()
        assertEquals("coffee", content.query)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(emptyMap<String, String>(), content.feedback)
        assertNull(content.submittingNodeId)
        assertNull(content.feedbackErrorNodeId)
    }

    @Test
    fun submitRejectsUnknownNodeAndIdentityChangedBeforeFlowDelivery() = runTest(main.dispatcher) {
        stubTrace()
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        viewModel.submitFeedback("node-2", "negative")
        advanceUntilIdle()
        users.current = "user-2"
        viewModel.submitFeedback("node-1", "positive")
        advanceUntilIdle()
        verify(repository, never()).recordFeedback(any(), any())
        assertEquals(MemoryRetrievalTraceState.Missing, viewModel.state)
    }

    @Test
    fun doubleTapWritesOnlyOnceAndReopeningRestoresVote() = runTest(main.dispatcher) {
        stubTrace()
        whenever(repository.recordFeedback(scope, positive)).thenReturn(Result.success(Unit))
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        viewModel.submitFeedback("node-1", "positive", now = 2L)
        viewModel.submitFeedback("node-1", "negative", now = 3L)
        assertEquals("node-1", content.submittingNodeId)
        advanceUntilIdle()
        assertEquals("positive", content.feedback["node-1"])
        verify(repository).recordFeedback(scope, positive)

        viewModel.viewModelScope.cancel()
        whenever(repository.getRetrievalFeedback(scope, listOf("node-1"))).thenReturn(listOf(positive))
        viewModel = MemoryRetrievalTraceViewModel(repository, users)
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        assertEquals("positive", content.feedback["node-1"])
        viewModel.submitFeedback("node-1", "positive", now = 4L)
        advanceUntilIdle()
        verify(repository).recordFeedback(any(), any())
    }

    @Test
    fun failedChangePreservesPreviousVoteAndRetryClearsInlineError() = runTest(main.dispatcher) {
        stubTrace()
        whenever(repository.getRetrievalFeedback(scope, listOf("node-1"))).thenReturn(listOf(positive))
        whenever(repository.recordFeedback(any(), any()))
            .thenReturn(Result.failure(IllegalStateException("write failed")))
            .thenReturn(Result.success(Unit))
        viewModel.load("character-1", trace.id)
        advanceUntilIdle()
        viewModel.submitFeedback("node-1", "negative")
        advanceUntilIdle()
        assertEquals("node-1", content.feedbackErrorNodeId)
        assertNull(content.submittingNodeId)
        assertEquals("positive", content.feedback["node-1"])
        viewModel.submitFeedback("node-1", "negative")
        advanceUntilIdle()
        assertNull(content.feedbackErrorNodeId)
        assertEquals("negative", content.feedback["node-1"])
    }
}
