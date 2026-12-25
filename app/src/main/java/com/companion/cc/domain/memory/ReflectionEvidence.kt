package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemorySourceEntity
import java.text.Normalizer

/** The model selects user statements; it cannot supply its own facts, titles or evidence IDs. */
internal object ReflectionEvidence {
    data class Statement(val sourceId: String, val text: String)

    private val sourceTypes = setOf("message", "message_image")
    private val metadata = Regex("(?m)^\\[(?:action|image|image-analysis)]")
    private val boundary = Regex("(?<=[。！？!?])|[\\r\\n]+")
    private val unsupported = Regex(
        "[?？吗呢‘’“”\"「」]|么[。！!]?$|是不是|有没有|能不能|会不会|喜不喜欢|要不要|对不对|怎么|为什么|哪里|哪儿|多少|谁|什么|" +
            "可能|大概|应该|也许|或许|好像|似乎|不确定|猜|假如|如果|假设|要是|比如|例如|扮演|开玩笑|听说|别人说|你说|你觉得|说过|说我|我想知道|不一定|说不定|不记得|" +
            "(?i)\\b(?:maybe|perhaps|might|if|guess|probably|suppose|pretend|unsure)\\b"
    )
    private val personal = Regex(
        "^(?:(?:更正一下|更正|纠正一下|其实|现在|以前|最近|今天|昨天|明天|请记住|记住|对了)[，,:：\\s]*)*" +
            "(?:我|本人|不再喜欢|不喜欢|喜欢|讨厌|偏好|爱吃|习惯|住在|搬到|不是.+而是|(?i:I\\b|my\\b|we\\b))"
    )
    private val optOut = Regex(
        "(?:不要|别|不用|不许|请勿)\\s*(?:把这(?:句|段|条|件事)(?:话|消息)?|帮我)?\\s*(?:记|保存|存入记忆|存到记忆|存为记忆|写入记忆)|" +
            "\\b(?:do\\s+not|don['’]t|never)\\s+(?:remember|save|memorize)\\b", RegexOption.IGNORE_CASE
    )
    private val whitespace = Regex("\\s+")
    private val subject = Regex("^(?:用户|本人|我)(?!们)")
    private val correction = Regex(
        "更正|纠正|说错|记错|改成|改为|不再|不是.+(?:而是|是)|以前.+现在|搬到|搬去|改名|" +
            "\\b(?:correction|no longer|instead of|was wrong)\\b", RegexOption.IGNORE_CASE
    )

    fun statements(scopeKey: String, sources: List<MemorySourceEntity>): List<Statement> = buildList {
        for (source in sources) {
            if (source.scopeKey != scopeKey || source.sourceType !in sourceTypes) continue
            val snapshot = source.contentSnapshot
            // Never search for a nested user: prefix in a reply, or treat image analysis as user speech.
            if (!snapshot.startsWith("user: ")) continue
            val end = metadata.find(snapshot)?.range?.first ?: snapshot.length
            val text = snapshot.substring(6, end)
            // A later sentence can opt the entire message out, not just itself.
            if (optOut.containsMatchIn(text)) continue
            for (raw in boundary.splitToSequence(text)) {
                val line = raw.trim()
                if (line.length !in 3..2000 || unsupported.containsMatchIn(line) || !personal.containsMatchIn(line)) continue
                add(Statement(source.id, line))
            }
        }
    }

    /** Keep negation, quantities, dates, clauses and word boundaries intact. */
    fun key(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .trim().trimEnd('。', '.', '!').replace(whitespace, " ").replaceFirst(subject, "").trim().lowercase()

    fun isCorrection(text: String) = correction.containsMatchIn(text)
}
