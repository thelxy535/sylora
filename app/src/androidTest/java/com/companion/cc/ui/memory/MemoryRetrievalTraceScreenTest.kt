package com.companion.cc.ui.memory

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
        compose.onNodeWithText("正在加载召回记录…").assertIsDisplayed()
        compose.onNodeWithText("召回记录不存在或不属于当前角色").assertDoesNotExist()
        compose.runOnIdle { state.value = MemoryRetrievalTraceState.Missing }
        compose.onNodeWithText("召回记录不存在或不属于当前角色").assertIsDisplayed()
        compose.runOnIdle { state.value = MemoryRetrievalTraceState.Error }
        compose.onNodeWithText("召回记录加载失败，请重试").assertIsDisplayed()
        compose.onNodeWithContentDescription("重新加载").performClick()
        compose.onNodeWithText("没有匹配到已确认的细节，本轮不额外引用。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("有帮助").assertDoesNotExist()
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
