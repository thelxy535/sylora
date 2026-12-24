package com.companion.cc.data.local.dao

import androidx.room.*
import com.companion.cc.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        ORDER BY timestamp ASC, id ASC
        LIMIT :limit OFFSET :offset
    """)
    fun getMessages(
        userId: String,
        companionId: String,
        limit: Int,
        offset: Int
    ): Flow<List<MessageEntity>>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    fun getLatestMessages(
        userId: String,
        companionId: String,
        limit: Int
    ): Flow<List<MessageEntity>>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getLatestMessagesOnce(
        userId: String,
        companionId: String,
        limit: Int
    ): List<MessageEntity>

    /** Bounded recent proactive messages; older ones stay reachable through search. */
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId AND origin = 'proactive'
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getProactiveMessagesOnce(
        userId: String,
        companionId: String,
        limit: Int
    ): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getAllMessagesOnce(
        userId: String,
        companionId: String
    ): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        AND timestamp BETWEEN :fromInclusive AND :toInclusive
        ORDER BY timestamp ASC, id ASC
        LIMIT :limit
    """)
    suspend fun getMessagesBetween(
        userId: String,
        companionId: String,
        fromInclusive: Long,
        toInclusive: Long,
        limit: Int
    ): List<MessageEntity>

    /** Bounded substring recall for request context; never streams the whole table. */
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId
        AND (:companionId IS NULL OR companion_id = :companionId)
        AND content LIKE '%' || :query || '%'
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun searchMessagesOnce(
        userId: String,
        companionId: String?,
        query: String,
        limit: Int
    ): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId
        ORDER BY timestamp ASC, id ASC
    """)
    fun getAllMessages(userId: String): Flow<List<MessageEntity>>


    /** Runtime message writes are idempotent: a retry must not overwrite user edits or favorites. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    /** Restore path: never overwrite an existing row's favorites/importance/metadata. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessagesIgnoringExisting(messages: List<MessageEntity>): List<Long>

    @Query("""
        SELECT companion_id FROM messages
        WHERE user_id = :userId
        ORDER BY timestamp DESC, id DESC
        LIMIT 1
    """)
    suspend fun getLatestCompanionId(userId: String): String?



    @Query("SELECT COUNT(*) FROM messages WHERE user_id = :userId")
    suspend fun getMessageCount(userId: String): Int

    @Query("SELECT COUNT(*) FROM messages WHERE user_id = :userId")
    fun observeMessageCount(userId: String): Flow<Int>

    @Query("DELETE FROM messages WHERE user_id = :userId")
    suspend fun deleteAllMessages(userId: String)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: String)

    @Query("DELETE FROM messages WHERE user_id = :userId AND companion_id = :companionId")
    suspend fun deleteMessagesByCompanion(userId: String, companionId: String)

    @Query("UPDATE messages SET importance = :importance WHERE id = :messageId")
    suspend fun updateMessageImportance(messageId: String, importance: Int)

    @Query("UPDATE messages SET is_favorited = :isFavorited WHERE id = :messageId")
    suspend fun updateMessageFavorite(messageId: String, isFavorited: Boolean)

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND is_favorited = 1
        ORDER BY timestamp DESC, id DESC
    """)
    fun getFavoritedMessages(userId: String): Flow<List<MessageEntity>>

    /**
     * 搜索消息
     *
     * @param userId 用户ID
     * @param companionId 伴侣ID（可选，为空则搜索所有对话）
     * @param query 搜索关键词
     * @return 匹配的消息列表
     */
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId
        AND (:companionId IS NULL OR companion_id = :companionId)
        AND content LIKE '%' || :query || '%'
        ORDER BY timestamp DESC, id DESC
        LIMIT 50
    """)
    fun searchMessages(
        userId: String,
        companionId: String?,
        query: String
    ): Flow<List<MessageEntity>>

    /**
     * 观察特定角色的最新消息
     *
     * @param userId 用户ID
     * @param companionId 角色ID
     * @return 最新消息的 Flow，如果没有消息则为 null
     */
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId
        ORDER BY timestamp DESC, id DESC
        LIMIT 1
    """)
    fun observeLatestMessage(userId: String, companionId: String): Flow<MessageEntity?>
}
