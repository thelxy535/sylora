package com.companion.cc.domain.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportDataPrivacyTest {
    @Test
    fun exportSettingsSerializationContainsNoCredentials() {
        val encoded = Json.encodeToString(
            ExportSettings(baseURL = "https://example.test", model = "model")
        )

        assertFalse(encoded.contains("apiKey"))
        assertFalse(encoded.contains("api_key"))
        assertTrue(encoded.contains("baseURL"))
        assertTrue(encoded.contains("model"))
    }
}