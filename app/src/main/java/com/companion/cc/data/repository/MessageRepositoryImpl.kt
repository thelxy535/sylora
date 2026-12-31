package com.companion.cc.data.repository

import com.companion.cc.data.local.dao.MessageDao
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class MessageRepositoryImpl @Inject constructor(
    private val messageDao: MessageDao
) : MessageRepository {

    override fun getMessages(
        userId: String,
        companionId: String,
        limit: Int,
        offset: Int
    ): Flow<List<Message>> {
        return messageDao.getMessages(userId, companionId, limit, offset)
            .map { entities ->
                entities.map { it.toDomain() }
            }
    }

    override fun getLatestMessages(
        userId: String,
        companionId: String,
        limit: Int
    ): Flow<List<Message>> {
        // DESC 取最新 N 条后翻回升序，供 reverseLayout 聊天列表使用
        return messageDao.getLatestMessages(userId, companionId, limit)
            .map { entities -> entities.map { it.toDomain() }.reversed() }
    }

    override suspend fun getLatestMessagesOnce(
        userId: String,
        companionId: String,
        limit: Int
    ): List<Message> = messageDao.getLatestMessagesOnce(userId, companionId, limit)
        .map { it.toDomain() }
        .reversed()

    override suspend fun lastChatReply(userId: String, companionId: String, nowMs: Long): Message? =
        messageDao.lastChatReply(userId, companionId, nowMs)?.toDomain()

    override suspend fun getProactiveMessagesOnce(
        userId: String,
        companionId: String,
        limit: Int
    ): List<Message> = messageDao.getProactiveMessagesOnce(userId, companionId, limit)
        .map { it.toDomain() }

    override suspend fun getAllMessagesOnce(
        userId: String,
        companionId: String
    ): List<Message> = messageDao.getAllMessagesOnce(userId, companionId)
        .map { it.toDomain() }

    override suspend fun getMessagesBetweenOnce(
        userId: String,
        companionId: String,
        fromInclusive: Long,
        toInclusive: Long,
        limit: Int
    ): List<Message> = messageDao.getMessagesBetween(
        userId = userId,
        companionId = companionId,
        fromInclusive = fromInclusive,
        toInclusive = toInclusive,
        limit = limit
    ).map { it.toDomain() }

    override suspend fun searchMessagesOnce(
        userId: String,
        companionId: String?,
        query: String,
        limit: Int
    ): List<Message> = messageDao.searchMessagesOnce(userId, companionId, query, limit)
        .map { it.toDomain() }
        .reversed()

    override suspend fun backupMessages(userId: String): List<Message> =
        messageDao.backupMessages(userId).map { it.toDomain() }

    override suspend fun saveMessage(message: Message) {
        messageDao.insertMessage(message.toEntity())
    }

    override suspend fun saveMessages(messages: List<Message>) {
        messageDao.insertMessages(messages.map { it.toEntity() })
    }

    override suspend fun saveMessagesIgnoringExisting(messages: List<Message>): Int {
        if (messages.isEmpty()) return 0
        return messageDao.insertMessagesIgnoringExisting(messages.map { it.toEntity() })
            .count { it != -1L }
    }

    override suspend fun getLatestCompanionId(userId: String): String? =
        messageDao.getLatestCompanionId(userId)

    override suspend fun getMessageCount(userId: String): Int =
        messageDao.getMessageCount(userId)

    override fun observeMessageCount(userId: String): Flow<Int> =
        messageDao.observeMessageCount(userId)

    override suspend fun deleteAllMessages(userId: String) {
        messageDao.deleteAllMessages(userId)
    }

    override suspend fun deleteMessage(messageId: String) {
        messageDao.deleteMessage(messageId)
    }

    override suspend fun deleteMessagesByCompanion(userId: String, companionId: String) {
        messageDao.deleteMessagesByCompanion(userId, companionId)
    }

    override suspend fun updateMessageImportance(messageId: String, importance: Int) {
        messageDao.updateMessageImportance(messageId, importance)
    }

    override fun searchMessages(
        userId: String,
        companionId: String?,
        query: String
    ): Flow<List<Message>> {
        return messageDao.searchMessages(userId, companionId, query)
            .map { entities ->
                entities.map { it.toDomain() }
            }
    }

    override suspend fun toggleMessageFavorite(messageId: String, isFavorited: Boolean) {
        messageDao.updateMessageFavorite(messageId, isFavorited)
    }

    override fun getFavoritedMessages(userId: String): Flow<List<Message>> =
        messageDao.getFavoritedMessages(userId).map { entities -> entities.map { it.toDomain() } }

    override fun observeLatestMessage(userId: String, companionId: String): Flow<Message?> =
        messageDao.observeLatestMessage(userId, companionId).map { it?.toDomain() }
}

internal fun MessageEntity.toDomain() = Message(
        id = id,
        userId = userId,
        companionId = companionId,
        role = if (role == "user") MessageRole.USER else MessageRole.ASSISTANT,
        content = content,
        timestamp = timestamp,
        emotion = emotion,
        mentionedOther = mentionedOther,
        isDualConversation = isDualConversation,
        replyToId = replyToId,
        createdAt = createdAt,
        importance = importance,
        action = action,
        imageUrl = imageUrl,
        imageAnalysis = imageAnalysis,
        isFavorited = isFavorited,
        origin = origin
    )

internal fun Message.toEntity() = MessageEntity(
        id = id,
        userId = userId,
        companionId = companionId,
        role = if (role == MessageRole.USER) "user" else "assistant",
        content = content,
        timestamp = timestamp,
        emotion = emotion,
        mentionedOther = mentionedOther,
        isDualConversation = isDualConversation,
        replyToId = replyToId,
        createdAt = createdAt,
        importance = importance,
        action = action,
        imageUrl = imageUrl,
        imageAnalysis = imageAnalysis,
        isFavorited = isFavorited,
        origin = origin
    )
