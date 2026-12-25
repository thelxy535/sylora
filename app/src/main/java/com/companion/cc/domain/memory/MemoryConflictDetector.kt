package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryReviewEntity

sealed interface MemoryConflictResult {
    data object None : MemoryConflictResult
    data class Conflict(val existing: MemoryNodeEntity, val reason: String) : MemoryConflictResult
}

/** Only compare claims, never model-generated titles or the shared word “用户”. */
object MemoryConflictDetector {
    private val scene = Regex("在工作时|在家时|周末|平时|有时候|最近|以前|现在")
    private val distinctContext = Regex("在工作时|在家时|周末|平时|有时候")

    internal fun supersedes(new: String, old: String): Boolean =
        distinctContext.find(new)?.value == distinctContext.find(old)?.value && reason(new, old) != null
    private val preference = Regex("(不再喜欢|不喜欢|讨厌|不爱|不想|喜欢|偏好|爱吃|爱喝|想吃|想喝)(?:吃|喝)?([^，,。；;！!]+)")
    private val fields = listOf(
        Regex("(?:居住在|住在|住址是|住址为|搬到了?|搬去)([^，,。；;！!]+)"),
        Regex("(?:我叫|用户叫|名字是|姓名是|改名叫|改名为)([^，,。；;！!]+)"),
        Regex("(?:生日是|生日在)([^，,。；;！!]+)"),
        Regex("(?:职业是|工作是)([^，,。；;！!]+)")
    )
    private val replaced = Regex("不是([^，,。；;]+?)[，, ]*(?:而是|是)(.+)")

    fun detect(candidate: MemoryReviewEntity, existing: List<MemoryNodeEntity>): MemoryConflictResult {
        for (node in existing) {
            if (node.scopeKey != candidate.scopeKey || node.status != "active" || node.subjectRole != "user") continue
            val reason = reason(candidate.content, node.content) ?: continue
            return MemoryConflictResult.Conflict(node, reason)
        }
        return MemoryConflictResult.None
    }

    internal fun reason(new: String, old: String): String? {
        val left = ReflectionEvidence.key(new)
        val right = ReflectionEvidence.key(old)
        if (left == right) return null
        for (field in fields) {
            val current = field.findAll(new).lastOrNull()?.groupValues?.get(1) ?: continue
            val previous = field.findAll(old).lastOrNull()?.groupValues?.get(1) ?: continue
            if (current.trimEnd('了') != previous.trimEnd('了')) return "同一项个人信息出现了不同说法，请核对原话"
        }
        val replacement = replaced.find(left)
        if (replacement != null && replacement.groupValues[1].trim() in right) return "用户明确更正了已有信息，请核对原话"
        for (a in preference.findAll(left)) {
            for (b in preference.findAll(right)) {
                val topic = a.groupValues[2].trimEnd('了')
                if (topic.isEmpty() || topic != b.groupValues[2].trimEnd('了')) continue
                if (isNegative(a) == isNegative(b)) continue
                return if (scene.containsMatchIn(left) || scene.containsMatchIn(right)) {
                    "同一主题在不同场景出现了相反倾向，可能需要分别保留"
                } else "同一主题出现了相反倾向"
            }
        }
        return null
    }

    private fun isNegative(match: MatchResult) = match.value.startsWith('不') || match.value.startsWith("讨厌")
}
