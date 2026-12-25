package com.companion.cc.data.local.repository

import com.companion.cc.data.local.dao.MemoryNodeDao
import com.companion.cc.data.local.dao.MemoryReviewDao
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.domain.memory.MemoryConflictDetector
import com.companion.cc.domain.memory.MemoryConflictResult
import com.companion.cc.domain.memory.ReflectionCandidate
import com.companion.cc.domain.memory.ReflectionEvidence
import java.security.MessageDigest
import javax.inject.Inject
import org.json.JSONArray

/** Called in the worker's review transaction. Never return an old proposal as newly inserted. */
class ReflectionProposalWriter @Inject constructor(
    private val reviewDao: MemoryReviewDao,
    private val nodeDao: MemoryNodeDao
) {
    suspend fun write(
        scopeKey: String,
        sources: List<MemorySourceEntity>,
        candidates: List<ReflectionCandidate>,
        now: Long = System.currentTimeMillis()
    ): List<MemoryReviewEntity> {
        if (candidates.isEmpty()) return emptyList()
        val statements = ReflectionEvidence.statements(scopeKey, sources).groupBy { ReflectionEvidence.key(it.text) }
        if (statements.isEmpty()) return emptyList()
        val reviewed = reviewDao.findAllInScope(scopeKey)
        val active = nodeDao.findAllInScope(scopeKey).filter {
            it.status == "active" && it.validFrom <= now && (it.validUntil == null || it.validUntil > now) &&
                (it.subjectRole == "user" || it.subjectRole == "relationship")
        }
        // The title, classification and sliding window are not part of a statement's identity.
        val known = reviewed.mapTo(hashSetOf()) { ReflectionEvidence.key(it.content) }
        active.mapTo(known) { ReflectionEvidence.key(it.content) }
        val drafts = candidates.mapNotNull { candidate ->
            val key = ReflectionEvidence.key(candidate.content)
            val support = statements[key] ?: return@mapNotNull null
            if (key.isBlank() || !known.add(key)) return@mapNotNull null
            val content = support.first().text
            val hash = sha256("$scopeKey|$key")
            MemoryReviewEntity(
                id = "reflection:$hash", scopeKey = scopeKey, kind = candidate.kind,
                title = content.take(32),
                content = content, confidence = candidate.confidence,
                sourceIdsJson = JSONArray(support.map { it.sourceId }.distinct()).toString(),
                proposalHash = hash, createdAt = now
            )
        }
        val open = reviewed.filter { it.status == "pending" || it.status == "conflict" ||
            it.status == "deferred" || it.status == "deferred_conflict" } + drafts
        return drafts.map { draft ->
            val conflict = MemoryConflictDetector.detect(draft, active) as? MemoryConflictResult.Conflict
            val reason = conflict?.reason ?: open.firstNotNullOfOrNull { other ->
                if (other.id == draft.id) null else MemoryConflictDetector.reason(draft.content, other.content)
            }
            val review = if (reason == null) draft else draft.copy(status = "conflict", resolutionNote = reason)
            reviewDao.insert(review)
            review
        }
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
