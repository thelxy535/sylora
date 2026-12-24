package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryRetrievalTraceEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
    suspend fun retrieve(query: String, scopeKey: String, limit: Int = 8): RetrievalResult = withContext(Dispatchers.IO) {
        val safeLimit = limit.coerceIn(1, 100)
        val startedAt = elapsedMillis()
        val asOf = now()
        // A full chat message is never a substring of a memory node; use it only as a filter
        // for short lookups and rank a recent candidate pool by token overlap otherwise.
        val recallQuery = queryForRecall(query)
        val candidateLimit = if (recallQuery.isEmpty()) {
            maxOf(candidateLimitFor(safeLimit), FALLBACK_CANDIDATE_LIMIT)
        } else {
            candidateLimitFor(safeLimit)
        }
        val candidates = repository.observeRecallCandidates(
            scopeKey,
            now = asOf,
            query = recallQuery,
            limit = candidateLimit
        ).first()
        val feedback = repository.getRetrievalFeedback(
            scopeKey,
            candidates.map { it.id }
        ).orEmpty().groupBy { it.nodeId }.mapValues { (_, entries) ->
            RetrievalFeedbackSummary(
                positiveCount = entries.count { it.feedback.equals("positive", ignoreCase = true) },
                negativeCount = entries.count { it.feedback.equals("negative", ignoreCase = true) }
            )
        }
        val ranked = rank(query, candidates, asOf, feedback).take(safeLimit)
        val traceId = "trace:${UUID.randomUUID()}"
        repository.recordRetrieval(MemoryRetrievalTraceEntity(
            id = traceId,
            scopeKey = scopeKey,
            query = query,
            selectedNodeIdsJson = Gson().toJson(ranked.map { it.node.id }),
            explanationJson = Gson().toJson(ranked.map { it.explanation }),
            createdAt = now(),
            durationMs = (elapsedMillis() - startedAt).coerceAtLeast(0L)
        ))
        RetrievalResult(traceId, ranked)
    }

    /** 当前生效的关系自我叙事（自我叙事注入 Prompt 用，不参与相关性排序）。 */
    suspend fun relationshipNarratives(scopeKey: String, limit: Int = 3): List<MemoryNodeEntity> =
        withContext(Dispatchers.IO) {
            repository.getActiveNodesByKind(
                scopeKey,
                NarrativeKinds.RELATIONSHIP,
                limit,
                now()
            )
        }

    companion object {
        private const val RECENCY_WEIGHT = 0.5
        private const val POSITIVE_FEEDBACK_WEIGHT = 0.25
        private const val NEGATIVE_FEEDBACK_WEIGHT = 1.0

        private const val MAX_LIKE_QUERY_LENGTH = 16
        private const val FALLBACK_CANDIDATE_LIMIT = 60
        private const val MAX_RELEVANCE_TOKENS = 16
        private val latinWord = Regex("[a-z0-9]{2,}")
        private val cjkRun = Regex("[\\u4e00-\\u9fff]+")

        fun candidateLimitFor(limit: Int): Int = limit.coerceIn(1, 100)

        fun queryForRecall(query: String): String =
            query.trim().takeIf { it.length <= MAX_LIKE_QUERY_LENGTH } ?: ""

        /** Character bigrams for CJK, words for Latin: a message-level relevance signal. */
        fun relevanceTokens(normalizedQuery: String): List<String> {
            if (normalizedQuery.isEmpty()) return emptyList()
            val tokens = LinkedHashSet<String>()
            latinWord.findAll(normalizedQuery).forEach { tokens += it.value }
            cjkRun.findAll(normalizedQuery).forEach { match ->
                val run = match.value
                if (run.length == 1) {
                    tokens += run
                } else {
                    for (i in 0 until run.length - 1) tokens += run.substring(i, i + 2)
                }
            }
            return tokens.take(MAX_RELEVANCE_TOKENS)
        }

        fun rank(
            query: String,
            nodes: List<MemoryNodeEntity>,
            now: Long,
            feedback: Map<String, RetrievalFeedbackSummary> = emptyMap()
        ): List<RetrievedMemory> {
            val normalized = query.trim().lowercase()
            val tokens = relevanceTokens(normalized)
            return nodes.filter { node ->
                node.status == "active" &&
                    node.validFrom <= now &&
                    (node.validUntil == null || node.validUntil > now)
            }.map { node ->
                val titleText = node.title.lowercase()
                val contentText = node.content.lowercase()
                val titleMatch = when {
                    normalized.isEmpty() -> 0.0
                    titleText.contains(normalized) -> 2.0
                    else -> tokenMatchWeight(tokens, titleText, 2.0)
                }
                val contentMatch = when {
                    normalized.isEmpty() -> 0.0
                    contentText.contains(normalized) -> 1.0
                    else -> tokenMatchWeight(tokens, contentText, 1.0)
                }
                val recency = TemporalMemoryPolicy.weight(node.updatedAt, now)
                val nodeFeedback = feedback[node.id] ?: RetrievalFeedbackSummary()
                val feedbackAdjustment =
                    nodeFeedback.positiveCount * POSITIVE_FEEDBACK_WEIGHT -
                        nodeFeedback.negativeCount * NEGATIVE_FEEDBACK_WEIGHT
                val score = titleMatch + contentMatch + node.importance / 100.0 +
                    node.confidence + recency * RECENCY_WEIGHT + feedbackAdjustment
                RetrievedMemory(
                    node,
                    score,
                    "title=$titleMatch content=$contentMatch importance=${node.importance} " +
                        "confidence=${node.confidence} temporal=${TemporalMemoryPolicy.label(node.updatedAt, now)} recency=$recency " +
                        "positive=${nodeFeedback.positiveCount} negative=${nodeFeedback.negativeCount}"
                )
            }.sortedWith(
                compareByDescending<RetrievedMemory> { it.score }
                    .thenByDescending { it.node.updatedAt }
                    .thenBy { it.node.id }
            )
        }

        private fun tokenMatchWeight(tokens: List<String>, text: String, weight: Double): Double {
            if (tokens.isEmpty()) return 0.0
            val hits = tokens.count { text.contains(it) }
            // Saturating overlap: a long message should not need every bigram to be relevant.
            return weight * hits / (hits + 2.0)
        }
    }
}
