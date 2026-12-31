package com.companion.cc.data.local.dao

import androidx.room.*
import com.companion.cc.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

data class BodyReplyRow(val id: String, val timestamp: Long, val content: String, val action: String?)

@Dao
interface MessageDao {
    @Query("""
        SELECT id, timestamp, content, action FROM messages
        WHERE user_id = :owner AND companion_id = :character AND origin = 'chat' AND role = 'assistant'
          AND timestamp <= :now AND (timestamp > :after OR (timestamp = :after AND id > :afterId))
          AND (:anchorTime IS NULL OR timestamp < :anchorTime OR (timestamp = :anchorTime AND id < :anchorId))
        ORDER BY timestamp, id LIMIT :limit
    """)
    suspend fun bodyReplies(owner: String, character: String, now: Long, after: Long, afterId: String,
        anchorTime: Long?, anchorId: String?, limit: Int): List<BodyReplyRow>
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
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
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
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
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getLatestMessagesOnce(
        userId: String,
        companionId: String,
        limit: Int
    ): List<MessageEntity>

    @Query("""SELECT * FROM messages WHERE user_id = :userId AND companion_id = :companionId
        AND role = 'assistant' AND origin = 'chat' AND timestamp BETWEEN 1 AND :nowMs
        ORDER BY timestamp DESC, id DESC LIMIT 1""")
    suspend fun lastChatReply(userId: String, companionId: String, nowMs: Long): MessageEntity?

    /** Bounded recent proactive messages; older ones stay reachable through search. */
    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*' AND origin = 'proactive'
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
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getAllMessagesOnce(
        userId: String,
        companionId: String
    ): List<MessageEntity>

    @Query("""
        SELECT * FROM messages
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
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
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        AND (:companionId IS NULL OR companion_id = :companionId)
        AND instr(lower(content), lower(:query)) > 0
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun searchMessagesOnce(
        userId: String,
        companionId: String?,
        query: String,
        limit: Int
    ): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE user_id = :userId ORDER BY timestamp ASC, id ASC")
    suspend fun backupMessages(userId: String): List<MessageEntity>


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
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        ORDER BY timestamp DESC, id DESC
        LIMIT 1
    """)
    suspend fun getLatestCompanionId(userId: String): String?



    @Query("SELECT COUNT(*) FROM messages WHERE user_id = :userId AND origin NOT GLOB 'branch:*'")
    suspend fun getMessageCount(userId: String): Int

    @Query("SELECT COUNT(*) FROM messages WHERE user_id = :userId AND origin NOT GLOB 'branch:*'")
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
        WHERE user_id = :userId AND is_favorited = 1 AND origin NOT GLOB 'branch:*'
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
        WHERE user_id = :userId AND origin NOT GLOB 'branch:*'
        AND (:companionId IS NULL OR companion_id = :companionId)
        AND instr(lower(content), lower(:query)) > 0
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
        WHERE user_id = :userId AND companion_id = :companionId AND origin NOT GLOB 'branch:*'
        ORDER BY timestamp DESC, id DESC
        LIMIT 1
    """)
    fun observeLatestMessage(userId: String, companionId: String): Flow<MessageEntity?>

    @Query("""
        SELECT * FROM messages WHERE user_id = :user AND companion_id = :character
        AND origin NOT GLOB 'branch:*' AND id IN (:ids)
    """)
    suspend fun visibleRows(user: String, character: String, ids: List<String>): List<MessageEntity>

    @Query("""
        SELECT * FROM messages WHERE user_id = :user AND companion_id = :character
        AND origin NOT GLOB 'branch:*' AND (timestamp < :time OR (timestamp = :time AND id < :id))
        ORDER BY timestamp DESC, id DESC LIMIT :limit
    """)
    suspend fun before(user: String, character: String, time: Long, id: String, limit: Int): List<MessageEntity>

    @Query("""
        SELECT * FROM messages WHERE user_id = :user AND companion_id = :character
        AND origin NOT GLOB 'branch:*' AND (timestamp > :time OR (timestamp = :time AND id > :id))
        ORDER BY timestamp ASC, id ASC LIMIT :limit
    """)
    suspend fun after(user: String, character: String, time: Long, id: String, limit: Int): List<MessageEntity>

    @Query("""
        SELECT * FROM messages WHERE user_id = :user AND companion_id = :character
        AND origin NOT GLOB 'branch:*' AND instr(lower(content), lower(:query)) > 0
        ORDER BY timestamp DESC, id DESC LIMIT :limit OFFSET :offset
    """)
    suspend fun searchPage(user: String, character: String, query: String, limit: Int, offset: Int): List<MessageEntity>

    // A hidden suffix retains every row and its original metadata. Hex length-delimits arbitrary
    // imported IDs without treating their contents as wildcards. Only the active path is 'chat'.
    @Query("""
        SELECT * FROM messages WHERE user_id = :user AND companion_id = :character
        AND origin GLOB ('branch:' || hex(:active) || ':' || hex(id) || ':*')
        ORDER BY created_at DESC, id DESC
    """)
    suspend fun alternatives(user: String, character: String, active: String): List<MessageEntity>

    @Query("""
        UPDATE messages SET origin = 'branch:' || hex(:next) || ':' || hex(:active) || ':' || origin
        WHERE user_id = :user AND companion_id = :character AND origin NOT GLOB 'branch:*'
        AND (timestamp > :time OR (timestamp = :time AND id >= :active))
    """)
    suspend fun archiveSuffix(user: String, character: String, time: Long, active: String, next: String): Int

    @Query("""
        UPDATE messages SET origin = substr(origin, length('branch:' || hex(:active) || ':' || hex(:next) || ':') + 1)
        WHERE user_id = :user AND companion_id = :character
        AND origin GLOB ('branch:' || hex(:active) || ':' || hex(:next) || ':*')
    """)
    suspend fun restoreSuffix(user: String, character: String, active: String, next: String): Int

    @Query("""
        UPDATE messages SET origin = 'branch:' || hex(:next) || substr(origin, length('branch:' || hex(:active)) + 1)
        WHERE user_id = :user AND companion_id = :character AND origin GLOB ('branch:' || hex(:active) || ':*')
    """)
    suspend fun reparentAlternatives(user: String, character: String, active: String, next: String)

    // Fail closed if the memory service still has active facts derived from an inactive path.
    @Query("""
        SELECT EXISTS(SELECT 1 FROM memory_nodes n
        JOIN memory_evidence e ON e.nodeId = n.id JOIN memory_sources s ON s.id = e.sourceId
        WHERE n.scopeKey = :scope AND n.status = 'active' AND s.scopeKey = :scope AND s.messageId IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM messages m WHERE m.user_id = :user AND m.companion_id = :character
        AND m.id = s.messageId AND m.origin NOT GLOB 'branch:*'))
    """)
    suspend fun hasDetachedEvidence(user: String, character: String, scope: String): Boolean

    @Transaction
    suspend fun replaceSuffix(anchor: MessageEntity, expectedLastId: String, nextId: String, replacement: List<MessageEntity>) {
        val user = anchor.userId
        val character = anchor.companionId
        require(anchor.id != nextId && anchor.origin == "chat")
        check(visibleRows(user, character, listOf(anchor.id)).singleOrNull() == anchor)
        check(getLatestMessagesOnce(user, character, 1).singleOrNull()?.id == expectedLastId)
        check(archiveSuffix(user, character, anchor.timestamp, anchor.id, nextId) > 0)
        if (replacement.isEmpty()) {
            check(restoreSuffix(user, character, anchor.id, nextId) > 0)
            check(visibleRows(user, character, listOf(nextId)).size == 1)
        } else {
            require(replacement.first().id == nextId && replacement.all {
                it.userId == user && it.companionId == character && it.origin == "chat"
            })
            check(insertMessagesIgnoringExisting(replacement).none { it == -1L })
        }
        reparentAlternatives(user, character, anchor.id, nextId)
    }
}
