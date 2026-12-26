package com.companion.cc.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.companion.cc.data.local.entity.MemorySourceEntity

// Only message-backed sources depend on a live branch. Imported stand-alone evidence has no messageId.
internal const val CURRENT_SOURCE = """(s.messageId IS NULL OR EXISTS (
    SELECT 1 FROM messages m WHERE m.id = s.messageId AND m.origin NOT GLOB 'branch:*'
    AND s.scopeKey = 'user:' || m.user_id || ':companion:' || m.companion_id))"""

internal const val CURRENT_EVIDENCE = """NOT EXISTS (
    SELECT 1 FROM memory_evidence e LEFT JOIN memory_sources s ON s.id = e.sourceId AND s.scopeKey = n.scopeKey
    WHERE e.nodeId = n.id AND (s.id IS NULL OR NOT $CURRENT_SOURCE))"""

@Dao
interface MemorySourceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(source: MemorySourceEntity)

    @Query("DELETE FROM memory_sources WHERE scopeKey = :scopeKey")
    suspend fun deleteByScope(scopeKey: String): Int

    @Query("SELECT * FROM memory_sources WHERE scopeKey = :scopeKey ORDER BY occurredAt ASC, id ASC")
    suspend fun findAllInScope(scopeKey: String): List<MemorySourceEntity>

    @Query("SELECT DISTINCT scopeKey FROM memory_sources WHERE scopeKey LIKE :scopePrefix")
    suspend fun findScopes(scopePrefix: String): List<String>

    @Query("SELECT * FROM memory_sources s WHERE s.scopeKey = :scopeKey AND s.id = :id AND $CURRENT_SOURCE")
    suspend fun currentSource(scopeKey: String, id: String): MemorySourceEntity?

    @Query("SELECT s.id FROM memory_sources s WHERE s.scopeKey = :scopeKey AND s.id IN (:ids) AND $CURRENT_SOURCE")
    suspend fun currentIds(scopeKey: String, ids: List<String>): List<String>

    @Query("SELECT * FROM memory_sources s WHERE s.scopeKey = :scopeKey AND s.occurredAt <= :occurredAt AND $CURRENT_SOURCE ORDER BY occurredAt DESC, id DESC LIMIT :limit")
    suspend fun findRecentBefore(scopeKey: String, occurredAt: Long, limit: Int): List<MemorySourceEntity>

    @Query("SELECT * FROM memory_sources WHERE scopeKey = :scopeKey AND id = :id LIMIT 1")
    suspend fun findByIdForScope(scopeKey: String, id: String): MemorySourceEntity?

    @Query("SELECT * FROM memory_sources WHERE scopeKey = :scopeKey AND contentHash = :contentHash LIMIT 1")
    suspend fun findByContentHashInScope(scopeKey: String, contentHash: String): MemorySourceEntity?

    @Query("SELECT * FROM memory_sources WHERE id = :id")
    suspend fun findById(id: String): MemorySourceEntity?
}
