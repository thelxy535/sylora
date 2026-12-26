package com.companion.cc.domain.chat

import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole

/** Builds a model context independently from the UI message window. */
object ConversationContextBuilder {
    fun build(
        messages: List<Message>,
        maxMessages: Int = 24,
        maxCharacters: Int = 12_000,
        maxTokens: Int = 3_000,
        relevantMessageIds: Set<String> = emptySet()
    ): List<Map<String, String>> {
        if (messages.isEmpty() || maxMessages <= 0 || maxCharacters <= 0 || maxTokens <= 0) return emptyList()

        val ordered = messages
            .filter { it.content.isNotBlank() }
            .distinctBy { it.id }
            .sortedWith(compareBy<Message> { it.timestamp }.thenBy { it.id })
        if (ordered.isEmpty()) return emptyList()

        val selected = LinkedHashSet<String>()
        val latestUserIndex = ordered.indexOfLast { it.role == MessageRole.USER }
        val latestUserId = ordered.getOrNull(latestUserIndex)?.id
        val replyTargetId = ordered.getOrNull(latestUserIndex)?.replyToId
            ?.takeIf { target -> ordered.any { it.id == target } }

        // Keep the latest user message first, then its proactive reply target and adjacent
        // assistant messages. The capacity check prevents a long assistant streak from
        // evicting the latest user message.
        fun select(id: String?) {
            if (id != null && selected.size < maxMessages) selected += id
        }
        select(latestUserId)
        select(replyTargetId)
        if (latestUserIndex >= 0) {
            var index = latestUserIndex - 1
            while (index >= 0 && ordered[index].role == MessageRole.ASSISTANT) {
                select(ordered[index].id)
                index--
            }
            var next = latestUserIndex + 1
            while (next < ordered.size && ordered[next].role == MessageRole.ASSISTANT) {
                select(ordered[next].id)
                next++
            }
        }

        // A relevant older message is more useful than an arbitrary recent message.
        ordered.filter { it.id in relevantMessageIds }
            .sortedWith(compareByDescending<Message> { it.importance }.thenByDescending { it.timestamp })
            .forEach { select(it.id) }

        ordered.asReversed().forEach { message -> select(message.id) }

        val result = ordered.filter { it.id in selected }.toMutableList()
        val protectedIds = setOfNotNull(latestUserId, replyTargetId)
        while (
            (result.sumOf { it.content.length } > maxCharacters ||
                estimateTokens(result.joinToString("\n") { it.content }) > maxTokens) &&
            result.size > 1
        ) {
            val removable = result.indexOfFirst { it.id !in protectedIds }
            if (removable < 0) break
            result.removeAt(removable)
        }

        // A single oversized message still needs a bounded request. Prefer preserving the
        // latest user message, but truncate its tail when no other message can be removed.
        val bounded = if (
            result.sumOf { it.content.length } > maxCharacters ||
                estimateTokens(result.joinToString("\n") { it.content }) > maxTokens
        ) {
            val latest = result.lastOrNull { it.id == latestUserId } ?: result.lastOrNull()
            if (latest == null) emptyList()
            else listOf(latest.copy(content = truncateToBudget(latest.content, maxCharacters, maxTokens)))
        } else {
            result
        }
        return bounded.map { message ->
            mapOf(
                "role" to if (message.role == MessageRole.USER) "user" else "assistant",
                "content" to message.content
            )
        }
    }

    /** Conservative estimate for mixed Chinese/Latin prompts without a tokenizer dependency. */
    fun estimateTokens(text: String): Int {
        var tokens = 0
        var asciiRun = 0
        text.forEach { char ->
            if (char.code <= 0x7f) {
                asciiRun++
            } else {
                tokens += (asciiRun + 3) / 4
                asciiRun = 0
                tokens++
            }
        }
        return tokens + (asciiRun + 3) / 4
    }

    private fun truncateToBudget(content: String, maxCharacters: Int, maxTokens: Int): String {
        var tokens = 0
        var asciiRun = 0
        val limit = minOf(content.length, maxCharacters)
        for (index in 0 until limit) {
            if (content[index].code <= 0x7f) {
                if (asciiRun++ % 4 == 0) tokens++
            } else {
                asciiRun = 0
                tokens++
            }
            if (tokens > maxTokens) return content.safePrefix(index)
        }
        return content.safePrefix(limit)
    }
}
