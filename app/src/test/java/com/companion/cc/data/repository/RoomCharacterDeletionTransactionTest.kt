package com.companion.cc.data.repository

import androidx.room.Room
import com.companion.cc.data.group.GroupLineEntity
import com.companion.cc.data.group.GroupMemberEntity
import com.companion.cc.data.group.GroupRoomEntity
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.database.LifeEntry
import com.companion.cc.data.local.entity.CharacterCleanupTaskEntity
import com.companion.cc.data.local.entity.CharacterMemoryCapsuleEntity
import com.companion.cc.data.mapper.CustomCharacterMapper
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.PersonalityTraits
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class RoomCharacterDeletionTransactionTest {
    private lateinit var database: AppDatabase
    private lateinit var transaction: RoomCharacterDeletionTransaction

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        transaction = RoomCharacterDeletionTransaction(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun capsuleFactoryRunsInsideDeletionTransaction() = runTest {
        database.customCharacterDao().insert(CustomCharacterMapper.toEntity(character()))
        var factoryRanInsideTransaction = false

        val result = transaction.deleteAtomically(
            userId = "user-1",
            characterId = "character-1",
            capsuleFactory = {
                factoryRanInsideTransaction = database.inTransaction()
                capsule()
            },
            cleanupTask = cleanupTask()
        )

        assertTrue(result)
        assertTrue(factoryRanInsideTransaction)
    }

    private val milestone = LifeEntry("user-1", "character-1", 20123L, "绘画", "画好底稿", "上色", "办展")
    private val peer = milestone.copy(characterId = "character-2")
    private val otherOwner = milestone.copy(userId = "user-2")

    private suspend fun seedHistory() {
        database.lifeDao().add(listOf(milestone, peer, otherOwner))
        val groups = database.groupDao()
        groups.insertRoom(GroupRoomEntity("room", "user-1", "画室", "CHAT", 1L, 1L))
        val members = listOf(milestone, peer).mapIndexed { i, entry ->
            GroupMemberEntity("room", "user-1", entry.characterId, 0L, 1L, i)
        }
        groups.insertMembers(members)
        groups.insertLines(members.mapIndexed { i, member ->
            GroupLineEntity("line-$i", i + 1L, "room", "user-1", member.characterId,
                "画友$i", "今天画了什么？", 2L, true)
        })
    }

    private suspend fun history(entry: LifeEntry) =
        database.lifeDao().through(entry.userId, entry.characterId, Long.MAX_VALUE, 10)

    @Test
    fun deletionClearsOnlyThisCharactersLifeAndGroupFootprint() = runTest {
        database.customCharacterDao().insert(CustomCharacterMapper.toEntity(character()))
        seedHistory()
        assertTrue(transaction.deleteAtomically("user-1", "character-1", ::capsule, cleanupTask()))
        assertTrue(history(milestone).isEmpty())
        assertEquals(listOf(peer), history(peer))
        assertEquals(listOf(otherOwner), history(otherOwner))
        val groups = database.groupDao()
        assertEquals(listOf("character-2"), groups.members("user-1", "room").map { it.characterId })
        assertEquals(listOf("character-2"), groups.allLines("user-1", "room").map { it.senderId })
        assertEquals(capsule(), database.characterMemoryCapsuleDao().findById("user-1", "capsule-1"))
        assertEquals(cleanupTask(), database.characterCleanupTaskDao().findById("user-1", "cleanup-1"))
    }

    @Test
    fun finalOwnershipCheckFailureRollsBackLifeGroupsCapsuleAndCleanup() = runTest {
        // Leave history in place but no matching character: the final DELETE affects zero rows.
        seedHistory()
        assertFalse(transaction.deleteAtomically("user-1", "character-1", ::capsule, cleanupTask()))
        assertEquals(listOf(milestone), history(milestone))
        val groups = database.groupDao()
        assertEquals(listOf("character-1", "character-2"), groups.members("user-1", "room").map { it.characterId })
        assertEquals(listOf("line-0", "line-1"), groups.allLines("user-1", "room").map { it.id })
        assertNull(database.characterMemoryCapsuleDao().findById("user-1", "capsule-1"))
        assertNull(database.characterCleanupTaskDao().findById("user-1", "cleanup-1"))
    }

    private fun capsule() = CharacterMemoryCapsuleEntity(
        id = "capsule-1",
        userId = "user-1",
        sourceCharacterId = "character-1",
        schemaVersion = 2,
        revivalTokenHash = "hash",
        encryptedRevivalToken = "token",
        encryptedPayload = "payload",
        createdAt = 1L,
        deletedAt = 1L
    )

    private fun cleanupTask() = CharacterCleanupTaskEntity(
        id = "cleanup-1",
        userId = "user-1",
        characterId = "character-1",
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun character() = CustomCharacter(
        id = "character-1",
        userId = "user-1",
        name = "Moss",
        avatar = null,
        description = "quiet",
        personality = PersonalityTraits.default(),
        backstory = "story",
        greetingMessage = "hello",
        exampleDialogues = emptyList(),
        voiceConfig = null,
        behaviorRules = null
    )
}
