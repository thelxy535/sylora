package com.companion.cc.domain.manager

import android.graphics.Bitmap
import android.net.Uri
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.vision.GeminiVisionProvider
import com.companion.cc.data.remote.vision.SelfHostedVisionProvider
import com.companion.cc.domain.capability.CapabilityFlags
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.VisionAnalysis
import com.companion.cc.domain.model.VisionError
import com.companion.cc.domain.vision.ConfigurableVisionProvider
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class VisionManagerTest {
    @Test fun cachedAnalysesRespectConsentCharacterContextAndSelectedService() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val image = File.createTempFile("test-image", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val uri = Uri.fromFile(image)
            val settings = mock<SettingsManager>()
            val users = mock<CurrentUserProvider>()
            val hosted = mock<SelfHostedVisionProvider>()
            val gemini = mock<GeminiVisionProvider>()
            val service = MutableStateFlow("SELF_HOSTED")
            val consent = MutableStateFlow(CapabilityFlags())
            whenever(users.requireUserId()).thenReturn("account")
            whenever(settings.capabilityFlagsFlow("account", "one")).thenReturn(consent)
            whenever(settings.capabilityFlagsFlow("account", "two")).thenReturn(flowOf(CapabilityFlags(vision = true)))
            whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
            whenever(settings.visionServiceModeFlow).thenReturn(service)
            whenever(hosted.providerName).thenReturn("hosted")
            whenever(hosted.isAvailable()).thenReturn(true)
            whenever(hosted.analyzeImage(uri, "look", listOf("today"))).thenReturn(
                VisionAnalysis(environment = "one"), VisionAnalysis(environment = "two")
            )
            whenever(hosted.analyzeImage(uri, "look", listOf("yesterday"))).thenReturn(VisionAnalysis(environment = "before"))
            whenever(gemini.providerName).thenReturn("gemini")
            whenever(gemini.isAvailable()).thenReturn(true)
            whenever(gemini.analyzeImage(uri, "look", listOf("today"))).thenReturn(VisionAnalysis(environment = "gemini"))
            val manager = VisionManager(context, ConfigurableVisionProvider(settings, gemini, hosted), settings, users)
            suspend fun request(character: String = "one", history: String = "today") =
                manager.analyzeImage(uri, "look", listOf(history), character).environment

            assertTrue(runCatching { request() }.exceptionOrNull() is VisionError.ApiError)
            verify(hosted, never()).isAvailable()
            verify(gemini, never()).analyzeImage(any(), any(), any())
            consent.value = CapabilityFlags(vision = true)
            assertEquals("one", request())
            assertEquals("one", request())
            assertEquals("two", request("two"))
            assertEquals("before", request(history = "yesterday"))
            service.value = "GEMINI"
            assertEquals("gemini", request())
            consent.value = CapabilityFlags()
            assertTrue(runCatching { request() }.exceptionOrNull() is VisionError.ApiError)
            verify(gemini).analyzeImage(uri, "look", listOf("today"))
        } finally {
            image.delete()
        }
    }
}
