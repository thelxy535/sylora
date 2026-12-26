package com.companion.cc.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.companion.cc.data.local.entity.MemoryReviewEntity

@Dao
interface MemoryReviewDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(review: MemoryReviewEntity)

    @Query("SELECT * FROM memory_reviews WHERE scopeKey = :scopeKey AND status IN ('pending', 'conflict') ORDER BY createdAt DESC")
    suspend fun pending(scopeKey: String): List<MemoryReviewEntity>

    @Query("SELECT sourceIdsJson FROM memory_reviews WHERE scopeKey = :scopeKey AND status IN ('pending', 'conflict') AND (:kind IS NULL OR kind = :kind)")
    suspend fun pendingSources(scopeKey: String, kind: String?): List<String>

    @Query("SELECT * FROM memory_reviews WHERE scopeKey = :scopeKey AND status IN ('deferred','deferred_conflict') ORDER BY createdAt DESC")
    suspend fun deferred(scopeKey: String): List<MemoryReviewEntity>

    @Query(
        "UPDATE memory_reviews SET status = CASE status WHEN 'deferred_conflict' THEN 'conflict' ELSE 'pending' END, resolvedAt = NULL " +
            "WHERE scopeKey = :scopeKey AND status IN ('deferred','deferred_conflict') AND COALESCE(resolvedAt, createdAt) <= :threshold"
    )
    suspend fun restoreDueDeferred(scopeKey: String, threshold: Long): Int

    @Query(
        "UPDATE memory_reviews SET status = CASE status WHEN 'deferred_conflict' THEN 'conflict' ELSE 'pending' END, resolvedAt = NULL " +
            "WHERE scopeKey = :scopeKey AND id = :id AND status IN ('deferred','deferred_conflict')"
    )
    suspend fun restoreById(scopeKey: String, id: String): Int

    @Query("DELETE FROM memory_reviews WHERE scopeKey = :scopeKey")
    suspend fun deleteByScope(scopeKey: String): Int

    @Query("SELECT * FROM memory_reviews WHERE scopeKey = :scopeKey ORDER BY createdAt ASC, id ASC")
    suspend fun findAllInScope(scopeKey: String): List<MemoryReviewEntity>

    @Query("SELECT * FROM memory_reviews WHERE scopeKey = :scopeKey AND proposalHash = :proposalHash LIMIT 1")
    suspend fun findByProposalHash(scopeKey: String, proposalHash: String): MemoryReviewEntity?

    @Query("SELECT * FROM memory_reviews WHERE scopeKey = :scopeKey AND id = :id LIMIT 1")
    suspend fun findByIdForScope(scopeKey: String, id: String): MemoryReviewEntity?

    @Query("SELECT * FROM memory_reviews WHERE id = :id")
    suspend fun findById(id: String): MemoryReviewEntity?

    @Update
    suspend fun update(review: MemoryReviewEntity)
}
