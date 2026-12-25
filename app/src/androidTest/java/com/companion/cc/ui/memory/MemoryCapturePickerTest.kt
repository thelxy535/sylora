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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.domain.memory.MemoryCapturePreference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MemoryCapturePickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun defaultReviewShowsOneDecisionAndAdvancedOptionsKeepDeferredAndSensitiveItems() {
        val ordinary = review("ordinary", "喜欢茶", "我喜欢喝茶")
        val ordinary2 = review("ordinary2", "也喜欢绿茶", "我也喜欢喝绿茶")
        val ordinary3 = review("ordinary3", "喜欢乌龙", "我喜欢喝乌龙")
        val sensitive = review("sensitive", "手机号", "手机号是 13800138000")
        val deferred = review("deferred", "喜欢咖啡", "我喜欢咖啡", status = "deferred")
        val accepted = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val batches = mutableListOf<List<String>>()
        compose.setContent {
            MaterialTheme {
                MemoryReviewInboxContent(
                    companionId = "character", reviews = listOf(ordinary, ordinary2, ordinary3, sensitive), deferred = listOf(deferred),
                    onAccept = { accepted += it.id }, onReject = { rejected += it.id }, onDefer = {}, onRestore = {},
                    onAcceptBatch = { batches += it.flatMap { group -> group.items }.map { row -> row.id } },
                    onRejectBatch = {}, onDeferBatch = {}, capturePreferences = {}
                )
            }
        }
        compose.onNodeWithText("要记住吗？").assertIsDisplayed()
        compose.onNodeWithText("我喜欢喝茶").assertIsDisplayed()
        compose.onNodeWithText("手机号是 13800138000").assertDoesNotExist()
        compose.onNodeWithText("已延后 · 1").assertDoesNotExist()
        compose.onNodeWithText("记住").performClick()
        compose.runOnIdle { assertEquals(listOf("ordinary"), accepted) }
        compose.onNodeWithText("更多选项 · 还有 3 条 · 已延后 1 条").performClick()
        compose.onNodeWithTag("memory-review-list").performScrollToNode(hasText("手机号是 13800138000"))
        compose.onNodeWithTag("memory-review-card-sensitive").assertIsDisplayed()
        compose.onNodeWithTag("memory-review-list").performScrollToNode(hasText("已延后 · 1"))
        compose.onNodeWithTag("memory-review-list").performScrollToNode(hasText("全部记住"))
        compose.onNodeWithText("全部记住").performScrollTo().performClick()
        compose.onNodeWithTag("memory-review-list").performScrollToNode(hasText("手机号是 13800138000"))
        compose.onNode(hasText("不记") and hasAnyAncestor(hasTestTag("memory-review-card-sensitive"))).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("ordinary"), accepted)
            assertEquals(listOf("sensitive"), rejected)
            assertEquals(listOf(listOf("ordinary2", "ordinary3")), batches)
        }
    }

    @Test fun onlyDeferredReviewShowsItsContentAndOffersReselection() {
        val deferred = review("deferred-only", "喜欢咖啡", "我喜欢咖啡", status = "deferred")
        var restored = ""
        compose.setContent {
            MaterialTheme {
                MemoryReviewInboxContent(
                    companionId = "character", reviews = emptyList(), deferred = listOf(deferred),
                    onAccept = {}, onReject = {}, onDefer = {}, onRestore = { restored = it.id },
                    onAcceptBatch = {}, onRejectBatch = {}, onDeferBatch = {}, capturePreferences = {}
                )
            }
        }
        compose.onNodeWithText("我喜欢咖啡").assertIsDisplayed()
        compose.onNodeWithText("要记住吗？").assertDoesNotExist()
        compose.onNodeWithText("重新选择").performClick()
        compose.runOnIdle { assertEquals("deferred-only", restored) }
    }

    @Test fun emptyInboxIsLightAndPreferencesRemainInAdvancedOptions() {
        compose.setContent {
            MaterialTheme {
                MemoryReviewInboxContent(
                    companionId = "character", reviews = emptyList(), deferred = emptyList(),
                    onAccept = {}, onReject = {}, onDefer = {}, onRestore = {},
                    onAcceptBatch = {}, onRejectBatch = {}, onDeferBatch = {},
                    capturePreferences = { androidx.compose.material3.Text("记忆偏好") }
                )
            }
        }
        compose.onNodeWithText("没有需要确认的记忆").assertIsDisplayed()
        compose.onNodeWithText("记忆偏好").assertDoesNotExist()
        compose.onNodeWithText("更多选项").performClick()
        compose.onNodeWithText("记忆偏好").assertIsDisplayed()
    }

    private fun review(id: String, title: String, content: String, status: String = "pending") =
        MemoryReviewEntity(id, "user:user:companion:character", "preference", title, content, 0.9,
            status, proposalHash = "hash-$id", createdAt = id.length.toLong())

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
