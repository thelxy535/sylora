package com.companion.cc.domain.memory

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.local.dao.MemorySourceDao
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.identity.CurrentUserProvider
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * 叙事定期自演化（V9PM 深度②）。
 *
 * 每日检查每个角色 scope：若当前叙事之后有新对话，则让模型基于
 * "当前叙事 + 近期对话窗口" 判断关系理解是否需要更新；有实质变化时
 * 只提交待审核候选，用户接受后才关闭旧叙事。模型输出不合法时跳过该 scope，不写脏数据。
 */
@HiltWorker
class NarrativeEvolutionWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val currentUserProvider: CurrentUserProvider,
    private val sourceDao: MemorySourceDao,
    private val repository: MemoryRepository,
    private val llmClient: ReflectionLlmClient
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val userId = runCatching { currentUserProvider.requireUserId() }.getOrNull()
            ?: return Result.success()
        val now = System.currentTimeMillis()
        val scopes = sourceDao.findScopes("user:$userId:companion:%")
        var retryableFailure = false

        scopes.forEach { scopeKey ->
            if (!MemoryScopeKey.belongsToUser(scopeKey, userId)) return@forEach
            if (currentUserProvider.requireUserId() != userId) return Result.success()
            val current = runCatching {
                repository.getActiveNodesByKind(scopeKey, NarrativeKinds.RELATIONSHIP, 1, now).firstOrNull()
            }.getOrNull()
            val latest = sourceDao.findRecentBefore(scopeKey, Long.MAX_VALUE, 1).firstOrNull()
                ?: return@forEach
            // 无新对话，或已有候选在等用户：不重复打扰。
            if (current != null && latest.occurredAt <= current.updatedAt) return@forEach
            if (repository.hasPendingNarrativeCandidate(scopeKey)) return@forEach

            val window = sourceDao.findRecentBefore(scopeKey, now, WINDOW_SIZE)
            val statements = ReflectionEvidence.statements(scopeKey, window.asReversed())
            if (statements.isEmpty()) return@forEach
            val transcript = statements.joinToString("\n") { it.text }
            val sources = statements.mapTo(linkedSetOf()) { it.sourceId }
            // A new narrative also depends on the evidence behind the previous one.
            current?.let { node -> repository.getEvidence(scopeKey, node.id).mapTo(sources) { it.sourceId } }
            val currentText = current?.content ?: "（还没有叙事，这是第一段关系理解）"

            runCatching {
                val raw = llmClient.complete(
                    systemPrompt = "你只输出合法 JSON。",
                    userPrompt = NarrativeEvolutionParser.evolutionPrompt(currentText, transcript),
                    maxTokens = 400
                )
                val parsed = NarrativeEvolutionParser.parse(raw).getOrThrow()
                if (parsed.changed && parsed.narrative.isNotBlank()) {
                    if (currentUserProvider.requireUserId() != userId) return Result.success()
                    if (sources.any { sourceDao.currentSource(scopeKey, it) == null }) return@forEach
                    repository.evolveNarrative(
                        scopeKey = scopeKey,
                        content = parsed.narrative,
                        confidence = 0.7,
                        sourceIds = sources.toList(),
                        now = System.currentTimeMillis()
                    ).getOrThrow()
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                val transient = error is java.io.IOException || error is retrofit2.HttpException
                if (transient) retryableFailure = true
                // 解析失败/无内容：跳过该 scope，不写脏数据
            }
        }
        return if (retryableFailure) Result.retry() else Result.success()
    }


    private companion object {
        const val WINDOW_SIZE = 30
    }
}
