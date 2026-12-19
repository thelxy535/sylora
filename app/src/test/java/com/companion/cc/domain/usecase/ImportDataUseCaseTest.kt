package com.companion.cc.domain.usecase

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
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
    private val useCase = ImportDataUseCase(repository, settings, characters, memoryImporter)

    @Test
    fun validPayloadRebindsMessagesToCurrentUser() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        val result = useCase(payload(owner = "local-user"))

        assertTrue(result is ImportResult.Success)
        val saved = argumentCaptor<List<com.companion.cc.domain.model.Message>>()
        verify(repository).saveMessagesIgnoringExisting(saved.capture())
        val message = saved.firstValue.single()
        assertEquals("local-user", message.userId)
        assertEquals("custom-character", message.companionId)
        assertEquals(80, message.importance)
        assertTrue(message.isFavorited)
        assertEquals("proactive", message.origin)
        assertEquals(7L, message.createdAt)
    }

    @Test
    fun foreignOwnerIsReboundInsteadOfRejected() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)

        val result = useCase(payload(owner = "other-user"))

        assertTrue(result is ImportResult.Success)
        assertTrue((result as ImportResult.Success).ownerRebound)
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

        val result = useCase(payloadWithMemory(owner = "other-user"))

        assertTrue(result is ImportResult.Success)
        val success = result as ImportResult.Success
        assertEquals(1, success.memoryCapsulesImported)
        assertEquals(2, success.memoriesImported)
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
    fun memoryFailureKeepsImportedMessagesAndReportsPartialRestore() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))
        whenever(repository.saveMessagesIgnoringExisting(any())).thenReturn(1)
        whenever(memoryImporter.importCapsule(any(), any(), any())).thenReturn(
            Result.failure(IllegalStateException("scope collision"))
        )

        val result = useCase(payloadWithMemory(owner = "local-user"))

        assertTrue(result is ImportResult.Success)
        assertEquals(1, (result as ImportResult.Success).messagesImported)
        assertEquals("scope collision", result.memoryError)
    }

    @Test
    fun unsupportedVersionIsRejectedBeforeAnyWrites() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("local-user"))

        val result = useCase(payload(owner = "local-user", version = "3.0"))

        assertTrue(result is ImportResult.Error)
        assertTrue((result as ImportResult.Error).message.contains("版本"))
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        verify(settings, never()).saveBaseUrl(any())
        verify(settings, never()).saveModel(any())
    }

    @Test
    fun malformedJsonDoesNotWriteAnything() = runTest {
        val result = useCase("{not-json")

        assertTrue(result is ImportResult.Error)
        verify(repository, never()).saveMessagesIgnoringExisting(any())
        verify(settings, never()).saveApiKey(any())
        verify(settings, never()).saveBaseUrl(any())
        verify(settings, never()).saveModel(any())
    }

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