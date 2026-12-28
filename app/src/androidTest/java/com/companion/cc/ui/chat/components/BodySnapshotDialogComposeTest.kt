package com.companion.cc.ui.chat.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.companion.cc.domain.character.BodyMetric
import com.companion.cc.domain.character.BodySnapshot
import com.companion.cc.domain.character.EndocrineMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BodySnapshotDialogComposeTest {
    @get:Rule val compose = createComposeRule()

    private val off = EndocrinePanelState(EndocrineMode.OFF, emptyList())

    private fun show(panel: Flow<EndocrinePanelState>, onMode: (EndocrineMode) -> Unit = {}) {
        val snapshots = flowOf(BodySnapshot(List(20) { BodyMetric("模拟", "指标 $it", 50, "测试") }, "休息"))
        compose.setContent {
            MaterialTheme {
                BodySnapshotDialog("角色", snapshots, panel, onMode, onRecoveryRecord = {}, onDismiss = {})
            }
        }
    }

    @Test fun expandBeforeFirstEmissionThenChooseModeAndCollapse() {
        // Keep the first frame in the loading branch even on a fast device.
        val panel = MutableSharedFlow<EndocrinePanelState>(replay = 1)
        val choices = mutableListOf<EndocrineMode>()
        show(panel) { choices += it }
        compose.runOnIdle { assertEquals(0, panel.subscriptionCount.value) }
        compose.onNodeWithText("展开私密生殖内分泌").performClick()
        compose.onNodeWithText("正在读取私密设置…").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, panel.subscriptionCount.value)
            assertTrue(panel.tryEmit(off))
        }
        compose.onNodeWithText("关闭").assertIsSelected()
        compose.onNodeWithText("昼夜节律模式（睾酮）").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(EndocrineMode.DIURNAL), choices) }
        compose.onNodeWithText("收起私密生殖内分泌").performClick()
        compose.onNodeWithText("生殖内分泌 · 私密").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, panel.subscriptionCount.value) }
    }

    @Test fun failedReadCanBeCollapsedAndRetried() {
        var attempts = 0
        show(flow {
            if (++attempts == 1) throw IOException("read failed")
            emit(off)
        })
        compose.onNodeWithText("展开私密生殖内分泌").performClick()
        compose.onNodeWithText("读取失败，请收起后重新展开。").assertIsDisplayed()
        compose.onNodeWithText("收起私密生殖内分泌").performClick()
        compose.onNodeWithText("展开私密生殖内分泌").performClick()
        compose.onNodeWithText("关闭").assertIsSelected()
        compose.runOnIdle { assertEquals(2, attempts) }
    }
}
