package com.companion.cc.ui.memory

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.commitment.CommitmentRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.ReviewInboxGroup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryReviewViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = mock<MemoryRepository>()
    private val commitments = mock<CommitmentRepository>()
    private val scopeOne = MemoryReviewViewModel.scopeFor("user-1", "character-1")
    private val scopeTwo = MemoryReviewViewModel.scopeFor("user-1", "character-2")
    private var viewModel: MemoryReviewViewModel? = null

    private class FakeUsers(initial: String) : CurrentUserProvider {
        val state = MutableStateFlow(initial)
        override val userId: Flow<String> = state
        override suspend fun requireUserId(): String = state.value
    }

    @After
    fun tearDown() {
        viewModel?.viewModelScope?.cancel()
    }

    private fun create(users: CurrentUserProvider = FakeUsers("user-1")): MemoryReviewViewModel =
        MemoryReviewViewModel(repository, users, commitments).also { viewModel = it }

    private fun review(
        id: String,
        scope: String = scopeOne,
        kind: String = "preference",
        title: String = "喜欢茶-$id",
        content: String = "用户喜欢茶",
        status: String = "pending"
    ) = MemoryReviewEntity(
        id = id,
        scopeKey = scope,
        kind = kind,
        title = title,
        content = content,
        confidence = 0.8,
        status = status,
        proposalHash = "hash-$id",
        createdAt = 1L
    )

    private suspend fun stubScope(scope: String, pending: List<MemoryReviewEntity>) {
        whenever(repository.observePendingReviews(scope)).thenReturn(MutableStateFlow(pending))
        whenever(repository.observeDeferredReviews(scope)).thenReturn(flowOf(emptyList()))
        whenever(repository.restoreDueDeferredReviews(eq(scope), any(), any())).thenReturn(0)
    }

    private suspend fun stubAcceptSuccess() {
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).doSuspendableAnswer { invocation ->
            Result.success("node:${invocation.getArgument<String>(1)}")
        }
    }

    @Test
    fun acceptUsesActiveUserCharacterScope() = runTest(main.dispatcher) {
        val item = review("review-1")
        stubScope(scopeOne, listOf(item))
        stubAcceptSuccess()
        val vm = create()

        vm.setCompanion("character-1")
        advanceUntilIdle()
        vm.accept(item)
        advanceUntilIdle()

        verify(repository).acceptReview(
            eq(scopeOne),
            eq(item.id),
            eq("user"),
            eq("user"),
            actor = any(),
            note = any(),
            now = any()
        )
    }

    @Test
    fun repeatedBatchClicksDuringLongListSubmitEachItemOnlyOnce() = runTest(main.dispatcher) {
        val items = (1..3).map { review("r$it") }
        stubScope(scopeOne, items)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).doSuspendableAnswer { invocation ->
            val id = invocation.getArgument<String>(1)
            calls += id
            if (id == "r1") {
                started.complete(Unit)
                gate.await()
            }
            Result.success("node:$id")
        }
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()
        val groups = listOf(ReviewInboxGroup("g", items))

        vm.acceptAll(groups)
        runCurrent()
        started.await()
        vm.acceptAll(groups)
        vm.acceptGroup(groups.first())
        assertTrue((vm.state.value as MemoryReviewState.Content).busy)
        runCurrent()
        assertEquals(listOf("r1"), calls)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("r1", "r2", "r3"), calls)
        val completed = vm.state.value as MemoryReviewState.Content
        assertTrue(!completed.busy && completed.reviews.isEmpty())
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("r1"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("r2"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("r3"), any(), any(), actor = any(), note = any(), now = any()
        )
    }

    @Test
    fun repeatedSingleClickWhileInFlightSubmitsOnlyOnce() = runTest(main.dispatcher) {
        val item = review("r1")
        stubScope(scopeOne, listOf(item))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).doSuspendableAnswer {
            started.complete(Unit)
            gate.await()
            Result.success("node:r1")
        }
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()

        vm.accept(item)
        runCurrent()
        started.await()
        vm.accept(item)
        vm.reject(item)
        runCurrent()
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("r1"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, never()).resolveReview(any(), any(), any(), any(), any())

        gate.complete(Unit)
        advanceUntilIdle()
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("r1"), any(), any(), actor = any(), note = any(), now = any()
        )
    }

    @Test
    fun partialBatchFailureKeepsSuccessesSkipsSensitiveAndRetriesOnlyFailedItem() = runTest(main.dispatcher) {
        val ok1 = review("ok1")
        val fail = review("fail", title = "喜欢咖啡")
        val ok2 = review("ok2")
        val sensitive = review("sensitive", title = "我的手机号", content = "手机号是 13800138000")
        val commitment = review("commitment", kind = "commitment", title = "答应明天提醒", content = "提醒我明天开会")
        val correction = review("correction", title = "更正偏好", content = "更正一下，我不再喜欢咖啡")
        val conflict = review("conflict", status = "conflict")
        val items = listOf(ok1, fail, ok2, sensitive, commitment, correction, conflict)
        val pendingFlow = MutableStateFlow(items)
        whenever(repository.observePendingReviews(scopeOne)).thenReturn(pendingFlow)
        whenever(repository.observeDeferredReviews(scopeOne)).thenReturn(flowOf(emptyList()))
        whenever(repository.restoreDueDeferredReviews(eq(scopeOne), any(), any())).thenReturn(0)
        whenever(repository.acceptReview(any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(Result.success("node"))
        whenever(repository.acceptReview(any(), eq("fail"), any(), any(), any(), any(), any()))
            .thenReturn(Result.failure(IllegalStateException("Memory review is already resolved")))
            .thenReturn(Result.success("node:fail"))
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()
        val groups = listOf(ReviewInboxGroup("g", items))

        vm.acceptAll(groups)
        runCurrent()
        // The real inbox flow drops resolved rows after the batch updates them.
        pendingFlow.value = items.filterNot { it.id in setOf("ok1", "ok2") }
        advanceUntilIdle()

        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("ok1"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("fail"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("ok2"), any(), any(), actor = any(), note = any(), now = any()
        )
        listOf("sensitive", "commitment", "correction", "conflict").forEach { id ->
            verify(repository, never()).acceptReview(
                any(), eq(id), any(), any(), actor = any(), note = any(), now = any()
            )
        }
        val error = vm.state.value as MemoryReviewState.Error
        assertTrue(error.message, error.message.contains("批量保留部分失败"))
        assertTrue(error.message, error.message.contains("成功 2 条"))
        assertTrue(error.message, error.message.contains("失败 1 条"))
        assertTrue(error.message, error.message.contains("喜欢咖啡"))
        assertTrue(error.message, error.message.contains("已被处理"))
        assertEquals(listOf("fail", "sensitive", "commitment", "correction", "conflict"), error.previous.map { it.id })

        vm.acceptAll(groups)
        runCurrent()
        pendingFlow.value = items.filterNot { it.id == "fail" }
        advanceUntilIdle()

        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("ok1"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(2)).acceptReview(
            eq(scopeOne), eq("fail"), any(), any(), actor = any(), note = any(), now = any()
        )
        verify(repository, times(1)).acceptReview(
            eq(scopeOne), eq("ok2"), any(), any(), actor = any(), note = any(), now = any()
        )
        listOf("sensitive", "commitment", "correction", "conflict").forEach { id ->
            verify(repository, never()).acceptReview(
                any(), eq(id), any(), any(), actor = any(), note = any(), now = any()
            )
        }
        val content = vm.state.value as MemoryReviewState.Content
        assertEquals(listOf("sensitive", "commitment", "correction", "conflict"), content.reviews.map { it.id })
    }

    @Test
    fun allFailedBatchReportsAccurateChineseFailure() = runTest(main.dispatcher) {
        val missing = review("missing", title = "喜欢电影")
        stubScope(scopeOne, listOf(missing))
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).thenReturn(Result.failure(IllegalStateException("Memory review not found in scope: missing")))
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()

        vm.acceptAll(listOf(ReviewInboxGroup("g", listOf(missing))))
        advanceUntilIdle()

        val error = vm.state.value as MemoryReviewState.Error
        assertTrue(error.message, error.message.contains("批量保留失败"))
        assertTrue(error.message, error.message.contains("成功 0 条"))
        assertTrue(error.message, error.message.contains("失败 1 条"))
        assertTrue(error.message, error.message.contains("喜欢电影"))
        assertTrue(error.message, error.message.contains("未找到当前角色的这条记忆"))
    }

    @Test
    fun switchingCharacterClearsOldListAndStopsOldOperationWithoutUsingNewScope() = runTest(main.dispatcher) {
        val old = review("old")
        stubScope(scopeOne, listOf(old))
        stubScope(scopeTwo, emptyList())
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, String>>()
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).doSuspendableAnswer { invocation ->
            val scope = invocation.getArgument<String>(0)
            val id = invocation.getArgument<String>(1)
            calls += scope to id
            started.complete(Unit)
            withContext(NonCancellable) { gate.await() }
            Result.success("node:$id")
        }
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()
        assertEquals(listOf("old"), (vm.state.value as MemoryReviewState.Content).reviews.map { it.id })

        vm.accept(old)
        runCurrent()
        started.await()
        vm.setCompanion("character-2")
        advanceUntilIdle()
        assertEquals(emptyList<String>(), (vm.state.value as MemoryReviewState.Content).reviews.map { it.id })

        vm.acceptAll(listOf(ReviewInboxGroup("g", listOf(old))))
        vm.accept(old)
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(scopeOne to "old"), calls)
        verify(repository, never()).acceptReview(
            eq(scopeTwo), eq("old"), any(), any(), actor = any(), note = any(), now = any()
        )
        assertEquals(emptyList<String>(), (vm.state.value as MemoryReviewState.Content).reviews.map { it.id })
    }

    @Test
    fun accountSwitchClearsOldListAndIgnoresLateFailureFromOldScope() = runTest(main.dispatcher) {
        val otherScope = MemoryReviewViewModel.scopeFor("user-2", "character-1")
        val old = review("old")
        stubScope(scopeOne, listOf(old))
        stubScope(otherScope, emptyList())
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, String>>()
        whenever(
            repository.acceptReview(any(), any(), any(), any(), any(), any(), any())
        ).doSuspendableAnswer { invocation ->
            val scope = invocation.getArgument<String>(0)
            val id = invocation.getArgument<String>(1)
            calls += scope to id
            started.complete(Unit)
            withContext(NonCancellable) { gate.await() }
            Result.failure(IllegalStateException("old scope failed"))
        }
        val users = FakeUsers("user-1")
        val vm = create(users)
        vm.setCompanion("character-1")
        advanceUntilIdle()
        assertEquals(listOf("old"), (vm.state.value as MemoryReviewState.Content).reviews.map { it.id })

        vm.accept(old)
        runCurrent()
        started.await()
        users.state.value = "user-2"
        advanceUntilIdle()
        assertEquals(emptyList<String>(), (vm.state.value as MemoryReviewState.Content).reviews.map { it.id })

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(scopeOne to "old"), calls)
        verify(repository, never()).acceptReview(
            eq(otherScope), eq("old"), any(), any(), actor = any(), note = any(), now = any()
        )
        val state = vm.state.value
        assertTrue(state is MemoryReviewState.Content)
        assertEquals(emptyList<String>(), (state as MemoryReviewState.Content).reviews.map { it.id })
    }

    @Test
    fun accountSwitchDuringBatchStopsRemainingItemsEvenWhenFirstWriteCannotCancel() = runTest(main.dispatcher) {
        val users = FakeUsers("user-1")
        val items = listOf(review("first"), review("second"))
        val next = review("first", scope = MemoryReviewViewModel.scopeFor("user-2", "character-1"))
        stubScope(scopeOne, items)
        stubScope(next.scopeKey, listOf(next))
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, String>>()
        whenever(repository.acceptReview(any(), any(), any(), any(), any(), any(), any())).doSuspendableAnswer {
            calls += it.getArgument<String>(0) to it.getArgument<String>(1)
            withContext(NonCancellable) { gate.await() }
            Result.success("node")
        }
        val vm = create(users)
        vm.setCompanion("character-1")
        runCurrent()
        vm.acceptGroup(ReviewInboxGroup("g", items))
        runCurrent()
        users.state.value = "user-2"
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(scopeOne to "first"), calls)
        assertEquals(MemoryReviewState.Content(listOf(next)), vm.state.value)
        vm.accept(next)
        advanceUntilIdle()
        assertEquals(listOf(scopeOne to "first", next.scopeKey to "first"), calls)
    }

    @Test
    fun failedBatchKeepsDeferredRowsAndDoesNotAcceptAStaleOrdinaryCopyOfAConflict() = runTest(main.dispatcher) {
        val conflict = review("changed", status = "conflict")
        val failed = review("missing")
        val deferred = review("later", status = "deferred_conflict")
        stubScope(scopeOne, listOf(conflict, failed))
        whenever(repository.observeDeferredReviews(scopeOne)).thenReturn(flowOf(listOf(deferred)))
        whenever(repository.acceptReview(any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(Result.failure(IllegalStateException("Memory source not found in scope: x")))
        val vm = create()
        vm.setCompanion("character-1")
        advanceUntilIdle()
        vm.acceptGroup(ReviewInboxGroup("g", listOf(conflict.copy(status = "pending"), failed)))
        advanceUntilIdle()
        val error = vm.state.value as MemoryReviewState.Error
        assertEquals(listOf(deferred), error.deferred)
        assertTrue(error.message, error.message.contains("记忆来源缺失"))
        verify(repository, never()).acceptReview(any(), eq("changed"), any(), any(), any(), any(), any())
    }

    @Test
    fun conflictArrivingWhileFirstItemIsSavingRequiresIndividualApproval() = runTest(main.dispatcher) {
        val first = review("first")
        val second = review("second")
        val conflict = second.copy(status = "conflict")
        val pending = MutableStateFlow(listOf(first, second))
        stubScope(scopeOne, pending.value)
        whenever(repository.observePendingReviews(scopeOne)).thenReturn(pending)
        val gate = CompletableDeferred<Unit>()
        whenever(repository.acceptReview(any(), any(), any(), any(), any(), any(), any())).doSuspendableAnswer {
            gate.await()
            Result.success("node")
        }
        val vm = create()
        vm.setCompanion("character-1")
        runCurrent()
        vm.acceptGroup(ReviewInboxGroup("g", pending.value))
        runCurrent()
        pending.value = listOf(first, conflict)
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        val error = vm.state.value as MemoryReviewState.Error
        assertEquals(listOf(conflict), error.previous)
        assertTrue(error.message, error.message.contains("请重新确认"))
        verify(repository, never()).acceptReview(any(), eq("second"), any(), any(), any(), any(), any())
    }

    @Test
    fun userScopedScopeIncludesBothIdentityParts() {
        assertEquals(
            "user:user-1:companion:character-1",
            MemoryReviewViewModel.scopeFor("user-1", "character-1")
        )
    }
}
