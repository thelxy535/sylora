package com.companion.cc.data.local

import com.companion.cc.data.theme.VisualBackdropStore
import com.companion.cc.data.theme.VisualCustomizationCodec
import com.companion.cc.data.theme.VisualCustomizationManager
import com.google.gson.Gson
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaterialPreferenceTest {
    @Test fun simplifyingAndReopeningNeverLosesTheSelectedMaterial() = runBlocking {
        fun settings() = SettingsManager(RuntimeEnvironment.getApplication(), mock(), Lazy { mock() }, Lazy { mock() })
        val store = settings()
        for (style in listOf("FABRIC", "MATTE", "LIQUID", "SANDBLASTED", "GLASS")) {
            store.saveMaterialStyle(style)
            assertFalse(store.simpleMaterialFlow.first())
            store.setSimpleMaterial(true)
            val reopened = settings()
            assertTrue(reopened.simpleMaterialFlow.first())
            assertEquals("MATTE", reopened.materialStyleFlow.first())
            reopened.setSimpleMaterial(false)
            assertEquals(style, store.materialStyleFlow.first())
        }
        store.setSimpleMaterial(true)
        val visual = VisualCustomizationManager(store, VisualCustomizationCodec(Gson()), VisualBackdropStore(RuntimeEnvironment.getApplication()))
        visual.update { it.copy(dynamicBackground = false) }
        visual.applyMaterial("LIQUID", .88f)
        assertFalse(store.simpleMaterialFlow.first())
        assertEquals("LIQUID", store.materialStyleFlow.first())
        assertEquals(.88f, visual.customizationFlow.first().glassOpacity)
        visual.applyMaterial("MATTE", null)
        assertEquals(.88f, visual.customizationFlow.first().glassOpacity)
        assertFalse(visual.customizationFlow.first().dynamicBackground)
    }
}
