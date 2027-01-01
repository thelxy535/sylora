package com.companion.cc.data.story

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One row per story, owned by exactly one account. [payload] is the serialized
 * [com.companion.cc.domain.story.StoryWorld] so every field (待续写行动、场面、
 * 世界书、建议、回合) survives a round trip without a column-per-field schema
 * that would drop unknown data on restore.
 */
@Entity(
    tableName = "story_worlds",
    primaryKeys = ["userId", "id"],
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class StoryWorldEntity(
    val userId: String,
    val id: String,
    val updatedAt: Long,
    val favorite: Boolean,
    val payload: String
)

@Dao
interface StoryWorldDao {

    @Query("SELECT * FROM story_worlds WHERE userId = :owner ORDER BY updatedAt DESC, id ASC")
    fun observe(owner: String): Flow<List<StoryWorldEntity>>

    @Query("SELECT * FROM story_worlds WHERE userId = :owner ORDER BY updatedAt DESC, id ASC")
    suspend fun stories(owner: String): List<StoryWorldEntity>

    @Query("SELECT * FROM story_worlds WHERE userId = :owner AND id = :id LIMIT 1")
    suspend fun find(owner: String, id: String): StoryWorldEntity?

    @Query("SELECT COUNT(*) FROM story_worlds WHERE userId = :owner")
    suspend fun count(owner: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(story: StoryWorldEntity)

    @Query("SELECT id FROM story_worlds WHERE userId = :owner")
    suspend fun storyIds(owner: String): List<String>

    @Query(
        "UPDATE story_worlds SET payload = :payload, updatedAt = :updatedAt, favorite = :favorite " +
            "WHERE userId = :owner AND id = :id"
    )
    suspend fun update(owner: String, id: String, payload: String, updatedAt: Long, favorite: Boolean): Int

    @Query("DELETE FROM story_worlds WHERE userId = :owner AND id = :id")
    suspend fun delete(owner: String, id: String): Int
}
