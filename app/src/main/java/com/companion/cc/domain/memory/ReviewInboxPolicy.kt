package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryReviewEntity

data class ReviewInboxGroup(
    val key: String,
    val items: List<MemoryReviewEntity>
) {
    val representative: MemoryReviewEntity get() = items.maxByOrNull { it.confidence } ?: items.first()
    val confidence: Double get() = items.map { it.confidence }.average().coerceIn(0.0, 1.0)
}

/** Groups noisy reflection candidates before they reach the user-facing inbox. */
object ReviewInboxPolicy {
    private val sensitive = Regex(
        "住在|住址|家在|地址|门牌|定位|电话|手机号|邮箱|微信号|身份证|证件|护照|生日|姓名|名字是|我叫|真名|密码|口令|验证码|密钥|账号|帐号|银行卡|余额|收入|工资|负债|" +
            "健康|疾病|诊断|患有|生病|病史|过敏|抑郁|焦虑症|治疗|医院|吃药|怀孕|性取向|隐私|秘密|保密|别记|不要记|别保存|不要保存|承诺|答应|保证|约定|提醒我|" +
            "分手|复合|在一起了|开始交往|确立关系|结婚|离婚|@|\\d{5}|(?:\\d[ -]?){7}|" +
            "\\b(?:address|live (?:in|at)|name is|birthday|phone|email|password|diagnosed|allergic|promise[ds]?|secret|do not remember|don't remember)\\b",
        RegexOption.IGNORE_CASE
    )

    fun group(reviews: List<MemoryReviewEntity>): List<ReviewInboxGroup> {
        val groups = linkedMapOf<String, MutableList<MemoryReviewEntity>>()
        reviews.sortedWith(compareByDescending<MemoryReviewEntity> { it.confidence }.thenByDescending { it.createdAt })
            .forEach { review ->
                val key = keyFor(review)
                groups.getOrPut(key) { mutableListOf() }.add(review)
            }
        return groups.map { (key, items) -> ReviewInboxGroup(key, items) }
    }

    fun isSensitive(review: MemoryReviewEntity): Boolean =
        review.kind == "commitment" || sensitive.containsMatchIn(review.content) || sensitive.containsMatchIn(review.title)

    /** These items need a deliberate, visible decision even when ordinary items are batched. */
    fun isBatchable(review: MemoryReviewEntity): Boolean =
        review.status == "pending" && review.kind != NarrativeKinds.RELATIONSHIP && !isSensitive(review) &&
            !ReflectionEvidence.isCorrection(review.content) && !ReflectionEvidence.isCorrection(review.title)

    private fun keyFor(review: MemoryReviewEntity): String {
        if (!isBatchable(review)) return "individual:${review.id}"
        val text = "${review.title} ${review.content}"
        val topic = when {
            text.containsAny("火锅", "吃", "饭", "喝", "食物") -> "food"
            text.containsAny("书", "画", "音乐", "电影", "游戏") -> "interest"
            text.containsAny("工作", "学校", "学习", "项目") -> "work-study"
            text.containsAny("喜欢", "偏好", "习惯") -> "preference"
            else -> review.kind
        }
        return "$topic:${review.kind}"
    }

    private fun String.containsAny(vararg markers: String): Boolean = markers.any { contains(it) }
}
