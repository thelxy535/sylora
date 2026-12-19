package com.companion.cc.domain.model

/**
 * 记忆层级
 *
 * 短期/中期/永久三层；正式长期记忆由 Memory 2.0 的 MemoryNode 检索负责。
 */
enum class MemoryLayer {
    /**
     * 短期记忆（Short-term Memory）
     * - 容量：100条消息
     * - 时长：当前会话
     * - 用途：维持对话连贯性
     */
    SHORT_TERM,

    /**
     * 中期记忆（Mid-term Memory）
     * - 容量：最近N天的摘要
     * - 时长：7天（默认）
     * - 用途：回忆最近的事件
     */
    MID_TERM,

    /**
     * 永久记忆（Permanent Memory）
     * - 容量：固定（人格特质）
     * - 时长：永久
     * - 用途：核心人格、不可遗忘的特质
     */
    PERMANENT
}

/**
 * 记忆层配置
 *
 * 控制各层记忆的行为参数
 */
data class MemoryLayerConfig(
    // 短期记忆配置
    val shortTermCapacity: Int = 100,          // 短期记忆容量

    // 中期记忆配置
    val midTermDays: Int = 7,                  // 中期记忆天数
    val summaryFrequencyHours: Int = 24,       // 摘要生成频率（小时）
    val summaryMinMessages: Int = 10,          // 最少消息数才生成摘要

    // 永久记忆配置
    val permanentMemoryEnabled: Boolean = true // 是否启用永久记忆
)

/**
 * 完整记忆上下文
 *
 * 整合所有层级的记忆，提供给 LLM 使用
 */
data class CompleteMemoryContext(
    val shortTerm: List<MemoryLayered.ShortTerm>,      // 短期记忆
    val midTerm: List<MemoryLayered.MidTerm>,          // 中期记忆
    val permanent: List<MemoryLayered.Permanent>       // 永久记忆
) {
    /**
     * 格式化为 Prompt 文本
     */
    fun toPromptText(): String {
        val parts = mutableListOf<String>()

        // 永久记忆（核心人格）
        if (permanent.isNotEmpty()) {
            parts.add("# 核心人格")
            permanent.groupBy { it.category }.forEach { (category, traits) ->
                parts.add("## ${category.displayName()}")
                traits.forEach { trait ->
                    parts.add("- ${trait.trait}")
                }
            }
            parts.add("")
        }

        // 中期记忆（最近事件）
        if (midTerm.isNotEmpty()) {
            parts.add("# 最近事件")
            midTerm.sortedByDescending { it.timestamp }.forEach { memory ->
                parts.add("- ${memory.summary}")
            }
            parts.add("")
        }

        // 短期记忆（当前对话）
        if (shortTerm.isNotEmpty()) {
            parts.add("# 当前对话")
            shortTerm.forEach { memory ->
                val role = if (memory.message.role == MessageRole.USER) "用户" else "AI"
                parts.add("$role: ${memory.message.content}")
            }
        }

        return parts.joinToString("\n")
    }
}

/**
 * 人格类别显示名称
 */
private fun PersonalityCategory.displayName(): String {
    return when (this) {
        PersonalityCategory.CORE_VALUES -> "核心价值观"
        PersonalityCategory.INTERESTS -> "兴趣爱好"
        PersonalityCategory.SPEAKING_STYLE -> "说话风格"
        PersonalityCategory.BEHAVIOR_PATTERN -> "行为模式"
        PersonalityCategory.RELATIONSHIP -> "关系定位"
        PersonalityCategory.BACKGROUND -> "背景故事"
    }
}
