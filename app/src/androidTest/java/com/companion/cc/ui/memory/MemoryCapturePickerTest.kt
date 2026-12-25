package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.memory.MemoryCapturePreference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MemoryCapturePickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowScreenCanOptInAndReturnToManualReviewWithoutAnExtraDialog() {
        var mode by mutableStateOf(MemoryCapturePreference.ASK_FIRST)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Column(Modifier.width(320.dp).height(420.dp).verticalScroll(rememberScrollState())) {
                        MemoryCapturePicker(mode) { mode = it }
                    }
                }
            }
        }
        compose.onNodeWithText("记忆偏好").performClick()
        compose.onNodeWithText("自动记住日常偏好").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(MemoryCapturePreference.AUTO_DAILY_PREFERENCES, mode) }
        compose.onNodeWithText("记忆偏好").performClick()
        compose.onNode(androidx.compose.ui.test.hasText("自动记住日常偏好") and
            androidx.compose.ui.test.isSelectable()).assertIsSelected()
        compose.onNodeWithText("普通记忆先问我").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(MemoryCapturePreference.ASK_FIRST, mode) }
        compose.onNodeWithText("普通记忆先问我").assertIsDisplayed()
    }
}
