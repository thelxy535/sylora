package com.companion.cc.data.group

import androidx.room.Room
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.storyFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import com.companion.cc.data.backup.RoomDatabaseTransaction
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.repository.MemoryCapsuleV2Builder
import com.companion.cc.data.local.repository.MemoryCapsuleV2Importer
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.model.ExportData
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.usecase.ExportDataUseCase
import com.companion.cc.domain.usecase.ImportDataUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GroupBackupTest {
    @get:Rule val files = TemporaryFolder()
    private val legacyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var stories: StoryWorldStore
    private lateinit var database: AppDatabase
    private lateinit var store: GroupStore
    private lateinit var repository: MessageRepository
    private lateinit var settings: SettingsManager
    private lateinit var characters: CustomCharacterRepository
    private lateinit var memoryCapsules: MemoryCapsuleV2Builder
    private lateinit var memoryImporter: MemoryCapsuleV2Importer
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        store = GroupStore(database)
        stories = StoryWorldStore(database, PreferenceDataStoreFactory.create(scope = legacyScope) {
            File(files.root, "legacy.preferences_pb")
        })
        repository = mock { onBlocking { saveMessagesIgnoringExisting(emptyList()) } doReturn 0 }
        settings = mock()
        characters = mock()
        memoryCapsules = mock()
        memoryImporter = mock()
    }

    @After
    fun tearDown() {
        runBlocking { legacyScope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    @Test
    fun `export contains only the current account groups`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("u1"))
        whenever(repository.backupMessages("u1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("u1")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("u1")).thenReturn(emptyList())

        val room = store.create("u1", "我的群", listOf("a", "b"), GroupMode.CHAT)
        val line = store.append("u1", room, "a", "甲", "可以记住")
        store.remember("u1", room, line.id, true)
        val otherRoom = store.create("u2", "别人的群", listOf("a", "b"), GroupMode.CHAT)
        store.append("u2", otherRoom, "a", "甲", "别人的秘密")

        val raw = exporter()()
        val payload = json.decodeFromString<ExportData>(raw)

        assertEquals(1, payload.groups.size)
        val group = payload.groups.single()
        assertEquals(room, group.id)
        assertEquals("u1", group.userId)
        assertEquals(listOf("a", "b"), group.members.map { it.characterId })
        assertEquals(listOf("可以记住"), group.lines.map { it.text })
        assertTrue(group.lines.single().remembered)
        assertFalse(raw.contains("别人的群"))
        assertFalse(raw.contains("别人的秘密"))
    }

    @Test
    fun `restore rebinds groups and membership barriers to the current account`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("old"))
        whenever(repository.backupMessages("old")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("old")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("old")).thenReturn(emptyList())

        stories.create("old", storyFixture())
        stories.create("other", storyFixture().copy(id = "private"))
        val oldRoom = store.create("old", "旧群", listOf("a", "b"), GroupMode.CHAT)
        val beforeJoin = store.append("old", oldRoom, "a", "甲", "丙入群前")
        store.remember("old", oldRoom, beforeJoin.id, true)
        store.update("old", oldRoom, "旧群", listOf("a", "b", "c"), GroupMode.CHAT)
        val afterJoin = store.append("old", oldRoom, "c", "丙", "丙入群后")
        store.remember("old", oldRoom, afterJoin.id, true)
        val backup = json.decodeFromString<ExportData>(exporter()())
        store.delete("old", oldRoom)

        whenever(settings.userIdFlow).thenReturn(flowOf("new"))
        val imported = importer().restoreStrict(backup, "new")

        assertEquals(1, imported.groupsImported)
        assertEquals(1, imported.storiesImported)
        assertEquals(listOf(storyFixture()), stories.stories("new"))
        assertEquals(listOf(storyFixture()), stories.stories("old"))
        assertTrue(imported.ownerRebound)
        assertTrue(store.rooms("old").first().isEmpty())
        assertTrue(store.privateMemories("old", "a").isEmpty())
        val restored = store.rooms("new").first().single()
        assertEquals(oldRoom, restored.id)
        assertEquals("旧群", restored.name)
        assertEquals(listOf("a", "b", "c"), restored.memberIds)
        assertTrue(store.privateMemories("new", "a").contains("丙入群前"))
        assertTrue(store.privateMemories("new", "a").contains("丙入群后"))

        // The newly added member still cannot see lines from before joining.
        val cMemories = store.privateMemories("new", "c")
        assertTrue(cMemories.contains("丙入群后"))
        assertFalse(cMemories.contains("丙入群前"))
        assertEquals(listOf("丙入群后"), store.context("new", oldRoom, "c").lines.map { it.text })

        // Restoring the same backup again skips the existing room without duplicating lines.
        val repeated = importer().restoreStrict(backup, "new")
        assertEquals(0, repeated.groupsImported)
        assertEquals(0, repeated.storiesImported)
        assertEquals(1, repeated.storiesSkipped)
        assertEquals(2, store.lines("new", oldRoom, 20).first().size)
    }

    @Test
    fun `mixed account groups are rejected before any writes`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("u1"))
        whenever(repository.backupMessages("u1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("u1")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("u1")).thenReturn(emptyList())
        val room = store.create("u1", "群", listOf("a", "b"), GroupMode.CHAT)
        store.append("u1", room, null, "我", "hi")
        val backup = json.decodeFromString<ExportData>(exporter()())
        val mixed = backup.copy(groups = listOf(backup.groups.single().copy(userId = "stranger")))

        val error = runCatching { importer().restoreStrict(mixed, "u2") }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        assertTrue(store.rooms("u2").first().isEmpty())
    }

    @Test
    fun `conflict with another account rolls back earlier imported groups`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("old"))
        whenever(repository.backupMessages("old")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("old")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("old")).thenReturn(emptyList())
        val first = store.create("old", "第一群", listOf("a", "b"), GroupMode.CHAT)
        store.append("old", first, "a", "甲", "one")
        val second = store.create("old", "第二群", listOf("a", "b"), GroupMode.CHAT)
        store.append("old", second, "a", "甲", "two")
        // Force the non-conflicting room to be exported (and imported) before the conflicting one.
        database.groupDao().touchRoom("old", first, Long.MAX_VALUE / 2)
        database.groupDao().touchRoom("old", second, 1L)
        val backup = json.decodeFromString<ExportData>(exporter()())
        assertEquals(2, backup.groups.size)
        store.delete("old", first)
        store.delete("old", second)

        // Another account already owns the second room id.
        val conflicting = backup.groups.first { it.id == second }
        store.import("other", listOf(conflicting))

        whenever(settings.userIdFlow).thenReturn(flowOf("new"))
        val error = runCatching { importer().restoreStrict(backup, "new") }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(store.rooms("new").first().isEmpty())
        assertEquals(1, store.rooms("other").first().size)
        assertTrue(store.rooms("old").first().isEmpty())
    }

    @Test
    fun `invalid group backup is rejected before any writes`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("u1"))
        whenever(repository.backupMessages("u1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("u1")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("u1")).thenReturn(emptyList())
        val room = store.create("u1", "群", listOf("a", "b"), GroupMode.CHAT)
        store.append("u1", room, null, "我", "hi")
        val backup = json.decodeFromString<ExportData>(exporter()())
        val group = backup.groups.single()
        val invalidMembers = backup.copy(
            groups = listOf(group.copy(members = group.members + group.members.first()))
        )
        val invalidName = backup.copy(groups = listOf(group.copy(name = "x".repeat(41))))
        val duplicateLine = backup.copy(
            groups = listOf(group.copy(lines = group.lines + group.lines.first().copy(seq = 2L)))
        )

        listOf(invalidMembers, invalidName, duplicateLine).forEach { invalid ->
            val error = runCatching { importer().restoreStrict(invalid, "u1") }.exceptionOrNull()
            assertTrue("expected validation failure for $invalid", error is IllegalArgumentException)
        }
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        assertEquals(1, store.rooms("u1").first().size)
        assertEquals(1, store.lines("u1", room, 20).first().size)
    }

    @Test fun `deleted last speaker leaves a restorable room and no blind spot for the new member`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("u1"))
        whenever(repository.backupMessages("u1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("u1")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.scopesForUser("u1")).thenReturn(emptyList())
        val room = store.create("u1", "周末", listOf("a", "b"), GroupMode.CHAT)
        store.append("u1", room, null, "我", "旧话题")
        store.append("u1", room, "a", "甲", "最后一条")
        store.update("u1", room, "周末", listOf("a", "c"), GroupMode.CHAT)
        database.groupDao().deleteLinesBySender("u1", "a")
        database.groupDao().deleteMembershipsByCharacter("u1", "a")
        val backup = json.decodeFromString<ExportData>(exporter()())
        store.delete("u1", room)
        assertEquals(1, importer().restoreStrict(backup, "u1").groupsImported)
        assertEquals(listOf("c"), store.rooms("u1").first().single().memberIds)
        store.update("u1", room, "周末", listOf("c", "d"), GroupMode.CHAT)
        store.append("u1", room, null, "我", "新话题")
        assertEquals(listOf("新话题"), store.context("u1", room, "c").lines.map { it.text })
    }

    @Test fun `story capacity failure rolls back groups already inserted in this restore`() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("new"))
        repeat(StoryLimits.WORLDS) { stories.create("new", storyFixture().copy(id = "local-$it")) }
        val existing = stories.stories("new")
        val room = store.create("old", "跨设备", listOf("a", "b"), GroupMode.CHAT)
        val groups = store.export("old")
        store.delete("old", room)
        val payload = ExportData(exportDate = "today", userId = "old", messages = emptyList(),
            settings = com.companion.cc.domain.model.ExportSettings(), groups = groups, stories = listOf(storyFixture()))
        val failure = runCatching { importer().restoreStrict(payload, "new") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("上限"))
        assertTrue(store.rooms("new").first().isEmpty())
        assertEquals(existing, stories.stories("new"))
        stories.delete("new", existing.first().id)
        val restored = importer().restoreStrict(payload, "new")
        assertEquals(1, restored.storiesImported)
        assertEquals(room, store.rooms("new").first().single().id)
    }

    private fun exporter() = ExportDataUseCase(repository, settings, characters, memoryCapsules, store, stories)

    private fun importer() = ImportDataUseCase(
        repository,
        settings,
        characters,
        memoryImporter,
        RoomDatabaseTransaction(database),
        store,
        stories
    )
}
