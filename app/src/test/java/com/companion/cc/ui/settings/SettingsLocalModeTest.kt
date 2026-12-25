package com.companion.cc.ui.settings

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.manager.AIProviderManager
import com.companion.cc.domain.repository.LocalModelRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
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

    private fun createViewModel(selection: MutableStateFlow<String?>, providers: AIProviderManager): SettingsViewModel {
        val settings = mock<SettingsManager>()
        whenever(settings.localModelIdFlow).thenReturn(selection)
        whenever(settings.apiKeyFlow).thenReturn(flowOf("saved"))
        whenever(settings.baseUrlFlow).thenReturn(emptyFlow())
        whenever(settings.modelFlow).thenReturn(emptyFlow())
        whenever(settings.themeModeFlow).thenReturn(emptyFlow())
        whenever(settings.materialStyleFlow).thenReturn(emptyFlow())
        whenever(settings.fontSizeFlow).thenReturn(emptyFlow())
        whenever(settings.notificationsEnabledFlow).thenReturn(emptyFlow())
        whenever(settings.quietHoursStartFlow).thenReturn(emptyFlow())
        whenever(settings.quietHoursEndFlow).thenReturn(emptyFlow())
        whenever(settings.tactileIntensityFlow).thenReturn(emptyFlow())
        whenever(settings.userAvatarFlow).thenReturn(emptyFlow())
        whenever(settings.getCompanionAvatarFlow(any())).thenReturn(emptyFlow())
        whenever(settings.visionServiceModeFlow).thenReturn(emptyFlow())
        whenever(settings.selfHostedDeviceTokenFlow).thenReturn(emptyFlow())
        val visuals = mock<VisualCustomizationManager>()
        whenever(visuals.customizationFlow).thenReturn(emptyFlow())
        val models = mock<LocalModelRepository>()
        whenever(models.observeModels()).thenReturn(flowOf(emptyList()))
        return SettingsViewModel(settings, models, providers, mock(), mock(), visuals, mock())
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
