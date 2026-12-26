package com.companion.cc.domain.vision

import com.companion.cc.domain.model.VisionAnalysis

/**
 * 解析视觉模型约定的六行结构化文本。
 *
 * Gemini、OpenAI 兼容服务和自建网关共用同一解析规则，避免服务切换后
 * 图片分析结果的字段行为不一致。
 */
object VisionResponseParser {
    private const val EMPTY_VALUE = "无"
    private val separators = charArrayOf(':', '：')
    private val fieldNames = setOf("主要对象", "环境", "动作", "文字", "氛围", "语境理解")

    fun parse(rawResponse: String, confidence: Float): VisionAnalysis {
        val fields = HashMap<String, String>(8)
        for (line in rawResponse.lineSequence()) {
            val separator = line.indexOfAny(separators)
            if (separator < 0) continue
            val key = line.substring(0, separator).trim()
            if (key !in fieldNames || key in fields) continue
            val value = line.substring(separator + 1).trim()
            if (value.isNotEmpty() && value != EMPTY_VALUE) fields[key] = value
            if (fields.size == fieldNames.size) break
        }

        fun extractList(key: String): List<String> = fields[key]
            ?.split("、", ",", "，")
            ?.map(String::trim)
            ?.filter(String::isNotBlank)
            ?: emptyList()

        return VisionAnalysis(
            mainSubjects = extractList("主要对象"),
            environment = fields["环境"],
            actions = extractList("动作"),
            textContent = fields["文字"],
            mood = fields["氛围"],
            contextualMeaning = fields["语境理解"],
            confidence = confidence.coerceIn(0f, 1f),
            rawResponse = rawResponse
        )
    }
}
