package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.domain.model.PersonalityTraits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryInboxPreferenceTest {
    private val tea = MemoryReviewEntity("r", "user:u:companion:c", "preference", "茶", "我喜欢绿茶", 0.95,
        proposalHash = "h", createdAt = 1L)

    @Test
    fun `unknown or missing preference defaults to ask first`() {
        assertEquals(MemoryCapturePreference.ASK_FIRST, MemoryCapturePreference.from(emptyMap()))
        assertEquals(MemoryCapturePreference.ASK_FIRST, MemoryCapturePreference.from(mapOf("记忆偏好" to "随便看看")))
    }

    @Test
    fun `low disturbance preference changes notification behavior without changing safety`() {
        val preference = MemoryCapturePreference.from(mapOf(PersonalityTraits.MEMORY_PREFERENCE_KEY to "低打扰模式"))
        assertEquals(MemoryCapturePreference.LOW_DISTURBANCE, preference)
        assertTrue(preference.notificationCooldownMs > MemoryCapturePreference.ASK_FIRST.notificationCooldownMs)
        assertFalse(preference.mayAutoCapture(tea))
    }

    @Test
    fun `automatic preference captures only high confidence ordinary memories`() {
        val preference = MemoryCapturePreference.from(mapOf(PersonalityTraits.MEMORY_PREFERENCE_KEY to "自动记住日常偏好"))
        assertTrue(preference.mayAutoCapture(tea.copy(confidence = 0.88)))
        assertTrue(preference.mayAutoCapture(tea.copy(kind = "fact")))
        assertFalse(preference.mayAutoCapture(tea.copy(confidence = 0.87)))
        assertFalse(preference.mayAutoCapture(tea.copy(confidence = Double.NaN)))
        assertFalse(MemoryCapturePreference.SHARED_EXPERIENCES.mayAutoCapture(tea))
        assertTrue(MemoryCapturePreference.SHARED_EXPERIENCES.mayAutoCapture(tea.copy(kind = "event")))
        assertFalse(MemoryCapturePreference.fromLabel("不要自动记住").mayAutoCapture(tea))
    }

    @Test fun `protected items cannot slip through either quick approval or automatic capture`() {
        val protected = listOf(tea.copy(status = "conflict"), tea.copy(status = "deferred"),
            tea.copy(kind = "relationship_narrative"), tea.copy(kind = "commitment"),
            tea.copy(content = "我不再喜欢绿茶"), tea.copy(title = "更正"), tea.copy(content = "我住在杭州"),
            tea.copy(content = "我对牛奶过敏"), tea.copy(content = "我的号码是13800138000"),
            tea.copy(content = "我答应明天来"), tea.copy(content = "我的邮箱是me@example.org"),
            tea.copy(content = "我们在一起了"), tea.copy(content = "我的名字是小林"),
            tea.copy(content = "I live in Shanghai"), tea.copy(content = "I no longer like tea"))
        protected.forEach {
            assertFalse(it.content, ReviewInboxPolicy.isBatchable(it))
            assertFalse(it.content, MemoryCapturePreference.AUTO_DAILY_PREFERENCES.mayAutoCapture(it))
        }
    }
}
