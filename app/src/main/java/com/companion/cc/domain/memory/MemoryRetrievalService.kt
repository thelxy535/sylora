package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryRetrievalTraceEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class RetrievedMemory(val node: MemoryNodeEntity, val score: Double, val explanation: String)
data class RetrievalResult(val traceId: String, val memories: List<RetrievedMemory>)
data class RetrievalFeedbackSummary(
    val positiveCount: Int = 0,
    val negativeCount: Int = 0
)

class MemoryRetrievalService(
    private val repository: MemoryRepository,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val gson = Gson()

    suspend fun retrieve(
        query: String, scopeKey: String, limit: Int = 8, previousUserText: String = ""
    ): RetrievalResult = withContext(Dispatchers.IO) {
        val startedAt = elapsedMillis()
        val asOf = now()
        val text = RecallTopics.resolve(query, previousUserText)
        val terms = RecallTopics.terms(text)
        val safeLimit = limit.coerceIn(1, 100)
        val ranked = if (terms.isEmpty()) emptyList() else {
            val candidates = repository.recallCandidates(scopeKey, asOf, terms, maxOf(60, safeLimit))
            val feedback = repository.getRetrievalFeedback(scopeKey, candidates.map { it.id })
                .groupBy { it.nodeId }.mapValues { (_, entries) ->
                    RetrievalFeedbackSummary(
                        positiveCount = entries.count { it.feedback.equals("positive", true) },
                        negativeCount = entries.count { it.feedback.equals("negative", true) }
                    )
                }
            val ranked = rank(text, candidates, asOf, feedback, terms)
            val selected = ArrayList<RetrievedMemory>(minOf(safeLimit, ranked.size))
            val seen = mutableSetOf<Triple<String, String, String>>()
            for (entry in ranked) {
                val node = entry.node
                val key = Triple(node.subjectRole, node.subjectKey, ReflectionEvidence.key(node.content))
                if (key in seen) continue
                // Accepted corrections supersede conflicting older statements for this reply only.
                if (node.subjectRole == "user" && candidates.any { newer ->
                        newer.updatedAt > node.updatedAt && newer.subjectRole == node.subjectRole &&
                            newer.subjectKey == node.subjectKey &&
                            MemoryConflictDetector.supersedes(newer.content, node.content)
                    }) continue
                seen.add(key)
                selected.add(entry)
                if (selected.size == safeLimit) break
            }
            selected
        }
        val traceId = "trace:${UUID.randomUUID()}"
        repository.recordRetrieval(MemoryRetrievalTraceEntity(
            id = traceId, scopeKey = scopeKey, query = query,
            selectedNodeIdsJson = gson.toJson(ranked.map { it.node.id }),
            explanationJson = gson.toJson(ranked.map { it.explanation }),
            createdAt = asOf, durationMs = (elapsedMillis() - startedAt).coerceAtLeast(0L)
        ))
        RetrievalResult(traceId, ranked)
    }

    suspend fun relationshipNarratives(scopeKey: String, limit: Int = 3): List<MemoryNodeEntity> =
        withContext(Dispatchers.IO) {
            repository.getActiveNodesByKind(scopeKey, NarrativeKinds.RELATIONSHIP, limit, now())
        }

    companion object {
        fun rank(
            query: String,
            nodes: List<MemoryNodeEntity>,
            now: Long,
            feedback: Map<String, RetrievalFeedbackSummary> = emptyMap(),
            terms: List<String> = RecallTopics.terms(query.trim().lowercase())
        ): List<RetrievedMemory> {
            if (terms.isEmpty()) return emptyList()
            val normalized = query.trim().lowercase()
            return nodes.mapNotNull { node ->
                if (node.status != "active" || node.kind == NarrativeKinds.RELATIONSHIP || node.content.isBlank() ||
                    node.validFrom > now || (node.validUntil != null && node.validUntil <= now)) return@mapNotNull null
                val title = node.title.lowercase()
                val content = node.content.lowercase()
                val matches = terms.filter { it in title || it in content }
                if (matches.isEmpty()) return@mapNotNull null
                val hits = matches.size
                val titleHits = matches.count { it in title }
                val exact = when {
                    normalized in title -> 2.0
                    normalized in content -> 1.0
                    else -> 0.0
                }
                // Specific evidence outranks popularity. Neither freshness nor feedback can create a match.
                val votes = feedback[node.id] ?: RetrievalFeedbackSummary()
                val score = exact + 3.0 * hits / (hits + 1.0) + 0.5 * titleHits / hits +
                    node.importance / 200.0 + node.confidence * 0.5 + TemporalMemoryPolicy.weight(node.updatedAt, now) * 0.35 +
                    (votes.positiveCount * 0.25 - votes.negativeCount).coerceIn(-2.0, 0.75)
                val reason = buildString {
                    append(TemporalMemoryPolicy.label(node.updatedAt, now)).append("记忆 · 相关线索：")
                    append(matches.take(3).joinToString("、"))
                    if (votes.positiveCount > 0) append(" · 有帮助 ${votes.positiveCount} 次")
                    if (votes.negativeCount > 0) append(" · 无帮助 ${votes.negativeCount} 次")
                }
                RetrievedMemory(node, score, reason)
            }.sortedWith(compareByDescending<RetrievedMemory> { it.score }
                .thenByDescending { it.node.updatedAt }.thenBy { it.node.id })
        }
    }
}
