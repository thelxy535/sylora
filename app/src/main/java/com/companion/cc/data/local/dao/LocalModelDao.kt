package com.companion.cc.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.companion.cc.data.local.entity.LocalModelEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalModelDao {
    @Query("SELECT * FROM local_models ORDER BY importedAt DESC")
    fun observeModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    suspend fun getModel(id: String): LocalModelEntity?

    @Query("SELECT * FROM local_models WHERE sha256 = :sha256 LIMIT 1")
    suspend fun getBySha256(sha256: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(model: LocalModelEntity)

    @Query("UPDATE local_models SET contextSize = :contextSize WHERE id = :id")
    suspend fun setContextSize(id: String, contextSize: Int): Int

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun delete(id: String): Int
}
