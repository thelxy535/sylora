package com.companion.cc.data.local

import com.companion.cc.util.EncryptionHelper
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CloudConfigTest {
    @Test fun unavailableAndroidKeystoreDoesNotCrashInjectionOrAllowPlaintextStorage() = runTest {
        // Only exercise the provider-less JVM; never touch a device's keystore.
        assumeTrue(java.security.Security.getProviders("KeyStore.AndroidKeyStore").isNullOrEmpty())
        val encryption = EncryptionHelper()
        val settings = SettingsManager(RuntimeEnvironment.getApplication(), encryption, Lazy { mock() }, Lazy { mock() })
        val cloud = runCatching { settings.saveCloudConfig("fixture", "https://example.org/v1", "model") }
        val vision = runCatching { settings.saveVisionApiKey("fixture") }
        assertTrue(cloud.exceptionOrNull() is IllegalStateException)
        assertTrue(vision.exceptionOrNull() is IllegalStateException)
    }

    @Test fun unmarkedKeystoreValuesAreStillReadableButDamagedEnvelopesAreNotPlaintext() {
        val encryption = mock<EncryptionHelper>()
        val settings = SettingsManager(RuntimeEnvironment.getApplication(), encryption, Lazy { mock() }, Lazy { mock() })
        val envelope = java.util.Base64.getEncoder().encodeToString(ByteArray(42).apply { this[0] = 12 })
        whenever(encryption.decrypt(envelope)).thenReturn("original-key", null)
        assertEquals("original-key", settings.readApiKey(envelope))
        assertNull(settings.readApiKey(envelope))
        assertEquals("legacy-plaintext", settings.readApiKey("legacy-plaintext"))
    }
    @Test fun failedKeyReplacementPreservesThePreviousEndpointAndUnreadableKeysFailClosed() = runTest {
        val encryption = mock<EncryptionHelper>()
        whenever(encryption.encrypt("old")).thenReturn("encoded")
        whenever(encryption.decrypt("encoded")).thenReturn("old")
        whenever(encryption.encrypt("vision")).thenReturn("encoded-image")
        whenever(encryption.decrypt("encoded-image")).thenReturn("vision")
        val settings = SettingsManager(RuntimeEnvironment.getApplication(), encryption, Lazy { mock() }, Lazy { mock() })
        try {
            settings.saveCloudConfig("old", "https://original.example.org/v1", "model-a")
            settings.saveVisionApiKey("vision")
            settings.saveModel("model-b")
            assertTrue(runCatching { settings.saveCloudConfig("new", "https://other.example.org", "model-c") }.isFailure)
            val saved = settings.cloudConfigFlow.first()
            assertEquals("old", saved.apiKey)
            assertEquals("https://original.example.org/v1", saved.baseUrl)
            assertEquals("model-b", saved.model)
            assertEquals("vision", settings.visionApiKeyFlow.first())
            whenever(encryption.decrypt("encoded")).thenReturn(null)
            whenever(encryption.decrypt("encoded-image")).thenReturn(null)
            assertNull(settings.cloudConfigFlow.first().apiKey)
            assertNull(settings.apiKeyFlow.first())
            assertNull(settings.visionApiKeyFlow.first())
        } finally {
            settings.resetUserPreferences()
        }
    }
}
