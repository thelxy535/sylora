package com.companion.cc.data.repository

import com.companion.cc.data.local.dao.MessageDao
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.Message
import javax.inject.Inject

/** Keyset windows keep locating a distant result independent of the length of the conversation. */
class ChatHistoryRepository @Inject constructor(private val dao: MessageDao) {
    suspend fun visible(user: String, character: String, ids: List<String>): List<Message> =
        if (ids.isEmpty()) emptyList() else dao.visibleRows(user, character, ids).map { it.toDomain() }

    suspend fun before(row: Message, limit: Int) =
        dao.before(row.userId, row.companionId, row.timestamp, row.id, limit).asReversed().map { it.toDomain() }

    suspend fun around(user: String, character: String, id: String): List<Message> {
        val row = visible(user, character, listOf(id)).singleOrNull() ?: return emptyList()
        return before(row, 30) + row + dao.after(user, character, row.timestamp, id, 30).map { it.toDomain() }
    }

    suspend fun search(user: String, character: String, query: String, offset: Int, limit: Int) =
        dao.searchPage(user, character, query, limit, offset).map { it.toDomain() }

    suspend fun alternatives(row: Message) =
        dao.alternatives(row.userId, row.companionId, row.id).map { it.toDomain() }

    suspend fun hasDetachedEvidence(user: String, character: String) =
        dao.hasDetachedEvidence(user, character, MemoryScopeKey.forCharacter(user, character))

    suspend fun replace(anchor: Message, expectedLast: String, replacement: List<Message>) =
        dao.replaceSuffix(anchor.toEntity(), expectedLast, replacement.first().id, replacement.map { it.toEntity() })

    suspend fun switch(anchor: Message, expectedLast: String, nextId: String) =
        dao.replaceSuffix(anchor.toEntity(), expectedLast, nextId, emptyList())
}
