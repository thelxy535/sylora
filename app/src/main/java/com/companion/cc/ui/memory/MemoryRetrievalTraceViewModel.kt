package com.companion.cc.ui.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.entity.MemoryRetrievalFeedbackEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Content
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Loading
import com.google.gson.Gson
import com.google.gson.JsonParseException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MemoryRetrievalTraceSelection(
    val nodeId: String,
    val title: String = "",
    val content: String = "",
    val explanation: String
)

sealed interface MemoryRetrievalTraceState {
    data object Loading : MemoryRetrievalTraceState
    data object Missing : MemoryRetrievalTraceState
    data object Error : MemoryRetrievalTraceState
    data class Content(
        val userId: String,
        val companionId: String,
        val traceId: String,
        val query: String,
        val durationMs: Long,
        val selections: List<MemoryRetrievalTraceSelection>,
        val feedback: Map<String, String> = emptyMap(),
        val submittingNodeId: String? = null,
        val feedbackErrorNodeId: String? = null
    ) : MemoryRetrievalTraceState
}

@HiltViewModel
class MemoryRetrievalTraceViewModel @Inject constructor(
    private val repository: MemoryRepository,
    private val currentUserProvider: CurrentUserProvider
) : ViewModel() {
    var state by mutableStateOf<MemoryRetrievalTraceState>(Loading)
        private set
    private var loadJob: Job? = null
    private var feedbackJob: Job? = null
    private val gson = Gson()

    fun load(companionId: String, traceId: String) {
        loadJob?.cancel()
        reset(Loading)
        loadJob = viewModelScope.launch {
            try {
                currentUserProvider.userId.collectLatest { userId ->
                    reset(Loading)
                    val result = readTrace(userId, companionId, traceId)
                    currentCoroutineContext().ensureActive()
                    state = result
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                reset(MemoryRetrievalTraceState.Error)
            }
        }
    }

    private fun reset(next: MemoryRetrievalTraceState) {
        feedbackJob?.cancel()
        state = next
    }

    private suspend fun readTrace(userId: String, companionId: String, traceId: String): MemoryRetrievalTraceState {
        val scopeKey = MemoryScopeKey.forCharacter(userId, companionId)
        val trace = repository.getRetrievalTrace(scopeKey, traceId) ?: return MemoryRetrievalTraceState.Missing
        val ids = gson.fromJson(trace.selectedNodeIdsJson, Array<String?>::class.java)
        val explanations = try {
            gson.fromJson(trace.explanationJson, Array<String?>::class.java).orEmpty()
        } catch (_: JsonParseException) {
            emptyArray()
        }
        val indices = linkedMapOf<String, Int>()
        ids.forEachIndexed { index, id -> if (!id.isNullOrBlank()) indices.putIfAbsent(id, index) }
        val nodeIds = indices.keys.toList()
        val content = Content(userId, companionId, traceId, trace.query, trace.durationMs, emptyList())
        if (nodeIds.isEmpty()) return content

        val nodes = repository.getNodesByIds(scopeKey, nodeIds).associateBy { it.id }
        val feedback = repository.getRetrievalFeedback(scopeKey, nodeIds).asSequence()
            .filter { it.traceId == traceId && it.nodeId in indices }
            .groupingBy { it.nodeId }
            .reduce { _, previous, next -> if (next.createdAt > previous.createdAt) next else previous }
            .mapValues { it.value.feedback }
        return content.copy(
            selections = indices.map { (id, index) ->
                val node = nodes[id]
                MemoryRetrievalTraceSelection(
                    nodeId = id,
                    title = node?.title.orEmpty(),
                    content = node?.content.orEmpty(),
                    explanation = explanations.getOrNull(index).orEmpty()
                )
            },
            feedback = feedback
        )
    }

    fun submitFeedback(
        nodeId: String,
        feedback: String,
        note: String = "",
        now: Long = System.currentTimeMillis()
    ) {
        val loaded = state as? Content ?: return
        if (loaded.submittingNodeId != null || loaded.feedback[nodeId] == feedback) return
        if (loaded.selections.none { it.nodeId == nodeId }) return
        val pending = loaded.copy(submittingNodeId = nodeId, feedbackErrorNodeId = null)
        state = pending
        feedbackJob = viewModelScope.launch {
            try {
                val userId = currentUserProvider.requireUserId()
                ensureActive()
                if (userId != loaded.userId) {
                    // The identity flow may not have delivered the account switch yet.
                    state = MemoryRetrievalTraceState.Missing
                    return@launch
                }
                repository.recordFeedback(
                    MemoryScopeKey.forCharacter(loaded.userId, loaded.companionId),
                    MemoryRetrievalFeedbackEntity(loaded.traceId, nodeId, feedback, note, now)
                ).getOrThrow()
                if (state === pending) {
                    state = loaded.copy(feedback = loaded.feedback + (nodeId to feedback), feedbackErrorNodeId = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (state === pending) state = loaded.copy(feedbackErrorNodeId = nodeId)
            }
        }
    }
}
