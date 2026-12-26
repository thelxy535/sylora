package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryNodeEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal data class StoryMessage(
    val id: String, val user: String, val character: String, val role: String, val time: Long,
    val text: String, val favorite: Boolean, val image: String?, val replyTo: String? = null
)

internal data class StoryMemory(val node: MemoryNodeEntity, val messageId: String?) {
    val agreement = node.kind == "commitment" || agreementWords.containsMatchIn(node.content)
    val anniversary = node.kind == "anniversary" || anniversaryWords.containsMatchIn(node.content)
    val fictional = node.subjectRole == "assistant" || node.subjectRole == "companion" || node.subjectRole == "character"
    val personal = node.subjectRole == "user" && node.kind != NarrativeKinds.RELATIONSHIP && !agreement

    private companion object {
        val agreementWords = Regex("我们(?:约好|说好|约定|答应)|共同约定|彼此承诺|\\bwe agreed\\b", RegexOption.IGNORE_CASE)
        val anniversaryWords = Regex("纪念日|周年|生日|\\b(?:anniversary|birthday)\\b", RegexOption.IGNORE_CASE)
    }
}

internal data class StoryDay(
    val date: LocalDate, val messages: Int, val firstMessageId: String?,
    val memories: List<StoryMemory>, val album: List<StoryMessage>
)

internal data class MemoryStory(
    val today: LocalDate, val days: List<StoryDay>, val memories: List<StoryMemory>, val activeCount: Int
) {
    val firstChat = days.lastOrNull { it.messages > 0 }
    val chatDays = days.count { it.messages > 0 }
    val weeks = days.groupBy { it.date.monday() }
    val currentWeek = today.monday()
    val weekStarts = if (currentWeek in weeks) weeks.keys.toList() else listOf(currentWeek) + weeks.keys
}

private fun LocalDate.monday() = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** A null link means the source exists but no current chat message can substantiate it. */
internal data class StoryEvidence(val nodeId: String, val messageId: String?)

private val optOut = Regex(
    "(?:别|不要|不用|不许|请勿|禁止|不想让你|不能).{0,18}?(?:记|保存|存入|存到|存下|再提)|" +
        "忘掉|忘了吧|忘记(?:这|刚才|我说)|(?:清除|删除|删掉).{0,12}记忆|" +
        "\\b(?:do\\s+not|don['’]t|never)\\s+(?:remember|save|memorize)|\\bforget\\s+(?:it|that|this|what)\\b",
    RegexOption.IGNORE_CASE
)

private class DayBuilder {
    var count = 0
    var first: String? = null
    val memories = mutableListOf<StoryMemory>()
    val album = mutableListOf<StoryMessage>()
}

/** Only dated activity, explicit album items and current nodes leave this projection. Never publish snapshots. */
internal fun buildMemoryStory(
    user: String, character: String, now: Long, zone: ZoneId,
    nodes: List<MemoryNodeEntity>, evidence: List<StoryEvidence>,
    withheldMessages: Set<String>, withheldText: Collection<String>,
    // In chronological order; callers only supply the active path of ordinary one-to-one chat.
    messages: Sequence<StoryMessage>
): MemoryStory {
    val scope = MemoryScopeKey.forCharacter(user, character)
    fun date(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val scoped = nodes.filter { it.scopeKey == scope }
    val links = evidence.groupBy { it.nodeId }
    val eligible = scoped.filter {
        it.status == "active" && it.validFrom <= now && (it.validUntil ?: Long.MAX_VALUE) > now &&
            it.updatedAt <= now && it.content.isNotBlank() && !optOut.containsMatchIn(it.content) && !optOut.containsMatchIn(it.title)
    }
    // The library retains history; a newer conflicting approval must win even across week boundaries.
    val facts = eligible.filter { it.subjectRole == "user" }.sortedByDescending { it.updatedAt }
    fun replaced(text: String, time: Long): Boolean {
        for (newer in facts) {
            if (newer.updatedAt <= time) break
            if (newer.content != text && MemoryConflictDetector.supersedes(newer.content, text)) return true
        }
        return false
    }
    val current = eligible.filterNot { it.subjectRole == "user" && replaced(it.content, it.updatedAt) }
        .sortedByDescending { it.updatedAt }
    val visibleIds = current.mapTo(hashSetOf()) { it.id }
    val approvedSources = mutableMapOf<String, String>()
    val denied = withheldMessages.toMutableSet()
    val hiddenText = withheldText.mapTo(hashSetOf(), ReflectionEvidence::key)
    val sourceIds = hashSetOf<String>()
    for (node in scoped) {
        val sources = links[node.id].orEmpty()
        sources.mapNotNullTo(sourceIds) { it.messageId }
        if (node.id !in visibleIds) hiddenText.add(ReflectionEvidence.key(node.content))
        // The original evidence is immutable, including after the user edits the node.
        if (node.id !in visibleIds || node.currentVersion > 1) {
            sources.mapNotNullTo(denied) { it.messageId }
        } else {
            sources.forEach { link -> link.messageId?.let { approvedSources[it] = node.content } }
        }
    }
    hiddenText.remove("")
    fun quotesHiddenText(message: StoryMessage): Boolean {
        if (hiddenText.isEmpty() || message.text.isBlank()) return false
        val normalized = ReflectionEvidence.key(message.text)
        // A newer, explicitly approved negation can contain the previous preference as a substring.
        if (approvedSources[message.id]?.let(ReflectionEvidence::key) == normalized) return false
        return normalized in hiddenText || hiddenText.any { it.length >= 2 && it in normalized }
    }
    val liveSources = mutableMapOf<String, String>()
    val days = sortedMapOf<LocalDate, DayBuilder>(reverseOrder())
    var hideReply = false
    for (message in messages) {
        if (message.user != user || message.character != character || message.time > now || message.id.isBlank() ||
            (message.role != "user" && message.role != "assistant") ||
            (message.text.isBlank() && message.image.isNullOrBlank())) continue
        val fromUser = message.role == "user"
        val refused = optOut.containsMatchIn(message.text) || message.replyTo in denied
        if (message.id in sourceIds && !refused && message.id !in withheldMessages) liveSources[message.id] = message.role
        val albumItem = message.favorite || !message.image.isNullOrBlank()
        val hidden = refused || message.id in denied || (!fromUser && hideReply) ||
            (albumItem && (quotesHiddenText(message) || replaced(message.text, message.time)))
        if (fromUser) hideReply = hidden
        if (hidden) {
            denied.add(message.id)
            continue
        }
        val day = days.getOrPut(date(message.time), ::DayBuilder)
        if (day.first == null) day.first = message.id
        day.count++
        if (albumItem) day.album.add(message)
    }
    val memories = current.mapNotNull { node ->
        val sources = links[node.id].orEmpty()
        if (sources.any { it.messageId !in liveSources } ||
            (node.subjectRole == "user" && sources.isNotEmpty() && sources.none { liveSources[it.messageId] == "user" })) {
            return@mapNotNull null
        }
        val original = sources.firstOrNull { it.messageId !in denied &&
            (node.subjectRole != "user" || liveSources[it.messageId] == "user") }?.messageId
        val display = if (node.currentVersion > 1) node.copy(title = node.content.take(32)) else node
        StoryMemory(display, original).also { days.getOrPut(date(node.updatedAt), ::DayBuilder).memories.add(it) }
    }
    return MemoryStory(date(now), days.map { (day, records) ->
        StoryDay(day, records.count, records.first, records.memories, records.album.asReversed())
    }, memories, scoped.count { it.status == "active" })
}
