package com.companion.cc.ui.settings

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.vision.SelfHostedVisionProvider
import com.companion.cc.domain.capability.CapabilityFlags
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.domain.model.CloudConfig
import com.companion.cc.domain.model.ProviderConfig
import com.companion.cc.domain.model.StreamHttpException
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.manager.AIProviderManager
import com.companion.cc.domain.repository.LocalModelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import org.junit.Assert.assertEquals
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsLocalModeTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `opening guide with a saved key does not contact cloud or enable any model`() = runTest(main.dispatcher) {
        val selection = MutableStateFlow<String?>(null)
        val providers = mock<AIProviderManager>()
        val viewModel = createViewModel(selection, providers)
        try {
            runCurrent()
            assertTrue(requireNotNull(viewModel.modelLibrary.value).cloud)
            verify(providers, never()).getCurrentConfig()
            viewModel.loadCloudModels()
            verify(providers).getCurrentConfig()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    private fun createViewModel(
        selection: MutableStateFlow<String?>,
        providers: AIProviderManager,
        settings: SettingsManager = mock(),
        hosted: SelfHostedVisionProvider = mock(),
        chat: StreamSendMessageUseCase = mock(),
        visionKey: MutableStateFlow<String?> = MutableStateFlow(null)
    ): SettingsViewModel {
        whenever(settings.localModelIdFlow).thenReturn(selection)
        whenever(settings.apiKeyFlow).thenReturn(flowOf("saved"))
        whenever(settings.baseUrlFlow).thenReturn(emptyFlow())
        whenever(settings.modelFlow).thenReturn(emptyFlow())
        whenever(settings.themeModeFlow).thenReturn(emptyFlow())
        whenever(settings.fontSizeFlow).thenReturn(emptyFlow())
        whenever(settings.notificationsEnabledFlow).thenReturn(emptyFlow())
        whenever(settings.quietHoursStartFlow).thenReturn(emptyFlow())
        whenever(settings.quietHoursEndFlow).thenReturn(emptyFlow())
        whenever(settings.tactileIntensityFlow).thenReturn(emptyFlow())
        whenever(settings.userAvatarFlow).thenReturn(emptyFlow())
        whenever(settings.getCompanionAvatarFlow(any())).thenReturn(emptyFlow())
        whenever(settings.visionApiKeyFlow).thenReturn(visionKey)
        whenever(settings.visionServiceModeFlow).thenReturn(emptyFlow())
        whenever(settings.selfHostedDeviceTokenFlow).thenReturn(emptyFlow())
        whenever(settings.selfHostedBaseUrlFlow).thenReturn(emptyFlow())
        val visuals = mock<VisualCustomizationManager>()
        whenever(visuals.customizationFlow).thenReturn(emptyFlow())
        val models = mock<LocalModelRepository>()
        whenever(models.observeModels()).thenReturn(flowOf(emptyList()))
        return SettingsViewModel(settings, models, providers, chat, hosted, visuals, mock())
    }

    @Test fun `provider type failure keeps previous models and permits a safe retry`() = runTest(main.dispatcher) {
        val providers = mock<AIProviderManager>()
        whenever(providers.getCurrentConfig()).thenReturn(ProviderConfig(AIProvider.CUSTOM, "a", listOf("a")))
        whenever(providers.detectAndConfigureProvider(any(), any()))
            .thenThrow(ClassCastException("sensitive provider details"))
            .thenReturn(ProviderConfig(AIProvider.CUSTOM, "b", listOf("b")))
        val vm = createViewModel(MutableStateFlow(null), providers)
        try {
            vm.loadCloudModels()
            vm.validateAndConfigureApiKey("fixture", "https://example.org/v1")
            runCurrent()
            val failure = requireNotNull(vm.validationMessage.value)
            assertFalse(failure.success)
            assertFalse(failure.text.contains("sensitive"))
            assertFalse(vm.isValidating.value)
            assertEquals(listOf("a"), vm.availableModels.value)

            vm.validateAndConfigureApiKey("fixture", "https://example.org/v1")
            runCurrent()
            assertTrue(requireNotNull(vm.validationMessage.value).success)
            assertEquals(listOf("b"), vm.availableModels.value)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun `cancelled key validation is not reported as a provider failure`() = runTest(main.dispatcher) {
        val providers = mock<AIProviderManager>()
        whenever(providers.detectAndConfigureProvider(any(), any())).thenThrow(CancellationException("cancelled"))
        val vm = createViewModel(MutableStateFlow(null), providers)
        try {
            vm.validateAndConfigureApiKey("fixture", "https://example.org/v1")
            runCurrent()
            assertFalse(vm.isValidating.value)
            assertNull(vm.validationMessage.value)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun `vision key storage failure does not expose exception details`() = runTest(main.dispatcher) {
        val settings = mock<SettingsManager>()
        whenever(settings.saveVisionApiKey(any())).thenThrow(SecurityException("sensitive storage details"))
        val vm = createViewModel(MutableStateFlow(null), mock(), settings)
        try {
            vm.saveVisionApiKey("fixture")
            runCurrent()
            verify(settings).saveVisionApiKey("fixture")
            assertFalse(requireNotNull(vm.selfHostedVisionMessage.value).contains("sensitive"))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun `stored vision key remains visible until removed and unpair never selects Gemini`() = runTest(main.dispatcher) {
        val key = MutableStateFlow<String?>("configured")
        val settings = mock<SettingsManager>()
        val hosted = mock<SelfHostedVisionProvider>()
        val vm = createViewModel(MutableStateFlow(null), mock(), settings, hosted, visionKey = key)
        try {
            vm.visionApiKeySaved.launchIn(backgroundScope)
            runCurrent()
            assertTrue(vm.visionApiKeySaved.value)
            vm.unpairSelfHostedVision()
            runCurrent()
            verify(hosted).clearPairing()
            verify(settings, never()).saveVisionServiceMode(any())
            key.value = null
            runCurrent()
            assertFalse(vm.visionApiKeySaved.value)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun `vision grant is scoped and leaves unrelated capabilities unchanged`() = runTest(main.dispatcher) {
        val settings = mock<SettingsManager>()
        val flags = CapabilityFlags(image = true, voice = true)
        whenever(settings.getOrCreateUserId()).thenReturn("account")
        whenever(settings.capabilityFlagsFlow("account", "character")).thenReturn(flowOf(flags))
        val vm = createViewModel(MutableStateFlow(null), mock(), settings)
        try {
            vm.setVisionAllowed("account", "character", true)
            vm.setVisionAllowed("old", "character", true)
            runCurrent()
            verify(settings).saveCapabilityFlags("account", "character", flags.copy(vision = true))
            verify(settings, never()).saveCapabilityFlags("old", "character", flags.copy(vision = true))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun `model chosen from verified list is saved without another request and late stream error fails test`() = runTest(main.dispatcher) {
        val settings = mock<SettingsManager>()
        val providers = mock<AIProviderManager>()
        val chat = mock<StreamSendMessageUseCase>()
        val config = ProviderConfig(AIProvider.CUSTOM, "a", listOf("a", "b"))
        whenever(providers.getCurrentConfig()).thenReturn(config)
        whenever(settings.cloudConfigFlow).thenReturn(flowOf(CloudConfig("key", "https://example.org", "b")))
        whenever(chat(any(), any(), any(), org.mockito.kotlin.isNull(), org.mockito.kotlin.isNull())).thenReturn(flow {
            emit("partial")
            throw StreamHttpException(401, "sensitive service response")
        })
        val vm = createViewModel(MutableStateFlow(null), providers, settings, chat = chat)
        try {
            vm.loadCloudModels()
            vm.switchModel("b")
            runCurrent()
            verify(settings).saveModel("b")
            verify(providers).getCurrentConfig()
            vm.testConnection()
            runCurrent()
            val feedback = requireNotNull(vm.validationMessage.value)
            assertFalse(feedback.success)
            assertFalse(feedback.text.contains("sensitive"))
            assertEquals(listOf("a", "b"), vm.availableModels.value)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun `missing local catalog entry does not trigger provider lookup until explicit cloud switch`() = runTest(main.dispatcher) {
        val selection = MutableStateFlow<String?>("missing")
        val providers = mock<AIProviderManager>()
        val viewModel = createViewModel(selection, providers)
        try {
            runCurrent()
            assertFalse(requireNotNull(viewModel.modelLibrary.value).cloud)
            verify(providers, never()).getCurrentConfig()
            selection.value = null
            runCurrent()
            assertTrue(requireNotNull(viewModel.modelLibrary.value).cloud)
            verify(providers).getCurrentConfig()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }
}
