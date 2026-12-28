package com.companion.cc.data.local.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Only simulated character milestones. No conversation text, private mood or user facts. */
@Entity(tableName = "life_entries", primaryKeys = ["userId", "characterId", "wakeDay"])
data class LifeEntry(
    val userId: String, val characterId: String, val wakeDay: Long,
    val interest: String, val event: String, val nextPlan: String, val goal: String
)

@Dao
interface LifeDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(entries: List<LifeEntry>)

    @Query("SELECT * FROM life_entries WHERE userId=:owner AND characterId=:id AND wakeDay<=:day ORDER BY wakeDay DESC LIMIT :limit")
    suspend fun through(owner: String, id: String, day: Long, limit: Int): List<LifeEntry>

    @Query("DELETE FROM life_entries WHERE userId=:owner AND characterId=:id")
    suspend fun clear(owner: String, id: String)
}
