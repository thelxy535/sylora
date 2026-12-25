package com.companion.cc.ui.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.commitment.CommitmentRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.NarrativeKinds
import com.companion.cc.domain.memory.ReviewInboxGroup
import com.companion.cc.domain.memory.ReviewInboxPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface MemoryReviewState {
    data object Loading : MemoryReviewState
    data class Content(
        val reviews: List<MemoryReviewEntity>,
        val deferred: List<MemoryReviewEntity> = emptyList(),
        val busy: Boolean = false
    ) : MemoryReviewState
    data class Error(
        val previous: List<MemoryReviewEntity>,
        val message: String,
        val deferred: List<MemoryReviewEntity> = emptyList()
    ) : MemoryReviewState
}

@HiltViewModel
class MemoryReviewViewModel @Inject constructor(
    private val repository: MemoryRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val commitmentRepository: CommitmentRepository
) : ViewModel() {
    private val _state = MutableStateFlow<MemoryReviewState>(MemoryReviewState.Loading)
    val state: StateFlow<MemoryReviewState> = _state.asStateFlow()
    private var identityJob: Job? = null
    private var session: Session? = null

    // A return to the same account is still a new session. Late writes cannot publish into it.
    private class Session(val userId: String, val companionId: String) {
        val scope = scopeFor(userId, companionId)
        var observer: Job? = null
        var mutation: Job? = null
        var pending = emptyList<MemoryReviewEntity>()
        var deferred = emptyList<MemoryReviewEntity>()
        val resolved = mutableSetOf<String>()
        val restored = mutableSetOf<String>()
        var error: String? = null
        var busy = false
    }

    fun setCompanion(companionId: String) {
        if (session?.companionId == companionId && identityJob?.isActive == true) return
        identityJob?.cancel()
        clearSession()
        identityJob = viewModelScope.launch {
            currentUserProvider.userId.catch {
                clearSession()
                _state.value = MemoryReviewState.Error(emptyList(), "无法识别当前用户")
            }.collect { userId ->
                clearSession()
                if (userId.isBlank() || companionId.isBlank()) {
                    _state.value = MemoryReviewState.Error(emptyList(), "未选择账号或角色")
                } else {
                    val owner = Session(userId, companionId)
                    session = owner
                    owner.observer = viewModelScope.launch { observe(owner) }
                }
            }
        }
    }

    private fun clearSession() {
        val previous = session
        session = null
        previous?.observer?.cancel()
        previous?.mutation?.cancel()
        _state.value = MemoryReviewState.Loading
    }

    private suspend fun observe(owner: Session) {
        try {
            repository.restoreDueDeferredReviews(owner.scope)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            owner.error = "暂时无法自动恢复到期的记忆，可在已延后列表中手动恢复"
        }
        currentCoroutineContext().ensureActive()
        combine(
            repository.observePendingReviews(owner.scope),
            repository.observeDeferredReviews(owner.scope)
        ) { pending, deferred -> MemoryReviewState.Content(pending, deferred) }
            .catch {
                owner.error = "暂时无法读取待确认的记忆"
                publish(owner)
            }.collect { rows ->
                owner.pending = rows.reviews
                owner.deferred = rows.deferred
                if (!owner.busy) publish(owner)
            }
    }

    private fun publish(owner: Session) {
        if (session !== owner) return
        // Room can emit a snapshot from before the last successful write.
        val pending = if (owner.resolved.isEmpty()) owner.pending else owner.pending.filterNot { it.id in owner.resolved }
        val deferred = if (owner.restored.isEmpty()) owner.deferred else owner.deferred.filterNot { it.id in owner.restored }
        _state.value = owner.error?.let { MemoryReviewState.Error(pending, it, deferred) }
            ?: MemoryReviewState.Content(pending, deferred, owner.busy)
    }

    fun accept(review: MemoryReviewEntity, subjectRole: String = "user", subjectKey: String = "user") =
        mutate(sequenceOf(review)) { owner, row -> acceptOne(owner, row, subjectRole, subjectKey) }

    fun reject(review: MemoryReviewEntity) = mutate(sequenceOf(review)) { owner, row ->
        rejectOne(owner, row)
    }

    fun defer(review: MemoryReviewEntity) = mutate(sequenceOf(review)) { owner, row ->
        deferOne(owner, row)
    }

    fun restore(review: MemoryReviewEntity) = mutate(sequenceOf(review), restoring = true) { owner, row ->
        repository.restoreReview(owner.scope, row.id).getOrThrow()
    }

    fun acceptGroup(group: ReviewInboxGroup) = acceptAll(listOf(group))
    fun rejectGroup(group: ReviewInboxGroup) = rejectAll(listOf(group))
    fun deferGroup(group: ReviewInboxGroup) = deferAll(listOf(group))

    fun acceptAll(groups: List<ReviewInboxGroup>) = mutate(groups.asSequence().flatMap { it.items }, "保留") { owner, row ->
        acceptOne(owner, row, "user", "user")
    }

    fun rejectAll(groups: List<ReviewInboxGroup>) = mutate(groups.asSequence().flatMap { it.items }, "忽略", action = ::rejectOne)
    fun deferAll(groups: List<ReviewInboxGroup>) = mutate(groups.asSequence().flatMap { it.items }, "稍后处理", action = ::deferOne)

    private fun mutate(
        requested: Sequence<MemoryReviewEntity>,
        batchName: String? = null,
        restoring: Boolean = false,
        action: suspend (Session, MemoryReviewEntity) -> Unit
    ) {
        val owner = session ?: return
        if (owner.busy) return
        val rows = if (restoring) owner.deferred else owner.pending
        val completed = if (restoring) owner.restored else owner.resolved
        val current = if (batchName == null) null else rows.associateBy { it.id }
        val targets = requested.filter { row ->
            row.scopeKey == owner.scope && row.id !in completed &&
                (if (current == null) row in rows else current[row.id] == row && ReviewInboxPolicy.isBatchable(row))
        }.distinctBy { it.id }.toList()
        if (targets.isEmpty()) return
        owner.busy = true
        owner.error = null
        publish(owner)
        owner.mutation = viewModelScope.launch {
            var failed = 0
            var firstFailure = ""
            try {
                for (row in targets) {
                    currentCoroutineContext().ensureActive()
                    try {
                        if (batchName != null && owner.pending !== rows && row !in owner.pending) {
                            error("Memory review changed during batch")
                        }
                        action(owner, row)
                        completed.add(row.id)
                        if (restoring) owner.resolved.remove(row.id) else owner.restored.remove(row.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (++failed == 1) {
                            val reason = failureReason(error)
                            firstFailure = if (batchName == null) reason else "${row.title.take(32)}（$reason）"
                        }
                    }
                }
                if (failed > 0) {
                    val count = targets.size - failed
                    val summary = if (count == 0) "失败" else "部分失败"
                    owner.error = if (batchName == null) firstFailure else
                        "批量$batchName$summary：成功 $count 条，失败 $failed 条。" +
                            (if (failed == 1) "失败项：" else "首个失败项：") + firstFailure
                }
            } finally {
                owner.busy = false
                publish(owner)
            }
        }
    }

    private suspend fun acceptOne(owner: Session, row: MemoryReviewEntity, subjectRole: String, subjectKey: String) {
        val narrative = row.kind == NarrativeKinds.RELATIONSHIP
        repository.acceptReview(
            scopeKey = owner.scope, reviewId = row.id,
            subjectRole = if (narrative) "relationship" else subjectRole,
            subjectKey = if (narrative) "pair" else subjectKey
        ).getOrThrow()
        if (row.kind == "commitment") {
            currentCoroutineContext().ensureActive()
            commitmentRepository.create(
                userId = owner.userId, characterId = owner.companionId, promise = row.content,
                dueAt = System.currentTimeMillis() + 24L * 3_600_000L
            )
        }
    }

    private suspend fun rejectOne(owner: Session, row: MemoryReviewEntity) {
        repository.resolveReview(owner.scope, row.id, "rejected", "user rejected").getOrThrow()
    }

    private suspend fun deferOne(owner: Session, row: MemoryReviewEntity) {
        repository.resolveReview(owner.scope, row.id, "deferred", "deferred by user").getOrThrow()
    }

    private fun failureReason(error: Exception): String {
        val reason = error.message.orEmpty()
        return when {
            reason == "Memory review changed during batch" -> "这条记忆已更新，请重新确认"
            reason.startsWith("Memory review not found in scope") -> "未找到当前角色的这条记忆"
            reason.startsWith("Memory review is already resolved") -> "这条记忆已被处理，请刷新列表"
            reason.startsWith("Accepted memory node is missing") -> "已保留的记忆节点缺失"
            reason.startsWith("Memory source not found in scope") -> "记忆来源缺失"
            else -> "无法更新记忆，请稍后重试"
        }
    }

    companion object {
        fun scopeFor(userId: String, companionId: String): String = MemoryScopeKey.forCharacter(userId, companionId)
    }
}
