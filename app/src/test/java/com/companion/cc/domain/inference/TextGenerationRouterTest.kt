package com.companion.cc.domain.inference

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.api.StreamChatService
import com.companion.cc.data.remote.model.ChatResponse
import com.companion.cc.data.remote.model.Choice
import com.companion.cc.data.remote.model.Message
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.memory.ReflectionLlmClient
import com.companion.cc.domain.model.CloudConfig
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.StreamHttpException
import com.companion.cc.domain.repository.LocalModelRepository
import com.companion.cc.domain.usecase.SendMessageUseCase
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class TextGenerationRouterTest {
    private val selection = MutableStateFlow<String?>("local")
    private val settings = mock<SettingsManager> { on { localModelIdFlow } doReturn selection }
    private val models = mock<LocalModelRepository>()
    private val engine = mock<LocalInferenceEngine>()
    private val remote = mock<StreamChatService>()
    private val api = mock<SiliconFlowApi>()
    private val router = TextGenerationRouter(settings, models, engine, remote, api)
    private val params = ApiParameters(0.4, 0.9, 128, 0.0, 0.0)
    private val model = LocalModel("local", "test", "test.gguf", 100, "sum", 4096, 1)
    private val messages = listOf(InferenceMessage("system", "角色"), InferenceMessage("user", "晚安"))
    private val history = listOf(mapOf("role" to "user", "content" to "晚安"))

    @Test fun chatPreviewProactiveAndReflectionShareLocalSelectionWithoutCloudSettings() = runTest {
        whenever(models.getModel("local")).thenReturn(model)
        whenever(engine.stream(eq(model.filePath), any(), any())).thenReturn(flowOf("好", "梦"))
        val chat = StreamSendMessageUseCase(router)
        assertEquals(listOf("好", "梦"), chat("角色", history, params, "user", "character").toList())
        assertEquals("好梦", chat("角色", history, params).toList().joinToString(""))
        assertEquals("好梦", SendMessageUseCase(router)("角色", history, params))
        assertEquals("好梦", ReflectionLlmClient(router).complete("角色", "晚安", 128))
        assertEquals("好梦", ReflectionLlmClient(router).reflect("今天很开心"))
        verify(engine, times(4)).stream(model.filePath, messages, LocalGenerationOptions(4096, 128, 0.4f, 0.9f, 0f, 0f))
        verify(settings).recordUsage(argThat { succeeded && outputTokens == 1L && characterId == "character" })
        verify(settings, never()).cloudConfigFlow
        verifyNoInteractions(remote, api)
    }

    @Test fun nextRequestUsesUpdatedContextAndReservesRoomForThePrompt() = runTest {
        whenever(models.getModel("local")).thenReturn(model.copy(contextSize = 1024), model.copy(contextSize = 8192))
        whenever(engine.stream(any(), any(), any())).thenReturn(flowOf("好"))
        val longReply = params.copy(maxTokens = 2000)
        assertEquals(listOf("好"), router.stream(messages, longReply, null, null).toList())
        assertEquals("好", router.complete(messages, longReply))
        verify(engine).stream(eq(model.filePath), eq(messages), argThat { contextSize == 1024 && maxTokens == 256 })
        verify(engine).stream(eq(model.filePath), eq(messages), argThat { contextSize == 8192 && maxTokens == 2000 })
        verifyNoInteractions(remote, api)
    }

    @Test fun missingBrokenAndEmptyModelsFailClosed() = runTest {
        assertTrue(runCatching { router.complete(messages, params) }.exceptionOrNull()?.message.orEmpty().contains("找不到"))
        whenever(models.getModel("local")).thenReturn(model)
        whenever(engine.stream(any(), any(), any())).thenReturn(flow { error("加载失败") }, flowOf(" "))
        val chat = router.stream(messages, params, null, null)
        assertEquals("加载失败", runCatching { chat.toList() }.exceptionOrNull()?.message)
        assertEquals("模型没有返回内容", runCatching { chat.toList() }.exceptionOrNull()?.message)
        verifyNoInteractions(remote, api)
    }

    @Test fun switchWhileGeneratingCancelsRatherThanReplaying() = runTest {
        whenever(models.getModel("local")).thenReturn(model)
        var released = false
        whenever(engine.stream(any(), any(), any())).thenReturn(flow {
            try {
                emit("部分")
                selection.value = null
                awaitCancellation()
            } finally { released = true }
        })
        val received = mutableListOf<String>()
        val failure = runCatching { router.stream(messages, params, null, null).toList(received) }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("切换"))
        assertTrue(released)
        assertEquals(listOf("部分"), received)
        verifyNoInteractions(remote, api)
    }

    @Test fun cloudUsesSelectedUrlAndOnlyRetriesBeforeFirstFragment() = runTest {
        selection.value = null
        val config = MutableStateFlow(CloudConfig("first", "https://example.org/custom/", "cloud"))
        whenever(settings.cloudConfigFlow).thenReturn(config)
        val url = "https://example.org/custom/chat/completions"
        whenever(api.chatCompletion(eq(url), eq("Bearer first"), argThat { model == "cloud" && !stream }))
            .thenReturn(ChatResponse(listOf(Choice(Message("assistant", "回答")))))
        assertEquals("回答", router.complete(messages, params))
        val error = StreamHttpException(503, "busy")
        whenever(remote.streamChat(eq(url), eq("Bearer first"), any())).thenReturn(flow {
            config.value = CloudConfig("second", "https://other.example.org/v1", "new-model")
            throw error
        }, flow { emit("一次"); throw error })
        val received = mutableListOf<String>()
        assertSame(error, runCatching { router.stream(messages, params, null, null).toList(received) }.exceptionOrNull())
        assertEquals(listOf("一次"), received)
        verify(remote, times(2)).streamChat(eq(url), eq("Bearer first"), argThat { stream && model == "cloud" })
        whenever(remote.streamChat(eq("https://other.example.org/v1/chat/completions"), eq("Bearer second"),
            argThat { stream && model == "new-model" })).thenReturn(flowOf("新回复"))
        assertEquals("新回复", router.stream(messages, params, null, null).single())
        verifyNoInteractions(engine, models)
    }
}
