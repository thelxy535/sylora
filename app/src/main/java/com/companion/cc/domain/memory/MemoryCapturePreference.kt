package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.domain.model.PersonalityTraits

/** Labels are also the stored values in existing character profiles. */
enum class MemoryCapturePreference(
    val label: String,
    val notificationCooldownMs: Long = 24L * 60L * 60L * 1000L,
    val notificationThreshold: Int = 3
) {
    ASK_FIRST("普通记忆先问我"),
    AUTO_DAILY_PREFERENCES("自动记住日常偏好"),
    SHARED_EXPERIENCES("只记住共同经历"),
    LOW_DISTURBANCE("低打扰模式", 72L * 60L * 60L * 1000L, 5);

    fun mayAutoCapture(review: MemoryReviewEntity): Boolean {
        if (review.confidence !in 0.88..1.0 || !ReviewInboxPolicy.isBatchable(review)) return false
        return when (this) {
            ASK_FIRST, LOW_DISTURBANCE -> false
            AUTO_DAILY_PREFERENCES -> review.kind == "fact" || review.kind == "preference" || review.kind == "event"
            SHARED_EXPERIENCES -> review.kind == "event"
        }
    }

    companion object {
        fun from(customTraits: Map<String, String>): MemoryCapturePreference =
            fromLabel(customTraits[PersonalityTraits.MEMORY_PREFERENCE_KEY])

        internal fun fromLabel(value: String?): MemoryCapturePreference {
            val label = value?.trim() ?: return ASK_FIRST
            return entries.firstOrNull { it.label == label } ?: ASK_FIRST
        }
    }
}
