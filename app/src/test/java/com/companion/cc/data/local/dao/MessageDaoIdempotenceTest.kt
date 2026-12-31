package com.companion.cc.data.local.dao

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryEvidenceEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.data.local.entity.MessageTagEntity
import com.companion.cc.data.local.entity.TagEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MessageDaoIdempotenceTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `runtime retry with the same message id does not overwrite the first row`() = runTest {
        val dao = database.messageDao()
        dao.insertMessage(message(id = "m1", content = "first", isFavorited = false))
        dao.insertMessage(message(id = "m1", content = "retry", isFavorited = true))

        val stored = dao.getAllMessagesOnce("user-1", "companion-1")

        assertEquals(1, stored.size)
        assertEquals("first", stored.single().content)
        assertEquals(false, stored.single().isFavorited)
    }

    @Test fun lastChatReplyIgnoresOtherSpeakersBranchesFutureAndBusyTail() = runTest {
        val dao = database.messageDao()
        val row = message("a", "earlier", false).copy(role = "assistant", origin = "chat", timestamp = 100)
        val winner = row.copy(id = "b")
        dao.insertMessagesIgnoringExisting(listOf(row, winner, row.copy(id = "clock", timestamp = 300),
            row.copy(id = "other", userId = "another", timestamp = 102),
            row.copy(id = "char", companionId = "other", timestamp = 102),
            row.copy(id = "fork", origin = "branch:old", timestamp = 102),
            row.copy(id = "user", role = "user", timestamp = 102)) +
            (1..12).map { row.copy(id = "ping$it", origin = "proactive", timestamp = 102L + it) })
        assertEquals(null, dao.lastChatReply(row.userId, row.companionId, 99))
        assertEquals(winner, dao.lastChatReply(row.userId, row.companionId, 100))
        assertEquals(winner, dao.lastChatReply(row.userId, row.companionId, 299))
    }

    @Test fun nestedBranchesRetainMetadataAndHideInactiveSuffixes() = runTest {
        val dao = database.messageDao()
        val root = message("original:*", "old", true)
        val tail = message("tail", "old tail", false).copy(timestamp = 1001, replyToId = root.id)
        val edit = message("edited", "100%_", false).copy(timestamp = 1002)
        val reply = message("reply", "new", false).copy(timestamp = 1003, role = "assistant")
        val second = reply.copy(id = "second", content = "again", timestamp = 1004)
        dao.insertMessagesIgnoringExisting(listOf(root, tail))
        dao.replaceSuffix(root, tail.id, edit.id, listOf(edit, reply))
        dao.replaceSuffix(reply, reply.id, second.id, listOf(second))
        assertEquals(listOf(edit), dao.searchPage(root.userId, root.companionId, "%_", 10, 0))
        assertEquals(emptyList<MessageEntity>(), dao.searchPage(root.userId, root.companionId, "old", 10, 0))
        dao.replaceSuffix(edit, second.id, root.id, emptyList())
        assertEquals(listOf(root, tail), dao.getAllMessagesOnce(root.userId, root.companionId))
        dao.replaceSuffix(root, tail.id, edit.id, emptyList())
        assertEquals(listOf(edit, second), dao.getAllMessagesOnce(root.userId, root.companionId))
        assertEquals(reply.id, dao.alternatives(root.userId, root.companionId, second.id).single().id)
    }

    @Test fun collidingReplacementRollsBackArchive() = runTest {
        val dao = database.messageDao()
        val row = message("root", "visible", false)
        val existing = row.copy(id = "taken", userId = "someone-else")
        dao.insertMessagesIgnoringExisting(listOf(row, existing))
        val result = runCatching { dao.replaceSuffix(row, row.id, existing.id, listOf(row.copy(id = existing.id))) }
        assertEquals(true, result.isFailure)
        assertEquals(listOf(row), dao.getAllMessagesOnce(row.userId, row.companionId))
        assertEquals(listOf(existing), dao.getAllMessagesOnce(existing.userId, existing.companionId))
    }

    @Test fun evidenceTracksBranchVisibilityAndOwner() = runTest {
        val dao = database.messageDao()
        val row = message("original", "old", false)
        val alternate = row.copy(id = "alternate", content = "new")
        val scope = MemoryScopeKey.forCharacter(row.userId, row.companionId)
        dao.insertMessage(row)
        val tags = database.tagDao()
        tags.insertTag(TagEntity("t", row.userId, "收藏"))
        tags.addTagToMessage(MessageTagEntity(row.id, "t"))
        database.memorySourceDao().insert(MemorySourceEntity("source", scope, row.id, "old", "message", 1, "hash", 1))
        database.memoryNodeDao().insert(MemoryNodeEntity("node", scope, "fact", "user", "key", "title", "old",
            validFrom = 1, createdAt = 1, updatedAt = 1))
        database.memoryEvidenceDao().insertAll(listOf(MemoryEvidenceEntity("node", "source", createdAt = 1)))
        assertEquals(false, dao.hasDetachedEvidence(row.userId, row.companionId, scope))
        dao.replaceSuffix(row, row.id, alternate.id, listOf(alternate))
        assertEquals(true, dao.hasDetachedEvidence(row.userId, row.companionId, scope))
        assertEquals(listOf(alternate), database.statsDao().getAllMessagesForUser(row.userId))
        assertEquals(1, database.statsDao().getTotalMessagesForCompanion(row.userId, row.companionId))
        assertEquals(0, tags.getTagUsageCount("t"))
        assertEquals(emptyList<MessageEntity>(), tags.getMessagesByTag(row.userId, "t").first())
        assertEquals(null, database.memorySourceDao().currentSource(scope, "source"))
        assertEquals(emptyList<MemoryNodeEntity>(), database.memoryNodeDao().findActiveByKind(scope, "fact", 2, 4))
        assertEquals(false, dao.hasDetachedEvidence("other", row.companionId, MemoryScopeKey.forCharacter("other", row.companionId)))
        dao.replaceSuffix(alternate, alternate.id, row.id, emptyList())
        assertEquals(false, dao.hasDetachedEvidence(row.userId, row.companionId, scope))
        assertEquals(listOf(row), tags.getMessagesByTag(row.userId, "t").first())
        assertEquals("node", database.memoryNodeDao().findActiveByKind(scope, "fact", 2, 4).single().id)
        dao.deleteMessage(row.id)
        assertEquals(null, database.memorySourceDao().currentSource(scope, "source"))
        assertEquals(emptyList<MemoryNodeEntity>(), database.memoryNodeDao().findActiveByKind(scope, "fact", 2, 4))
    }

    private fun message(
        id: String,
        content: String,
        isFavorited: Boolean
    ) = MessageEntity(
        id = id,
        userId = "user-1",
        companionId = "companion-1",
        role = "user",
        content = content,
        timestamp = 1_000L,
        isFavorited = isFavorited
    )
}
