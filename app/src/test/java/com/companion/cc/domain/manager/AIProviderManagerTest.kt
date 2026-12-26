package com.companion.cc.domain.manager

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.model.ModelInfo
import com.companion.cc.data.remote.model.ModelsResponse
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.domain.model.StreamHttpException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import retrofit2.Response

class AIProviderManagerTest {
    private val settings = mock<SettingsManager>()
    private val api = mock<SiliconFlowApi>()
    private val manager = AIProviderManager(settings, api)

    @Test fun proxyPathAndPortAreAuthoritativeAndSelectionSurvivesRevalidation() = runTest {
        val base = "https://proxy.example.org:8443/openai/v1"
        whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
        whenever(settings.modelFlow).thenReturn(flowOf("chosen"))
        whenever(api.models("$base/models", "Bearer test-value")).thenReturn(Response.success(
            ModelsResponse(listOf(ModelInfo("first"), ModelInfo("chosen"), ModelInfo(""), ModelInfo("first")))
        ))
        val result = manager.detectAndConfigureProvider(" test-value ", "$base/")
        assertEquals(AIProvider.CUSTOM, result.provider)
        assertEquals(listOf("first", "chosen"), result.availableModels)
        verify(settings).saveCloudConfig("test-value", base, "chosen")
    }

    @Test fun failedAuthenticationAndEmptyCatalogNeverReplaceWorkingCredentials() = runTest {
        whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
        val base = "https://api.openai.com"
        whenever(api.models("$base/v1/models", "Bearer invalid")).thenReturn(
            Response.error<ModelsResponse>(401, "rejected".toResponseBody()),
            Response.success(ModelsResponse(listOf(null, ModelInfo(null), ModelInfo(" "))))
        )
        val rejected = runCatching { manager.detectAndConfigureProvider("invalid", base) }.exceptionOrNull()
        assertEquals(401, (rejected as StreamHttpException).code)
        val empty = runCatching { manager.detectAndConfigureProvider("invalid", base) }.exceptionOrNull()
        assertTrue(empty is IllegalStateException)
        verify(settings, never()).saveCloudConfig(any(), any(), any())
    }

    @Test fun invalidEndpointsAndLocalModeCannotSendAnyCredential() = runTest {
        whenever(settings.localModelIdFlow).thenReturn(flowOf("local"))
        for (url in listOf("http://example.org", "https://example.org?token=value", "https://user@example.org/v1", "")) {
            val failure = runCatching { manager.detectAndConfigureProvider("key", url) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
        assertEquals(null, manager.getCurrentConfig())
        assertTrue(runCatching { manager.detectAndConfigureProvider("key", "https://example.org") }.isFailure)
        verifyNoInteractions(api)
        verify(settings, never()).cloudConfigFlow
        verify(settings, never()).saveCloudConfig(any(), any(), any())
    }
}
