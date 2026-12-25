package com.companion.cc.domain.memory

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.local.dao.MemoryReviewDao
import com.companion.cc.data.local.dao.MemorySourceDao
import com.companion.cc.data.local.dao.ReflectionJobDao
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.repository.ReflectionProposalWriter
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.util.NotificationHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@HiltWorker
class ReflectionWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val currentUserProvider: CurrentUserProvider,
    private val database: AppDatabase,
    private val jobDao: ReflectionJobDao,
    private val sourceDao: MemorySourceDao,
    private val reviewDao: MemoryReviewDao,
    private val llmClient: ReflectionLlmClient,
    private val proposalWriter: ReflectionProposalWriter,
    private val memoryRepository: MemoryRepository,
    private val characterRepository: CustomCharacterRepository
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val userId = try {
            currentUserProvider.requireUserId()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            return Result.success()
        }
        val owner = "worker:${UUID.randomUUID()}"
        val requestedScope = inputData.getString("scopeKey")
        val scopes = if (requestedScope != null) listOf(requestedScope) else {
            sourceDao.findAllInScopePrefix("user:$userId:companion:%").map { it.scopeKey }.distinct()
        }
        var retryableFailure = false
        for (scopeKey in scopes) {
            // LIKE treats '_' and '%' as wildcards. Validate the exact owner before reading any jobs.
            if (!MemoryScopeKey.belongsToUser(scopeKey, userId)) continue
            val characterId = MemoryScopeKey.companionId(scopeKey) ?: continue
            val jobs = jobDao.findDue(scopeKey, System.currentTimeMillis(), MAX_JOBS_PER_RUN)
            val covered = mutableSetOf<String>()
            for (job in jobs.asReversed()) {
                if (currentUserProvider.requireUserId() != userId) return Result.success()
                val now = System.currentTimeMillis()
                if (jobDao.claim(job.id, scopeKey, owner, now + LEASE_MS, now) == 0) continue
                try {
                    if (job.sourceCursor in covered) {
                        jobDao.markCompleted(job.id, scopeKey, owner, now)
                        continue
                    }
                    val cursor = sourceDao.findByIdForScope(scopeKey, job.sourceCursor) ?: error("找不到反思来源")
                    val window = sourceDao.findRecentBefore(scopeKey, cursor.occurredAt, WINDOW_SIZE)
                    val statements = ReflectionEvidence.statements(scopeKey, window.asReversed())
                    val candidates = if (statements.isEmpty()) emptyList() else {
                        val transcript = statements.joinToString("\n") { it.text }
                        ReflectionResponseParser.parse(llmClient.reflect(transcript)).getOrThrow().candidates
                    }
                    check(currentUserProvider.requireUserId() == userId) { "当前用户已切换" }
                    val preference = MemoryCapturePreference.from(
                        characterRepository.getCharacterByIdForUser(characterId, userId)?.personality?.customTraits.orEmpty()
                    )
                    val written: List<MemoryReviewEntity> = database.withTransaction {
                        // A reclaimed lease or deleted character must not resurrect proposals from stale snapshots.
                        check(jobDao.markCompleted(job.id, scopeKey, owner, System.currentTimeMillis()) == 1)
                        if (candidates.isEmpty()) return@withTransaction emptyList()
                        val support = statements.mapTo(hashSetOf()) { it.sourceId }
                        val live = window.filter { it.id in support && sourceDao.findByIdForScope(scopeKey, it.id) == it }
                        val reviews = proposalWriter.write(scopeKey, live, candidates)
                        autoCaptureAllowedReviews(scopeKey, preference, reviews)
                        reviews
                    }
                    covered += coveredCursors(window)
                    if (written.isNotEmpty()) notifyInbox(scopeKey, preference)
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    val failedAt = System.currentTimeMillis()
                    val transient = error is java.io.IOException || error is retrofit2.HttpException
                    if (transient) {
                        retryableFailure = true
                        jobDao.requeue(job.id, scopeKey, owner, failedAt + RETRY_DELAY_MS, error.message, failedAt)
                    } else {
                        jobDao.markFailed(job.id, scopeKey, owner, error.message, failedAt)
                    }
                }
            }
        }
        return if (retryableFailure) Result.retry() else Result.success()
    }

    private suspend fun autoCaptureAllowedReviews(
        scopeKey: String,
        preference: MemoryCapturePreference,
        reviews: List<MemoryReviewEntity>
    ) {
        for (review in reviews) {
            if (!mayCapture(preference, review)) continue
            memoryRepository.acceptReview(
                scopeKey = scopeKey, reviewId = review.id, subjectRole = "user", subjectKey = "user",
                actor = "policy:auto-capture", note = "auto-captured under the user's memory preference"
            ).getOrThrow()
        }
    }

    private suspend fun notifyInbox(scopeKey: String, preference: MemoryCapturePreference) {
        NotificationHelper.sendMemoryInboxNotification(
            context = applicationContext,
            scopeKey = scopeKey,
            pendingCount = reviewDao.countPending(scopeKey),
            threshold = preference.notificationThreshold,
            cooldownMs = preference.notificationCooldownMs,
            now = System.currentTimeMillis()
        )
    }

    internal companion object {
        private const val MAX_JOBS_PER_RUN = 4
        private const val WINDOW_SIZE = 10
        private const val LEASE_MS = 5 * 60 * 1000L
        private const val RETRY_DELAY_MS = 15 * 60 * 1000L

        fun mayCapture(preference: MemoryCapturePreference, review: MemoryReviewEntity): Boolean =
            review.status == "pending" && preference.mayAutoCapture(review.kind, review.confidence) &&
                !ReviewInboxPolicy.isSensitive(review) && !ReflectionEvidence.isCorrection(review.content)

        /** Newest first. A boundary assistant row alone does not cover the preceding user turn. */
        fun coveredCursors(window: List<MemorySourceEntity>): Set<String> {
            val oldestUser = window.indexOfLast { it.contentSnapshot.startsWith("user: ") }
            return if (oldestUser < 0) emptySet() else window.take(oldestUser + 1).mapTo(hashSetOf()) { it.id }
        }
    }
}
