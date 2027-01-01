package com.companion.cc.domain.usecase

import com.companion.cc.data.backup.DatabaseTransaction
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.story.StoryRestoreReport
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.model.ExportData
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.story.StoryWorld
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ImportDataUseCaseTest {
    private val repository = mock<MessageRepository>()
    private val settings = mock<SettingsManager>()
    private val characters = mock<CustomCharacterRepository>()
    private val memoryImporter = mock<com.companion.cc.data.local.repository.MemoryCapsuleV2Importer>()
    private val storyStore = mock<StoryWorldStore>()
    private val importer = ImportDataUseCase(repository, settings, characters, memoryImporter, DirectTransaction, mock(), storyStore)
    private suspend fun restore(text: String) = importer.restoreStrict(json.decodeFromString<ExportData>(text), "local-user")

    @Test
    fun validPayloadRebindsMessagesToCurrentUser() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        val result = restore(payload(owner = "local-user").replace("\"user\"", "\" user \""))

        assertEquals(1, result.messagesImported)
        val saved = argumentCaptor<List<com.companion.cc.domain.model.Message>>()
        verify(repository).saveMessagesIgnoringExisting(saved.capture())
        val message = saved.firstValue.single()
        assertEquals("local-user", message.userId)
        assertEquals("custom-character", message.companionId)
        assertEquals(com.companion.cc.domain.model.MessageRole.USER, message.role)
        assertEquals(80, message.importance)
        assertTrue(message.isFavorited)
        assertEquals("proactive", message.origin)
        assertEquals(7L, message.createdAt)
    }

    @Test
    fun archivedBranchOriginAndReplyLinkArePreserved() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        val branchOrigin = "branch:6161:7831:chat"
        val payload = payload(owner = "local-user")
            .replace("\"origin\": \"proactive\"", "\"origin\": \"$branchOrigin\"")
            .replace("\"id\": \"message-1\"", "\"id\": \"message-1\",\n              \"replyToId\": \"message-0\"")

        val result = restore(payload)

        assertEquals(1, result.messagesImported)
        val saved = argumentCaptor<List<com.companion.cc.domain.model.Message>>()
        verify(repository).saveMessagesIgnoringExisting(saved.capture())
        val message = saved.firstValue.single()
        assertEquals("message-1", message.id)
        assertEquals(branchOrigin, message.origin)
        assertEquals("message-0", message.replyToId)
        assertEquals("local-user", message.userId)
    }

    @Test
    fun foreignOwnerIsReboundInsteadOfRejected() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        val result = restore(payload(owner = "other-user"))

        assertTrue(result.ownerRebound)
        verify(repository).saveMessagesIgnoringExisting(any())
    }

    @Test
    fun memoryCapsulesAreReboundToCurrentUserAndCounted() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        whenever(memoryImporter.importCapsule(any(), any(), any())).thenReturn(
            Result.success(
                com.companion.cc.data.local.repository.MemoryCapsuleV2Importer.Report(
                    insertedNodes = 2
                )
            )
        )

        val result = restore(payloadWithMemory(owner = "other-user"))

        assertEquals(1, result.memoryCapsulesImported)
        assertEquals(2, result.memoriesImported)
        val capsule = argumentCaptor<com.companion.cc.domain.memory.MemoryCapsuleV2>()
        verify(memoryImporter).importCapsule(
            capsule.capture(),
            eq("user:local-user:companion:custom-character"),
            eq(true)
        )
        assertEquals(
            "user:other-user:companion:custom-character",
            capsule.firstValue.scopeKey
        )
    }

    @Test
    fun accountChangeBeforeTransactionAbortsRestore() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("different-user"))
        val error = runCatching { restore(payload("local-user")) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        verify(repository, never()).saveMessagesIgnoringExisting(any())
    }

    @Test
    fun unsupportedVersionIsRejectedBeforeAnyWrites() = runTest {
        val error = runCatching { restore(payload("local-user", version = "3.0")) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException && error.message.orEmpty().contains("版本"))
        verify(repository, never()).saveMessagesIgnoringExisting(any())
    }

    @Test
    fun mixedOwnerRecordsAreRejectedBeforeAnyWrites() = runTest {
        val data = json.decodeFromString<ExportData>(payload("local-user"))
        val error = runCatching { importer.restoreStrict(data.copy(userId = "foreign"), "local-user") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        verify(repository, never()).saveMessagesIgnoringExisting(any())
    }

    @Test
    fun legacyApiKeyInSettingsIsIgnored() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        restore(
            payload(owner = "local-user").replace(
                "\"settings\": {",
                "\"settings\": {\n\"apiKey\": \"legacy-secret\","
            )
        )

        verify(settings, never()).saveCloudConfig(any(), any(), any())
    }

    @Test
    fun strictRestorePropagatesMemoryFailureAndSkipsSettings() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        whenever(memoryImporter.importCapsule(any(), any(), any())).thenReturn(
            Result.failure(IllegalStateException("scope collision"))
        )
        val strict = ImportDataUseCase(
            repository,
            settings,
            characters,
            memoryImporter,
            DirectTransaction,
            mock(),
            storyStore
        )
        val exportData = json.decodeFromString<ExportData>(payloadWithMemory("local-user"))

        try {
            strict.restoreStrict(exportData, "local-user")
            throw AssertionError("expected the transaction to fail")
        } catch (expected: IllegalStateException) {
            assertEquals("scope collision", expected.message)
        }
        verify(settings, never()).saveCloudConfig(any(), any(), any())
        verify(settings, never()).saveModel(any())
    }

    @Test
    fun strictRestoreRunsDatabaseWritesInsideOneTransaction() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        var insideTransaction = false
        val transaction = object : DatabaseTransaction {
            override suspend fun <T> run(block: suspend () -> T): T {
                assertTrue("transaction must not nest", !insideTransaction)
                insideTransaction = true
                try {
                    return block()
                } finally {
                    insideTransaction = false
                }
            }
        }
        whenever(repository.saveMessagesIgnoringExisting(any())).thenAnswer {
            assertTrue("message write must happen inside the transaction", insideTransaction)
            1
        }
        val strict = ImportDataUseCase(
            repository,
            settings,
            characters,
            memoryImporter,
            transaction,
            mock(),
            storyStore
        )
        val exportData = json.decodeFromString<ExportData>(payload("local-user"))

        val result = strict.restoreStrict(exportData, "local-user")

        assertEquals(1, result.messagesImported)
        verify(settings, never()).saveCloudConfig(any(), any(), any())
        verify(settings, never()).saveModel(any())
    }

    @Test
    fun duplicateCapsuleScopesAreRejectedBeforeAnyWrite() = runTest {
        val duplicatePayload = """
            {
              "version": "2.1",
              "exportDate": "2026-08-27",
              "userId": "local-user",
              "messages": [],
              "characters": [],
              "memoryCapsules": [
                {"format":"cc-switch.memory-capsule","schemaVersion":2,"scopeKey":"user:local-user:companion:a"},
                {"format":"cc-switch.memory-capsule","schemaVersion":2,"scopeKey":"user:local-user:companion:a"}
              ],
              "settings": {"baseURL": "https://example.test", "model": "model"}
            }
        """.trimIndent()
        val strict = ImportDataUseCase(
            repository,
            settings,
            characters,
            memoryImporter,
            DirectTransaction,
            mock(),
            storyStore
        )
        val exportData = json.decodeFromString<ExportData>(duplicatePayload)

        try {
            strict.restoreStrict(exportData, "local-user")
            throw AssertionError("expected validation failure")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("记忆范围"))
        }
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        verify(settings, never()).saveCloudConfig(any(), any(), any())
    }

    @Test
    fun olderBackupsWithoutStoriesWriteNothingToTheStoryStore() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        val result = restore(payload(owner = "local-user"))

        assertEquals(0, result.storiesImported)
        assertEquals(0, result.storiesSkipped)
        verify(storyStore, never()).restore(any(), any())
    }

    @Test
    fun legacyStoryBlobIsDrainedBeforeTheRestoreTransaction() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        var insideTransaction = false
        val transaction = object : DatabaseTransaction {
            override suspend fun <T> run(block: suspend () -> T): T {
                insideTransaction = true
                try {
                    return block()
                } finally {
                    insideTransaction = false
                }
            }
        }
        val strict = ImportDataUseCase(repository, settings, characters, memoryImporter, transaction, mock(), storyStore)

        strict.restoreStrict(json.decodeFromString<ExportData>(payload(owner = "local-user")), "local-user")

        verify(storyStore).ensureLegacyImported("local-user")
        verify(storyStore, never()).restore(any(), any())
    }

    @Test
    fun storiesAreReboundToTheCurrentUserAndCounted() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        whenever(storyStore.restore(any(), any())).thenReturn(StoryRestoreReport(imported = 2, skippedLocal = 1))

        val result = restore(payload(owner = "other-user").replace("\"settings\": {", "\"stories\": [$STORY], \"settings\": {"))

        assertTrue(result.ownerRebound)
        assertEquals(2, result.storiesImported)
        assertEquals(1, result.storiesSkipped)
        val restored = argumentCaptor<List<StoryWorld>>()
        verify(storyStore).restore(eq("local-user"), restored.capture())
        assertEquals(listOf("world"), restored.firstValue.map { it.id })
        assertEquals("灯塔", restored.firstValue.single().scene.location)
        assertEquals("我点亮灯", restored.firstValue.single().pending?.text)
        assertEquals(listOf("灯亮时潮水退去"), restored.firstValue.single().lore.map { it.text })
    }

    @Test
    fun duplicateStoryIdsAreRejectedBeforeAnyWrite() = runTest {
        val duplicate = "$STORY,$STORY".replace("\n", " ")
        val data = json.decodeFromString<ExportData>(
            payload(owner = "local-user").replace("\"settings\": {", "\"stories\": [$duplicate], \"settings\": {")
        )

        val error = runCatching { importer.restoreStrict(data, "local-user") }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException && error.message.orEmpty().contains("故事"))
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        verify(storyStore, never()).restore(any(), any())
        verify(storyStore, never()).ensureLegacyImported(any())
    }

    @Test
    fun storiesBeyondTheCapacityLimitAreRejectedBeforeAnyWrite() = runTest {
        val many = (0..com.companion.cc.domain.story.StoryLimits.WORLDS).joinToString(",") {
            STORY.replace("\"id\": \"world\"", "\"id\": \"world-$it\"")
        }
        val data = json.decodeFromString<ExportData>(
            payload(owner = "local-user").replace("\"settings\": {", "\"stories\": [$many], \"settings\": {")
        )

        val error = runCatching { importer.restoreStrict(data, "local-user") }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException && error.message.orEmpty().contains("故事"))
        verify(storyStore, never()).restore(any(), any())
    }

    @Test fun invalidSceneOrDuplicateActionCannotReachStorage() = runTest {
        val payload = json.decodeFromString<ExportData>(payload("local-user"))
        val story = json.decodeFromString<StoryWorld>(STORY)
        val pending = requireNotNull(story.pending)
        val turn = com.companion.cc.domain.story.StoryTurn(pending, listOf(com.companion.cc.domain.story.StoryBeat(null, "天亮了")))
        val invalid = listOf(story.copy(turns = listOf(turn)),
            story.copy(scene = story.scene.copy(present = listOf("guide", "guide"))),
            story.copy(scene = story.scene.copy(present = listOf("missing"))),
            story.copy(pending = pending.copy(targetId = "guest")),
            story.copy(cast = story.cast.map { it.copy(id = " "+it.id) }),
            story.copy(lore = listOf(story.lore.single().copy(keys = emptyList()))))
        for (bad in invalid) {
            val error = runCatching { importer.restoreStrict(payload.copy(stories = listOf(bad)), "local-user") }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
        }
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        verify(storyStore, never()).ensureLegacyImported(any())
    }

    private object DirectTransaction : DatabaseTransaction {
        override suspend fun <T> run(block: suspend () -> T): T = block()
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val STORY = """
        {
          "id": "world",
          "title": "潮下城",
          "setting": "城只在落潮时露出",
          "opening": "灯塔亮起",
          "cast": [
            {"id": "guide", "name": "阿棠", "description": "看守灯塔"},
            {"id": "guest", "name": "小舟", "description": ""}
          ],
          "protagonistId": "guide",
          "playerId": "guest",
          "turns": [],
          "pending": {"id": "p1", "actorId": "guest", "text": "我点亮灯", "intent": "ACT"},
          "updatedAt": 11,
          "lore": [{"id": "l1", "keys": ["灯塔"], "text": "灯亮时潮水退去"}],
          "scene": {"location": "灯塔", "time": "夜", "present": ["guide", "guest"]}
        }
    """.trimIndent()

    private fun payloadWithMemory(owner: String): String = """
        {
          "version": "2.1",
          "exportDate": "2026-08-27",
          "userId": "$owner",
          "messages": [],
          "characters": [],
          "memoryCapsules": [
            {
              "format": "cc-switch.memory-capsule",
              "schemaVersion": 2,
              "scopeKey": "user:$owner:companion:custom-character"
            }
          ],
          "settings": {
            "baseURL": "https://example.test",
            "model": "model"
          }
        }
    """.trimIndent()

    private fun payload(owner: String, version: String = "1.0"): String = """
        {
          "version": "$version",
          "exportDate": "2026-08-27",
          "userId": "$owner",
          "messages": [
            {
              "id": "message-1",
              "userId": "$owner",
              "companionId": "custom-character",
              "role": "user",
              "content": "hello",
              "timestamp": 1,
              "createdAt": 7,
              "importance": 80,
              "isFavorited": true,
              "origin": "proactive"
            }
          ],
          "settings": {
            "baseURL": "https://example.test",
            "model": "model"
          }
        }
    """.trimIndent()
}