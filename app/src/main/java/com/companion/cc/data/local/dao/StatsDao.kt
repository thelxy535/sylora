package com.companion.cc.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.companion.cc.data.local.entity.MessageEntity

@Dao
interface StatsDao {

    @Query("""
        SELECT COUNT(*) FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
    """)
    suspend fun getTotalMessages(userId: String): Int

    @Query("""
        SELECT COUNT(*) FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND role = 'user'
    """)
    suspend fun getUserMessages(userId: String): Int

    @Query("""
        SELECT COUNT(*) FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND role = 'assistant'
    """)
    suspend fun getAssistantMessages(userId: String): Int

    @Query("""
        SELECT COUNT(DISTINCT DATE(timestamp/1000, 'unixepoch'))
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
    """)
    suspend fun getTotalDays(userId: String): Int

    @Query("""
        SELECT companion_id, COUNT(*) as count,
               MAX(timestamp) as last_time
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        GROUP BY companion_id
    """)
    suspend fun getCompanionStats(userId: String): List<CompanionStatRow>

    @Query("""
        SELECT DATE(timestamp/1000, 'unixepoch') as date,
               COUNT(*) as count
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        GROUP BY date
        ORDER BY date DESC
    """)
    suspend fun getMessageCountByDate(userId: String): List<DateCountRow>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
          AND DATE(timestamp/1000, 'unixepoch') = :date
        ORDER BY timestamp ASC
    """)
    suspend fun getMessagesByDate(userId: String, date: String): List<MessageEntity>

    @Query("""
        DELETE FROM messages
        WHERE user_id = :userId
    """)
    suspend fun deleteAllMessages(userId: String)

    @Query("""
        SELECT COUNT(*) FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND companion_id = :companionId
    """)
    suspend fun getTotalMessagesForCompanion(userId: String, companionId: String): Int

    @Query("""
        SELECT COUNT(DISTINCT DATE(timestamp/1000, 'unixepoch'))
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND companion_id = :companionId
    """)
    suspend fun getTotalDaysForCompanion(userId: String, companionId: String): Int

    @Query("""
        SELECT companion_id, COUNT(*) as count,
               MAX(timestamp) as last_time
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND companion_id = :companionId
        GROUP BY companion_id
    """)
    suspend fun getCompanionStatsForCompanion(userId: String, companionId: String): List<CompanionStatRow>

    @Query("""
        SELECT DATE(timestamp/1000, 'unixepoch') as date,
               COUNT(*) as count
        FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*' AND companion_id = :companionId
        GROUP BY date
        ORDER BY date DESC
    """)
    suspend fun getMessageCountByDateForCompanion(userId: String, companionId: String): List<DateCountRow>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
          AND companion_id = :companionId
          AND DATE(timestamp/1000, 'unixepoch') = :date
        ORDER BY timestamp ASC
    """)
    suspend fun getMessagesByDateForCompanion(
        userId: String,
        companionId: String,
        date: String
    ): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
          AND companion_id = :companionId
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getMessagesForCompanion(userId: String, companionId: String): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getAllMessagesForUser(userId: String): List<MessageEntity>

    @Query("""
        DELETE FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
    """)
    suspend fun deleteAllMessagesForCompanion(userId: String, companionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

}

data class CompanionStatRow(
    val companion_id: String,
    val count: Int,
    val last_time: Long
)

data class DateCountRow(
    val date: String,
    val count: Int
)
