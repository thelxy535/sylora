package com.companion.cc.data.local.repository

import androidx.room.invalidationTrackerFlow
import kotlinx.coroutines.flow.map
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.NarrativeKinds
import com.companion.cc.domain.memory.ReflectionCandidate
import com.companion.cc.domain.memory.ReflectionEvidence
import com.companion.cc.data.local.dao.CURRENT_EVIDENCE
import com.companion.cc.data.local.dao.MemoryEvidenceDao
import com.companion.cc.data.local.dao.MemoryNodeDao
import com.companion.cc.data.local.dao.MemoryReviewDao
import com.companion.cc.data.local.dao.MemorySourceDao
import com.companion.cc.data.local.dao.MemoryVersionDao
import com.companion.cc.data.local.dao.MemoryRelationDao
import com.companion.cc.data.local.dao.MemoryRetrievalDao
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MemoryEvidenceEntity
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.data.local.entity.MemoryVersionEntity
import com.companion.cc.data.local.entity.MemoryRelationEntity
import com.companion.cc.data.local.entity.MemoryRetrievalTraceEntity
import com.companion.cc.data.local.entity.MemoryRetrievalFeedbackEntity
import kotlinx.coroutines.flow.Flow
import com.google.gson.Gson
import java.security.MessageDigest

data class MemoryReviewDraft(
    val id: String,
    val scopeKey: String,
    val kind: String,
    val title: String,
    val content: String,
    val confidence: Double,
    val proposalHash: String,
    val status: String = "pending",
    val sourceIdsJson: String = "[]"
)

internal data class MemoryCaptureResult(val saved: Int, val pending: Int)

private val explicitPreference = Regex("我(?:最|更|很)?(?:喜欢|不喜欢|偏好|爱吃|爱喝|讨厌)[一-龥a-zA-Z]{1,20}[。！!]?")

class MemoryRepository(
    private val database: AppDatabase,
    private val sourceDao: MemorySourceDao,
    private val reviewDao: MemoryReviewDao,
    private val nodeDao: MemoryNodeDao,
    private val evidenceDao: MemoryEvidenceDao,
    private val versionDao: MemoryVersionDao,
    private val relationDao: MemoryRelationDao,
    private val retrievalDao: MemoryRetrievalDao
) {
    internal suspend fun proposeFromMessage(
        scope: String, sourceId: String, preference: MemoryCapturePreference
    ): MemoryCaptureResult = database.withTransaction {
        val source = sourceDao.currentSource(scope, sourceId)
            ?: return@withTransaction MemoryCaptureResult(0, 0)
        val sources = listOf(source)
        val statements = ReflectionEvidence.statements(scope, sources)
        // A tap confirms the source, not every claim in a long or mixed message.
        val candidates = statements.map {
            if (explicitPreference.matches(it.text)) ReflectionCandidate("preference", it.text, it.text, 1.0)
            else ReflectionCandidate("fact", it.text.take(32), it.text)
        }
        val reviews = ReflectionProposalWriter(reviewDao, nodeDao).write(scope, sources, candidates)
        captureAllowed(scope, preference, reviews)
    }

    /** Only newly written, evidence-checked proposals enter here, in the same transaction as their insert. */
    internal suspend fun captureAllowed(
        scope: String, preference: MemoryCapturePreference, reviews: List<MemoryReviewEntity>
    ): MemoryCaptureResult {
        var saved = 0
        for (review in reviews) {
            if (!preference.mayAutoCapture(review)) continue
            acceptReview(
                scopeKey = scope, reviewId = review.id, subjectRole = "user", subjectKey = "user",
                actor = "policy:auto-capture", note = "按角色记忆偏好自动保存"
            ).getOrThrow()
            saved++
        }
        return MemoryCaptureResult(saved, reviews.size - saved)
    }

    fun observePendingReviews(scopeKey: String): Flow<List<MemoryReviewEntity>> = observeReviews(scopeKey, deferred = false)

    fun observeDeferredReviews(scopeKey: String): Flow<List<MemoryReviewEntity>> = observeReviews(scopeKey, deferred = true)

    private fun observeReviews(scope: String, deferred: Boolean) =
        database.invalidationTrackerFlow("memory_reviews", "memory_sources", "messages").map {
            database.withTransaction {
                val rows = if (deferred) reviewDao.deferred(scope) else reviewDao.pending(scope)
                val visible = visibleSourceLists(scope, rows.map { it.sourceIdsJson })
                rows.filter { it.sourceIdsJson in visible }
            }
        }

    internal suspend fun countPending(scope: String, kind: String? = null): Int = database.withTransaction {
        val sources = reviewDao.pendingSources(scope, kind)
        val visible = visibleSourceLists(scope, sources)
        sources.count { it in visible }
    }

    // Android 8 SQLite does not guarantee json_each. Check distinct references in bounded batches,
    // inside the same snapshot as the review rows. One missing source hides the whole proposal.
    private suspend fun visibleSourceLists(scope: String, sources: List<String>): Set<String> {
        if (sources.isEmpty()) return emptySet()
        val references = sources.distinct().associateWith(::parseSourceIds)
        val ids = references.values.flatten().distinct()
        val current = hashSetOf<String>()
        for (batch in ids.chunked(900)) current.addAll(sourceDao.currentIds(scope, batch))
        return references.filterValues { current.containsAll(it) }.keys
    }

    /** Restore the original review lane atomically; conflicts must never become batchable. */
    suspend fun restoreReview(
        scopeKey: String,
        reviewId: String
    ): Result<Unit> = runCatching {
        require(reviewDao.restoreById(scopeKey, reviewId) == 1) { "未找到当前角色已延后的记忆" }
    }

    /** 到期自动恢复：延后超过 cooldown 的候选在打开审核页时回归待审核队列。 */
    suspend fun restoreDueDeferredReviews(
        scopeKey: String,
        cooldownMs: Long = 24L * 3_600_000L,
        now: Long = System.currentTimeMillis()
    ): Int = reviewDao.restoreDueDeferred(scopeKey, now - cooldownMs)

    /**
     * 叙事自演化只提交候选，不直接改写关系理解。
     * 用户在接受审核时才会关闭旧叙事并写入新版本，AI 不能替用户决定过去。
     */
    suspend fun evolveNarrative(
        scopeKey: String,
        content: String,
        confidence: Double,
        sourceIds: List<String>,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        require(content.isNotBlank()) { "narrative content must not be blank" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$scopeKey|narrative|$content".toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        reviewDao.insert(
            MemoryReviewEntity(
                id = "review:$digest",
                scopeKey = scopeKey,
                kind = com.companion.cc.domain.memory.NarrativeKinds.RELATIONSHIP,
                title = "关系理解候选",
                content = content,
                confidence = confidence,
                sourceIdsJson = Gson().toJson(sourceIds.distinct()),
                proposalHash = digest,
                createdAt = now
            )
        )
    }

    /** True while an AI narrative candidate is already waiting for the user. */
    suspend fun hasPendingNarrativeCandidate(scopeKey: String): Boolean =
        countPending(scopeKey, NarrativeKinds.RELATIONSHIP) > 0

    /** Bounded node hydration for retrieval traces. */
    suspend fun getNodesByIds(scopeKey: String, ids: List<String>): List<MemoryNodeEntity> =
        if (ids.isEmpty()) emptyList() else nodeDao.findByIdsForScope(scopeKey, ids)

    /** 读取当前生效的指定类型节点（供 Prompt 注入等一次性读取）。 */
    suspend fun getActiveNodesByKind(
        scopeKey: String,
        kind: String,
        limit: Int = 3,
        now: Long = System.currentTimeMillis()
    ): List<MemoryNodeEntity> = nodeDao.findActiveByKind(scopeKey, kind, now, limit)
    fun observeNodes(
        scopeKey: String,
        kind: String = "",
        query: String = "",
        status: String = "active",
        limit: Int = 100
    ): Flow<List<MemoryNodeEntity>> =
        nodeDao.observeFiltered(
            scopeKey = scopeKey,
            status = status,
            kind = kind,
            query = query,
            limit = limit
        )

    /** Match across the scoped active set *before* applying the window, including older details.
     * Only the number of placeholders varies; all text is bound and matched literally. */
    internal suspend fun recallCandidates(
        scopeKey: String, now: Long, terms: List<String>, limit: Int
    ): List<MemoryNodeEntity> {
        if (terms.isEmpty()) return emptyList()
        val placeholders = terms.joinToString(",") { "(?)" }
        val sql = """
            WITH topics(term) AS (VALUES $placeholders)
            SELECT n.* FROM memory_nodes n JOIN topics t
              ON instr(lower(n.title), t.term) > 0 OR instr(lower(n.content), t.term) > 0
            WHERE n.scopeKey = ? AND n.status = 'active' AND n.kind != ?
              AND $CURRENT_EVIDENCE
              AND n.validFrom <= ? AND (n.validUntil IS NULL OR n.validUntil > ?)
            GROUP BY n.id ORDER BY count(*) DESC, n.updatedAt DESC, n.id LIMIT ?
        """.trimIndent()
        return nodeDao.recallCandidates(SimpleSQLiteQuery(sql,
            arrayOf(*terms.toTypedArray(), scopeKey, NarrativeKinds.RELATIONSHIP, now, now, limit)))
    }

    suspend fun findNode(scopeKey: String, nodeId: String): MemoryNodeEntity? =
        nodeDao.findByIdForScope(scopeKey, nodeId)

    suspend fun getRetrievalTrace(
        scopeKey: String,
        traceId: String
    ): MemoryRetrievalTraceEntity? = retrievalDao.findTraceById(traceId)
        ?.takeIf { it.scopeKey == scopeKey }

    @Deprecated("Memory reads require an explicit user and character scope")
    suspend fun findNode(nodeId: String): MemoryNodeEntity? {
        error("Memory node scope is required for node=$nodeId")
    }

    suspend fun getEvidence(scopeKey: String, nodeId: String): List<MemoryEvidenceEntity> =
        evidenceDao.findForNodeInScope(scopeKey, nodeId)

    @Deprecated("Memory reads require an explicit user and character scope")
    suspend fun getEvidence(nodeId: String): List<MemoryEvidenceEntity> {
        error("Memory evidence scope is required for node=$nodeId")
    }

    suspend fun getVersions(scopeKey: String, nodeId: String): List<MemoryVersionEntity> =
        versionDao.findForNodeInScope(scopeKey, nodeId)

    @Deprecated("Memory reads require an explicit user and character scope")
    suspend fun getVersions(nodeId: String): List<MemoryVersionEntity> {
        error("Memory version scope is required for node=$nodeId")
    }

    suspend fun getRelations(scopeKey: String, nodeId: String): List<MemoryRelationEntity> =
        relationDao.findForNodeInScopeIncludingArchived(scopeKey, nodeId)

    @Deprecated("Memory reads require an explicit user and character scope")
    suspend fun getRelations(nodeId: String): List<MemoryRelationEntity> {
        error("Memory relation scope is required for node=$nodeId")
    }

    suspend fun createReview(draft: MemoryReviewDraft, createdAt: Long = System.currentTimeMillis()): String {
        val existing = reviewDao.findByProposalHash(draft.scopeKey, draft.proposalHash)
        if (existing != null) return existing.id
        val existingId = reviewDao.findByIdForScope(draft.scopeKey, draft.id)
        require(existingId == null) {
            "Memory review ID already exists in scope: ${draft.id}"
        }
        reviewDao.insert(
            MemoryReviewEntity(
                id = draft.id,
                scopeKey = draft.scopeKey,
                kind = draft.kind,
                title = draft.title,
                content = draft.content,
                confidence = draft.confidence,
                status = draft.status,
                sourceIdsJson = draft.sourceIdsJson,
                proposalHash = draft.proposalHash,
                createdAt = createdAt
            )
        )
        return draft.id
    }

    suspend fun createSourceAndReviewAtomically(
        source: MemorySourceEntity,
        review: MemoryReviewDraft,
        createdAt: Long = System.currentTimeMillis()
    ): String = database.withTransaction {
        require(source.scopeKey == review.scopeKey) {
            "Memory source and review must belong to the same scope"
        }
        sourceDao.insert(source)
        createReview(review, createdAt)
    }

    suspend fun acceptReview(
        scopeKey: String,
        reviewId: String,
        subjectRole: String,
        subjectKey: String,
        actor: String = "user",
        note: String = "accepted",
        now: Long = System.currentTimeMillis()
    ): Result<String> = runCatching {
        database.withTransaction {
            val review = requireNotNull(
                reviewDao.findByIdForScope(scopeKey, reviewId)
            ) { "Memory review not found in scope: $reviewId" }
            val nodeId = nodeIdFor(scopeKey, review.proposalHash)
            if (review.status == "accepted") {
                requireNotNull(nodeDao.findByIdForScope(scopeKey, nodeId)) {
                    "Accepted memory node is missing: $nodeId"
                }
                return@withTransaction nodeId
            }
            require(review.status == "pending" || review.status == "conflict") {
                "Memory review is already resolved"
            }
            val sourceIds = parseSourceIds(review.sourceIdsJson)
            sourceIds.forEach { sourceId ->
                requireNotNull(sourceDao.currentSource(scopeKey, sourceId)) {
                    "原文已删除或不在当前分支中，不能确认这条记忆。"
                }
            }
            // 自我叙事：同一主题的新叙事接受时取代旧叙事（旧节点关闭有效期，保留版本历史）
            if (review.kind == com.companion.cc.domain.memory.NarrativeKinds.RELATIONSHIP) {
                nodeDao.findActiveByKindAndSubject(scopeKey, review.kind, subjectRole, subjectKey)
                    .forEach { previous ->
                        nodeDao.update(
                            previous.copy(status = "superseded", validUntil = now, updatedAt = now)
                        )
                    }
            }
            val node = MemoryNodeEntity(
                id = nodeId, scopeKey = scopeKey, kind = review.kind,
                subjectRole = subjectRole, subjectKey = subjectKey, title = review.title,
                content = review.content, confidence = review.confidence,
                validFrom = now, createdAt = now, updatedAt = now
            )
            nodeDao.insert(node)
            evidenceDao.insertAll(sourceIds.map { sourceId ->
                MemoryEvidenceEntity(
                    nodeId = nodeId,
                    sourceId = sourceId,
                    summarySnapshot = review.content,
                    createdAt = now
                )
            })
            versionDao.insert(
                MemoryVersionEntity(
                    nodeId = nodeId, version = 1, kind = node.kind, title = node.title,
                    content = node.content, importance = node.importance, confidence = node.confidence,
                    validFrom = node.validFrom, validUntil = node.validUntil,
                    changeReason = note, actor = actor, createdAt = now
                )
            )
            reviewDao.update(review.copy(status = "accepted", resolvedAt = now, resolutionNote = note))
            nodeId
        }
    }

    @Deprecated("Review mutations require an explicit user and character scope")
    suspend fun acceptReview(
        reviewId: String,
        subjectRole: String,
        subjectKey: String,
        now: Long = System.currentTimeMillis()
    ): Result<String> = runCatching {
        error(
            "Memory review scope is required for review=$reviewId, " +
                "subjectRole=$subjectRole, subjectKey=$subjectKey, now=$now"
        )
    }

    suspend fun resolveReview(
        scopeKey: String,
        reviewId: String,
        status: String,
        note: String = "",
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        require(status in setOf("rejected", "deferred", "conflict"))
        val review = requireNotNull(
            reviewDao.findByIdForScope(scopeKey, reviewId)
        ) { "Memory review not found in scope: $reviewId" }
        require(review.status == "pending" || review.status == "conflict") {
            "Memory review is already resolved"
        }
        val keepConflict = status == "deferred" && review.status == "conflict"
        reviewDao.update(
            review.copy(
                status = if (keepConflict) "deferred_conflict" else status,
                resolvedAt = now,
                resolutionNote = if (keepConflict) review.resolutionNote else note
            )
        )
    }

    @Deprecated("Review mutations require an explicit user and character scope")
    suspend fun resolveReview(
        reviewId: String,
        status: String,
        note: String = "",
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        error(
            "Memory review scope is required for review=$reviewId, " +
                "status=$status, note=$note, now=$now"
        )
    }

    suspend fun addSource(source: MemorySourceEntity) = sourceDao.insert(source)

    suspend fun addEvidence(evidence: List<MemoryEvidenceEntity>) = evidenceDao.insertAll(evidence)

    suspend fun editNode(
        scopeKey: String,
        nodeId: String,
        title: String,
        content: String,
        importance: Int,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        val old = requireNotNull(nodeDao.findByIdForScope(scopeKey, nodeId)) {
            "Memory node not found in scope: $nodeId"
        }
        database.withTransaction {
            val updated = old.copy(
                title = title,
                content = content,
                importance = importance.coerceIn(0, 100),
                updatedAt = now,
                currentVersion = old.currentVersion + 1
            )
            nodeDao.update(updated)
            versionDao.insert(
                MemoryVersionEntity(
                    nodeId,
                    updated.currentVersion,
                    updated.kind,
                    updated.title,
                    updated.content,
                    updated.importance,
                    updated.confidence,
                    updated.validFrom,
                    updated.validUntil,
                    "user edited",
                    "user",
                    now
                )
            )
        }
    }

    @Deprecated("Node mutations require an explicit user and character scope")
    suspend fun editNode(
        nodeId: String,
        title: String,
        content: String,
        importance: Int,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        error(
            "Memory node scope is required for node=$nodeId, " +
                "title=$title, contentLength=${content.length}, importance=$importance, now=$now"
        )
    }

    suspend fun softDeleteNode(
        scopeKey: String,
        nodeId: String,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = setNodeStatus(scopeKey, nodeId, "deleted", "soft deleted", now)

    suspend fun suppressNode(
        scopeKey: String,
        nodeId: String,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = setNodeStatus(scopeKey, nodeId, "do_not_recall", "marked do not recall", now)

    suspend fun restoreNode(
        scopeKey: String,
        nodeId: String,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = setNodeStatus(scopeKey, nodeId, "active", "restored", now)

    @Deprecated("Node mutations require an explicit user and character scope")
    suspend fun softDeleteNode(nodeId: String, now: Long = System.currentTimeMillis()): Result<Unit> = runCatching {
        error("Memory node scope is required for node=$nodeId, status=deleted, now=$now")
    }

    @Deprecated("Node mutations require an explicit user and character scope")
    suspend fun restoreNode(nodeId: String, now: Long = System.currentTimeMillis()): Result<Unit> = runCatching {
        error("Memory node scope is required for node=$nodeId, status=active, now=$now")
    }

    suspend fun restoreVersion(
        scopeKey: String,
        nodeId: String,
        version: Int,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        val old = requireNotNull(nodeDao.findByIdForScope(scopeKey, nodeId)) {
            "Memory node not found in scope: $nodeId"
        }
        val target = versionDao.findForNodeInScope(scopeKey, nodeId)
            .firstOrNull { it.version == version }
            ?: error("Memory version not found in scope: $nodeId@$version")

        database.withTransaction {
            val updated = old.copy(
                kind = target.kind,
                title = target.title,
                content = target.content,
                importance = target.importance,
                confidence = target.confidence,
                validFrom = target.validFrom,
                validUntil = target.validUntil,
                updatedAt = now,
                currentVersion = old.currentVersion + 1
            )
            nodeDao.update(updated)
            versionDao.insert(
                target.copy(
                    version = updated.currentVersion,
                    changeReason = "restored version $version",
                    actor = "user",
                    createdAt = now
                )
            )
        }
    }


    suspend fun resolveRelation(
        scopeKey: String,
        relation: MemoryRelationEntity,
        accepted: Boolean,
        now: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        require(relation.scopeKey == scopeKey) {
            "Memory relation does not belong to scope: ${relation.scopeKey}"
        }
        val stored = requireNotNull(
            relationDao.findForKeyInScope(
                scopeKey = scopeKey,
                fromNodeId = relation.fromNodeId,
                toNodeId = relation.toNodeId,
                relationType = relation.relationType
            )
        ) {
            "Memory relation not found in scope"
        }
        require(stored.status == "proposed" || stored.status == "conflict") {
            "Memory relation is already resolved"
        }
        relationDao.update(
            stored.copy(
                status = if (accepted) "active" else "rejected",
                updatedAt = now
            )
        )
    }

    @Deprecated("Relation mutations require an explicit user and character scope")
    suspend fun resolveRelation(
        relation: MemoryRelationEntity,
        accepted: Boolean,
        now: Long = System.currentTimeMillis()
    ) {
        error(
            "Memory relation scope is required for ${relation.fromNodeId}->" +
                "${relation.toNodeId}/${relation.relationType}, accepted=$accepted, now=$now"
        )
    }

    suspend fun getRetrievalFeedback(
        scopeKey: String,
        nodeIds: List<String>
    ): List<MemoryRetrievalFeedbackEntity> =
        if (nodeIds.isEmpty()) emptyList()
        else retrievalDao.findFeedbackForNodes(scopeKey, nodeIds)

    suspend fun recordRetrieval(trace: MemoryRetrievalTraceEntity) = retrievalDao.insertTrace(trace)

    suspend fun recordFeedback(
        scopeKey: String,
        feedback: MemoryRetrievalFeedbackEntity
    ): Result<Unit> = runCatching {
        val normalizedFeedback = feedback.feedback.trim().lowercase()
        require(normalizedFeedback == "positive" || normalizedFeedback == "negative") {
            "Retrieval feedback must be positive or negative"
        }
        val trace = requireNotNull(retrievalDao.findTraceById(feedback.traceId)) {
            "Retrieval trace not found: ${feedback.traceId}"
        }
        require(trace.scopeKey == scopeKey) {
            "Retrieval trace does not belong to scope: ${trace.scopeKey}"
        }
        val selectedNodeIds = Gson().fromJson(
            trace.selectedNodeIdsJson,
            Array<String>::class.java
        )?.toSet().orEmpty()
        require(feedback.nodeId in selectedNodeIds) {
            "Retrieval feedback node was not selected by trace: ${feedback.nodeId}"
        }
        retrievalDao.insertFeedback(feedback.copy(feedback = normalizedFeedback))
    }

    private suspend fun setNodeStatus(
        scopeKey: String,
        nodeId: String,
        status: String,
        reason: String,
        now: Long
    ): Result<Unit> = runCatching {
        val old = requireNotNull(nodeDao.findByIdForScope(scopeKey, nodeId)) {
            "Memory node not found in scope: $nodeId"
        }
        database.withTransaction {
            val updated = old.copy(
                status = status,
                updatedAt = now,
                currentVersion = old.currentVersion + 1
            )
            nodeDao.update(updated)
            versionDao.insert(
                MemoryVersionEntity(
                    nodeId,
                    updated.currentVersion,
                    updated.kind,
                    updated.title,
                    updated.content,
                    updated.importance,
                    updated.confidence,
                    updated.validFrom,
                    updated.validUntil,
                    reason,
                    "user",
                    now
                )
            )
        }
    }

    companion object {
        fun nodeIdFor(scopeKey: String, proposalHash: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$scopeKey\u0000$proposalHash".toByteArray(Charsets.UTF_8))
            return "node:" + digest.joinToString("") { byte ->
                "%02x".format(byte.toInt() and 0xff)
            }
        }

        fun parseSourceIds(sourceIdsJson: String): List<String> {
            val sourceIds = Gson().fromJson(sourceIdsJson, Array<String>::class.java)
                ?: throw IllegalArgumentException("Memory source IDs must be a JSON array")
            return sourceIds.map { sourceId ->
                sourceId.trim().also {
                    require(it.isNotBlank()) { "Memory source ID must not be blank" }
                }
            }.distinct()
        }

        fun isConflictStatus(status: String): Boolean = status == "conflict"
    }
}
