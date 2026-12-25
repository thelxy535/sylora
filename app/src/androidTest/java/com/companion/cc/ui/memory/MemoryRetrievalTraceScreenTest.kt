package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MemoryRetrievalTraceScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val emptyTrace = MemoryRetrievalTraceState.Content(
        userId = "user", companionId = "character", traceId = "trace", query = "饮品",
        durationMs = 12L, selections = emptyList()
    )

    @Test
    fun loadingMissingAndLoadErrorNeverMasqueradeAsEmptyResults() {
        val state = mutableStateOf<MemoryRetrievalTraceState>(MemoryRetrievalTraceState.Loading)
        compose.setContent {
            MaterialTheme {
                MemoryRetrievalTraceContent(state.value, {}, {}, { state.value = emptyTrace }, { _, _ -> })
            }
        }
        compose.onNodeWithText("正在查看这次回复参考了什么…").assertIsDisplayed()
        compose.onNodeWithText("当前对话里已找不到这条记录。").assertDoesNotExist()
        compose.runOnIdle { state.value = MemoryRetrievalTraceState.Missing }
        compose.onNodeWithText("当前对话里已找不到这条记录。").assertIsDisplayed()
        compose.runOnIdle { state.value = MemoryRetrievalTraceState.Error }
        compose.onNodeWithText("暂时看不到这条记录，请重试。").assertIsDisplayed()
        compose.onNodeWithContentDescription("重新加载").performClick()
        compose.onNodeWithText("这次回复没有参考以前的回忆。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("有帮助").assertDoesNotExist()
    }

    @Test
    fun quoteFeedbackAndDetailsRemainReachableWithoutOpeningDiagnostics() {
        val loaded = emptyTrace.copy(selections = listOf(
            MemoryRetrievalTraceSelection("hidden", "旧分支", "不可见内容", "不可见原因"),
            MemoryRetrievalTraceSelection("tea", "饮品偏好", "我喜欢红茶", "相关线索：红茶")
        ))
        val visible = loaded.visibleTrace(setOf("tea"))
        var opened: String? = null
        var feedback: Pair<String, String>? = null
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Box(Modifier.width(320.dp).height(480.dp)) {
                        MemoryRetrievalTraceContent(visible, {}, { opened = it }, {}) { node, vote -> feedback = node to vote }
                    }
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        compose.onNodeWithText("为什么记得？").assertIsDisplayed()
        compose.onNodeWithText("你说：“饮品”").assertIsDisplayed()
        list.performScrollToNode(hasText("我喜欢红茶"))
        compose.onNodeWithText("我喜欢红茶").assertIsDisplayed()
        compose.onNodeWithText("不可见内容").assertDoesNotExist()
        list.performScrollToNode(hasContentDescription("有帮助"))
        compose.onNodeWithContentDescription("有帮助").assertIsDisplayed().performClick()
        list.performScrollToNode(hasText("查看记忆详情"))
        compose.onNodeWithText("查看记忆详情").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("tea" to "positive", feedback); assertEquals("tea", opened) }
        list.performScrollToNode(hasText("技术详情"))
        compose.onNodeWithText("查找耗时", substring = true).assertDoesNotExist()
        compose.onNodeWithText("技术详情").performClick()
        list.performScrollToNode(hasText("相关线索：红茶", substring = true))
        compose.onNodeWithText("查找耗时：12 ms").assertIsDisplayed()
        compose.onNodeWithText("相关线索：红茶", substring = true).assertIsDisplayed()
        compose.onNodeWithText("不可见原因", substring = true).assertDoesNotExist()
        compose.onNodeWithText("技术详情").performScrollTo().performClick()
        compose.onNodeWithText("查找耗时", substring = true).assertDoesNotExist()
        assertEquals(MemoryRetrievalTraceState.Missing, loaded.visibleTrace(emptySet()))
    }

    @Test
    fun savedVoteDisablesResubmissionAndPendingChangeDisablesBothButtons() {
        val loaded = emptyTrace.copy(
            selections = listOf(MemoryRetrievalTraceSelection("node", title = "偏好", explanation = "")),
            feedback = mapOf("node" to "positive")
        )
        val state = mutableStateOf(loaded)
        var submitted: Pair<String, String>? = null
        compose.setContent {
            MaterialTheme {
                MemoryRetrievalTraceContent(state.value, {}, {}, {}) { node, vote ->
                    submitted = node to vote
                    state.value = loaded.copy(submittingNodeId = node)
                }
            }
        }
        compose.onNodeWithText("已反馈：有帮助").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("有帮助").assertIsNotEnabled()
        compose.onNodeWithContentDescription("无帮助").assertIsEnabled().performClick()
        compose.onNodeWithText("正在提交反馈…").assertIsDisplayed()
        assertEquals("node" to "negative", submitted)
        compose.onNodeWithContentDescription("有帮助").assertIsNotEnabled()
        compose.onNodeWithContentDescription("无帮助").assertIsNotEnabled()
        compose.runOnIdle { state.value = loaded.copy(feedbackErrorNodeId = "node") }
        compose.onNodeWithText("记忆反馈失败，请重试").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("已反馈：有帮助").assertIsDisplayed()
        compose.onNodeWithContentDescription("无帮助").assertIsEnabled()
    }
}
