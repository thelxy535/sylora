package com.companion.cc.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.ui.theme.createTypography
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GuideContentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun skipThenRevisitAndChooseOnNarrowScreenWithLargeText() {
        val firstRun = mutableStateOf(true)
        val choices = mutableListOf<SetupAction?>()
        var presets = 0
        val mib = 1024L * 1024
        val advice = DeviceAdvice(LocalModelMemory(4096 * mib, 3000 * mib, 512 * mib, false, true), 4096 * mib)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme(typography = createTypography("xlarge")) {
                    Box(Modifier.size(320.dp, 480.dp)) {
                        GuideContent(firstRun.value, advice, PresetState.READY, onRefresh = {}, onApply = { presets++ }) {
                            choices.add(it)
                            firstRun.value = false
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("跳过").assertIsDisplayed().performClick()
        compose.onNodeWithText("返回").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf<SetupAction?>(null), choices)
            assertEquals(0, presets)
        }
        for (label in listOf("本地模型推荐与下载", "导入已有 GGUF", "配置云端服务", "一键应用安全预设", "返回设置")) {
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf(null, SetupAction.DOWNLOAD, SetupAction.IMPORT, SetupAction.CLOUD, null), choices)
            assertEquals(1, presets)
        }
    }
}
