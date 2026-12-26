package com.companion.cc.data.theme

import android.net.Uri
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.model.BackdropKind
import com.companion.cc.domain.model.BackdropTarget
import com.companion.cc.domain.model.VisualBackdrop
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.ui.theme.VisualEffectsPreference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.whenever

class VisualCustomizationManagerTest {
    @Test
    fun `uses defaults when no stored customization exists`() = runTest {
        val settingsManager = mock<SettingsManager>()
        val backdropStore = mock<VisualBackdropStore>()
        whenever(settingsManager.visualCustomizationFlow).thenReturn(flowOf(null))
        val manager = VisualCustomizationManager(
            settingsManager = settingsManager,
            codec = VisualCustomizationCodec(com.google.gson.Gson()),
            backdropStore = backdropStore
        )

        assertEquals(VisualCustomization.default(), manager.customizationFlow.first())
    }

    @Test
    fun `serializes customization before saving it`() = runTest {
        val settingsManager = mock<SettingsManager>()
        val backdropStore = mock<VisualBackdropStore>()
        whenever(settingsManager.visualCustomizationFlow).thenReturn(flowOf(null))
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        val manager = VisualCustomizationManager(settingsManager, codec, backdropStore)
        val customization = VisualCustomization(accentHex = "#7A6FF0")

        manager.save(customization)

        val serialized = argumentCaptor<String>()
        verify(settingsManager).saveVisualCustomization(serialized.capture())
        assertEquals(customization, codec.decode(serialized.firstValue))
    }

    @Test
    fun `replacing a backdrop removes the superseded unmanaged reference`() = runTest {
        val oldReference = "file:/managed/old.webp"
        val newReference = "file:/managed/new.webp"
        val current = VisualCustomization(
            backdrops = mapOf(
                BackdropTarget.CHAT to VisualBackdrop(
                    kind = BackdropKind.IMAGE,
                    managedImageReference = oldReference
                )
            )
        )
        val settingsManager = mock<SettingsManager>()
        val backdropStore = mock<VisualBackdropStore>()
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        whenever(settingsManager.visualCustomizationFlow).thenReturn(flowOf(codec.encode(current)))
        whenever(backdropStore.stage(any())).thenReturn(newReference)
        val manager = VisualCustomizationManager(settingsManager, codec, backdropStore)

        val source = mock<Uri>()
        manager.replaceBackdrop(BackdropTarget.CHAT, source)

        verify(backdropStore).discardManaged(oldReference)
        val serialized = argumentCaptor<String>()
        verify(settingsManager).saveVisualCustomization(serialized.capture())
        assertEquals(newReference, codec.decode(serialized.firstValue)
            .backdropFor(BackdropTarget.CHAT).managedImageReference)
    }

    @Test
    fun `finishing a picker import cannot undo a concurrent motion change`() = runTest {
        val settings = mock<SettingsManager>()
        val store = mock<VisualBackdropStore>()
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        val saved = MutableStateFlow<String?>(codec.encode(VisualCustomization(accentHex = "#112233")))
        whenever(settings.visualCustomizationFlow).thenReturn(saved)
        whenever(settings.saveVisualCustomization(any())).thenAnswer {
            saved.value = it.getArgument(0)
            Unit
        }
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        whenever(store.stage(any())).doSuspendableAnswer {
            started.complete(Unit)
            finish.await()
            "file:/managed/picked.webp"
        }
        val manager = VisualCustomizationManager(settings, codec, store)
        val importing = async { manager.replaceBackdrop(BackdropTarget.UTILITY, mock()) }
        started.await()
        val toggle = async(start = CoroutineStart.UNDISPATCHED) {
            manager.update { it.copy(effectsPreference = VisualEffectsPreference.REDUCED) }
        }
        finish.complete(Unit)
        importing.await()
        toggle.await()
        val result = manager.customizationFlow.first()
        assertEquals("#112233", result.accentHex)
        assertEquals(VisualEffectsPreference.REDUCED, result.effectsPreference)
        assertEquals("file:/managed/picked.webp", result.backdropFor(BackdropTarget.UTILITY).managedImageReference)
    }

    @Test
    fun `a new picture after restoring defaults does not inherit invisible legacy settings`() = runTest {
        val settings = mock<SettingsManager>()
        val store = mock<VisualBackdropStore>()
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        val hidden = VisualBackdrop(imageOpacity = 0f, scrimOpacity = 1f)
        val old = VisualCustomization(backdrops = mapOf(BackdropTarget.HOME to hidden))
        whenever(settings.visualCustomizationFlow).thenReturn(flowOf(codec.encode(old)))
        whenever(store.stage(any())).thenReturn("file:/managed/new.webp")
        val manager = VisualCustomizationManager(settings, codec, store)
        val picture = manager.replaceBackdrop(BackdropTarget.HOME, mock()).backdropFor(BackdropTarget.HOME)
        assertEquals(VisualBackdrop(BackdropKind.IMAGE, "file:/managed/new.webp"), picture)
    }

    @Test
    fun `clearing one shared backdrop keeps the file used by another target`() = runTest {
        val sharedReference = "file:/managed/shared.webp"
        val current = VisualCustomization(
            backdrops = mapOf(
                BackdropTarget.CHAT to VisualBackdrop(BackdropKind.IMAGE, sharedReference),
                BackdropTarget.HOME to VisualBackdrop(BackdropKind.IMAGE, sharedReference)
            )
        )
        val settingsManager = mock<SettingsManager>()
        val backdropStore = mock<VisualBackdropStore>()
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        whenever(settingsManager.visualCustomizationFlow).thenReturn(flowOf(codec.encode(current)))
        val manager = VisualCustomizationManager(settingsManager, codec, backdropStore)

        manager.clearBackdrop(BackdropTarget.CHAT)

        verify(backdropStore, never()).discardManaged(sharedReference)
    }

    @Test
    fun `reset restores defaults and clears every unreferenced managed backdrop`() = runTest {
        val chatReference = "file:/managed/chat.webp"
        val utilityReference = "file:/managed/utility.webp"
        val current = VisualCustomization(
            accentHex = "#7A6FF0",
            effectsPreference = com.companion.cc.ui.theme.VisualEffectsPreference.REDUCED,
            backdrops = mapOf(
                BackdropTarget.CHAT to VisualBackdrop(BackdropKind.IMAGE, chatReference),
                BackdropTarget.UTILITY to VisualBackdrop(BackdropKind.IMAGE, utilityReference)
            )
        )
        val settingsManager = mock<SettingsManager>()
        val backdropStore = mock<VisualBackdropStore>()
        val codec = VisualCustomizationCodec(com.google.gson.Gson())
        whenever(settingsManager.visualCustomizationFlow).thenReturn(flowOf(codec.encode(current)))
        val manager = VisualCustomizationManager(settingsManager, codec, backdropStore)

        val reset = manager.reset()

        assertEquals(VisualCustomization.default(), reset)
        verify(backdropStore).discardManaged(chatReference)
        verify(backdropStore).discardManaged(utilityReference)
    }
}
