package com.companion.cc.data.local.repository

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.MemoryStory
import com.companion.cc.domain.memory.StoryEvidence
import com.companion.cc.domain.memory.StoryMessage
import com.companion.cc.domain.memory.buildMemoryStory
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest

/** Read only. An invalidation replaces the entire projection, including its evidence and vetoes. */
class MemoryStoryQuery @Inject constructor(private val database: AppDatabase) {
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observe(user: String, character: String): Flow<MemoryStory> {
        val scope = MemoryScopeKey.forCharacter(user, character)
        return database.invalidationTrackerFlow(
            "messages", "memory_nodes", "memory_evidence", "memory_sources", "memory_reviews", "memory_versions"
        ).transformLatest {
            // Recheck expiry and the local week boundary even when no new rows arrive.
            while (true) {
                val zone = ZoneId.systemDefault()
                val now = System.currentTimeMillis()
                val (story, next) = database.withTransaction {
                    val nodes = database.memoryNodeDao().findAllInScope(scope)
                    val hidden = mutableListOf<String>()
                    val withheld = hashSetOf<String>()
                    database.query(SimpleSQLiteQuery("""
                        SELECT sourceIdsJson, content FROM memory_reviews
                        WHERE scopeKey = ? AND status != 'accepted'
                    """, arrayOf(scope))).use { cursor ->
                        while (cursor.moveToNext()) {
                            withheld.addAll(MemoryRepository.parseSourceIds(cursor.getString(0)))
                            hidden.add(cursor.getString(1))
                        }
                    }
                    database.query(SimpleSQLiteQuery("""
                        SELECT v.content FROM memory_versions v JOIN memory_nodes n ON n.id = v.nodeId
                        WHERE n.scopeKey = ? AND v.version < n.currentVersion AND v.content != n.content
                    """, arrayOf(scope))).use { cursor ->
                        while (cursor.moveToNext()) hidden.add(cursor.getString(0))
                    }
                    val vetoes = hashSetOf<String>()
                    val links = mutableListOf<StoryEvidence>()
                    if (withheld.isNotEmpty()) {
                        database.query(SimpleSQLiteQuery("""
                            SELECT id, messageId FROM memory_sources WHERE scopeKey = ? AND messageId IS NOT NULL
                        """, arrayOf(scope))).use { cursor ->
                            while (cursor.moveToNext()) {
                                if (cursor.getString(0) in withheld) vetoes.add(cursor.getString(1))
                            }
                        }
                    }
                    // Keep a null link when the source is missing or belongs to another scope: fail closed.
                    database.query(SimpleSQLiteQuery("""
                        SELECT e.nodeId, s.messageId FROM memory_nodes n
                        JOIN memory_evidence e ON e.nodeId = n.id
                        LEFT JOIN memory_sources s ON s.id = e.sourceId AND s.scopeKey = n.scopeKey
                        WHERE n.scopeKey = ?
                    """, arrayOf(scope))).use { cursor ->
                        while (cursor.moveToNext()) links.add(StoryEvidence(cursor.getString(0), cursor.getString(1)))
                    }
                    // Stream the narrow projection; do not retain the transcript, vision analysis or snapshots.
                    val story = database.query(SimpleSQLiteQuery("""
                        SELECT id, role, timestamp, content, is_favorited, image_url, reply_to_id FROM messages
                        WHERE user_id = ? AND companion_id = ? AND origin = 'chat' AND is_dual_conversation = 0
                            AND role IN ('user', 'assistant') AND timestamp <= ?
                        ORDER BY timestamp, id
                    """, arrayOf(user, character, now))).use { cursor ->
                        val messages = generateSequence {
                            if (!cursor.moveToNext()) null else StoryMessage(
                                cursor.getString(0), user, character, cursor.getString(1), cursor.getLong(2),
                                cursor.getString(3), cursor.getInt(4) != 0, cursor.getString(5), cursor.getString(6)
                            )
                        }
                        buildMemoryStory(user, character, now, zone, nodes, links, vetoes, hidden, messages)
                    }
                    var next = story.today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    for (node in nodes) {
                        if (node.validFrom > now) next = minOf(next, node.validFrom)
                        node.validUntil?.let { if (it > now) next = minOf(next, it) }
                    }
                    story to next
                }
                emit(story)
                delay((next - System.currentTimeMillis()).coerceAtLeast(1L))
            }
        }.flowOn(Dispatchers.IO).buffer(0)
    }
}
