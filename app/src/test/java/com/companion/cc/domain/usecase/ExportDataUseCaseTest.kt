package com.companion.cc.domain.usecase

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.model.ExportData
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class ExportDataUseCaseTest {
    private val repository = mock<MessageRepository>()
    private val settings = mock<SettingsManager>()
    private val characters = mock<com.companion.cc.domain.repository.CustomCharacterRepository>()
    private val memoryCapsules = mock<com.companion.cc.data.local.repository.MemoryCapsuleV2Builder>()
    private val storyStore = mock<StoryWorldStore> {
        onBlocking { stories(any()) } doReturn emptyList()
    }
    private val useCase = ExportDataUseCase(repository, settings, characters, memoryCapsules, mock {
        onBlocking { export(any()) } doReturn emptyList()
    }, storyStore)

    @Test
    fun exportIncludesFormalMemoryForEveryMessageCompanion() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("user-1"))
        whenever(settings.baseUrlFlow).thenReturn(flowOf("https://example.test"))
        whenever(settings.modelFlow).thenReturn(flowOf("model"))
        whenever(memoryCapsules.scopesForUser("user-1")).thenReturn(emptyList())
        whenever(repository.backupMessages("user-1")).thenReturn(
            listOf(
                com.companion.cc.domain.model.Message(
                    id = "message-1",
                    userId = "user-1",
                    companionId = "xiaocan",
                    role = com.companion.cc.domain.model.MessageRole.USER,
                    content = "hello",
                    timestamp = 1L
                )
            )
        )
        whenever(characters.getCharactersByUser("user-1")).thenReturn(flowOf(emptyList()))
        whenever(memoryCapsules.build("user:user-1:companion:xiaocan")).thenReturn(
            Result.success(
                com.companion.cc.domain.memory.MemoryCapsuleV2(
                    scopeKey = "user:user-1:companion:xiaocan"
                )
            )
        )

        val export = useCase()
        val payload = Json.decodeFromString(ExportData.serializer(), export)

        assertEquals("2.1", payload.version)
        assertEquals(1, payload.memoryCapsules.size)
        assertEquals(
            "user:user-1:companion:xiaocan",
            payload.memoryCapsules.single().scopeKey
        )
        assertEquals("", payload.settings.baseURL)
        assertEquals("", payload.settings.model)
    }

    @Test
    fun exportCarriesEveryStoryFieldForTheCurrentOwner() = runTest {
        val story = com.companion.cc.domain.story.StoryWorld(
            id = "world",
            title = "潮下城",
            setting = "城只在落潮时显现",
            opening = "灯塔亮起",
            cast = listOf(com.companion.cc.domain.story.StoryActor("guide", "阿棠", "守灯人")),
            protagonistId = "guide",
            playerId = "guide",
            pending = com.companion.cc.domain.story.StoryAction("p1", "guide", "我点亮灯"),
            updatedAt = 12,
            lore = listOf(com.companion.cc.domain.story.StoryLore("l1", listOf("灯"), "灯亮时退潮")),
            scene = com.companion.cc.domain.story.StoryScene("灯塔", "夜", listOf("guide")),
            suggestions = listOf("先看台阶")
        )
        whenever(settings.userIdFlow).thenReturn(flowOf("user-1"))
        whenever(memoryCapsules.scopesForUser("user-1")).thenReturn(emptyList())
        whenever(repository.backupMessages("user-1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("user-1")).thenReturn(flowOf(emptyList()))
        whenever(storyStore.stories("user-1")).thenReturn(listOf(story))

        val payload = Json.decodeFromString(ExportData.serializer(), useCase())

        assertEquals(listOf(story), payload.stories)
    }

    @Test
    fun exportNeverWritesApiKeyOrOtherCredentials() = runTest {
        whenever(settings.userIdFlow).thenReturn(flowOf("user-1"))
        whenever(settings.apiKeyFlow).thenReturn(flowOf("secret-api-key"))
        whenever(settings.baseUrlFlow).thenReturn(flowOf("https://example.test"))
        whenever(settings.modelFlow).thenReturn(flowOf("model"))
        whenever(memoryCapsules.scopesForUser("user-1")).thenReturn(emptyList())
        whenever(repository.backupMessages("user-1")).thenReturn(emptyList())
        whenever(characters.getCharactersByUser("user-1")).thenReturn(flowOf(emptyList()))

        val export = useCase()
        assertFalse(export.contains("secret-api-key"))
        assertFalse(export.contains("apiKey"))
        assertFalse(export.contains("https://example.test"))
    }
}