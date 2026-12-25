package com.companion.cc.domain.memory

import com.companion.cc.data.local.entity.MemoryNodeEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class MemoryStoryTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val monday = Instant.parse("2025-12-28T16:00:00Z").toEpochMilli()
    private val user = "a"
    private val character = "one"
    private val scope = MemoryScopeKey.forCharacter(user, character)
    private fun message(id: String, text: String = id) = StoryMessage(id, user, character, "user", monday, text, true, null)
    private fun node(id: String, content: String = id) = MemoryNodeEntity(id, scope, "fact", "user", "user", content,
        content, validFrom = 1, createdAt = 1, updatedAt = monday)

    private fun story(
        messages: List<StoryMessage> = emptyList(), nodes: List<MemoryNodeEntity> = emptyList(),
        links: List<StoryEvidence> = emptyList(), withheld: Set<String> = emptySet(), text: List<String> = emptyList()
    ) = buildMemoryStory(user, character, monday + 1, zone, nodes, links, withheld, text, messages.asSequence())

    @Test
    fun localMondayMidnightSplitsWeeksEvenWhenUtcIsStillSunday() {
        val first = message("sun").copy(time = monday - 1, favorite = false)
        val photo = message("photo", "").copy(image = "content://album/picture", favorite = false)
        val mine = message("monday")
        val answer = message("reply").copy(role = "assistant")
        val result = story(listOf(first, photo, mine, answer), listOf(node("accepted")),
            listOf(StoryEvidence("accepted", "monday")))
        assertEquals(listOf(LocalDate.parse("2025-12-29"), LocalDate.parse("2025-12-22")), result.weekStarts)
        assertEquals("sun", result.firstChat?.firstMessageId)
        assertEquals(2, result.chatDays)
        val day = result.weeks.getValue(result.currentWeek).single()
        assertEquals(3, day.messages)
        assertEquals(listOf(answer, mine, photo), day.album)
        assertEquals("monday", day.memories.single().messageId)
        assertTrue(result.days.last().album.isEmpty())
    }

    @Test
    fun changedNodeKeepsOnlyCurrentTextAndNeverOffersItsUnchangedHistoricalEvidence() {
        val edited = node("edited", "我喜欢茶").copy(title = "我喜欢咖啡", currentVersion = 2)
        val result = story(listOf(message("old", "我喜欢咖啡"), message("copy", "我喜欢咖啡。"),
            message("clean"), message("quote", "我记得你喜欢咖啡，没错吧？").copy(role = "assistant")),
            listOf(edited), listOf(StoryEvidence("edited", "old")), text = listOf("我喜欢咖啡"))
        val memory = result.memories.single()
        assertEquals("我喜欢茶", memory.node.title)
        assertNull(memory.messageId)
        assertEquals("clean", result.firstChat?.firstMessageId)
        assertEquals("clean", result.days.single().album.single().id)
    }

    @Test
    fun newerConflictingApprovalRemovesOldWeekAndOldPhoto() {
        val old = node("old", "我喜欢咖啡").copy(updatedAt = monday - 1)
        val new = node("new", "我不再喜欢咖啡")
        val result = story(listOf(message("before", old.content).copy(time = monday - 1, image = "file:///old"),
            message("after", new.content)), listOf(old, new),
            listOf(StoryEvidence(old.id, "before"), StoryEvidence(new.id, "after")))
        assertEquals(listOf(new), result.memories.map { it.node })
        assertEquals("after", result.days.single().album.single().id)
        assertEquals(1, result.weeks.size)
    }

    @Test
    fun revokedExpiredRejectedMissingAndOptedOutSourcesCannotLeakThroughFavoritesOrReplies() {
        val inactive = listOf("do_not_recall", "deleted", "superseded", "pending", "revoked").map { node(it).copy(status = it) } +
            listOf(node("expired").copy(validUntil = monday + 1), node("future").copy(validFrom = monday + 2))
        val messages = inactive.map { message(it.id) } + listOf(
            message("rejected"), message("quoted").copy(role = "assistant", replyTo = "rejected"),
            message("cn", "我喜欢花。不要记录这件事").copy(image = "content://secret"),
            message("echo").copy(role = "assistant"), message("en", "My pet is Mimi. Don't remember this."),
            message("not-user").copy(role = "system"), message("cross").copy(user = "b"),
            message("other").copy(character = "two"), message("late").copy(time = monday + 2)
        )
        val linked = inactive + listOf(node("cn"), node("en"), node("missing"), node("rejected"), node("cross"))
        val result = story(messages, linked + node("foreign").copy(scopeKey = MemoryScopeKey.forCharacter("b", character)) +
            node("invalid-link"), linked.map { StoryEvidence(it.id, it.id) } + StoryEvidence("invalid-link", null),
            withheld = setOf("rejected"))
        assertTrue(result.memories.isEmpty())
        assertTrue(result.days.isEmpty())
    }

    @Test
    fun fictionalSpeechIsNotPersonalEvidenceAndCategoriesRequireCurrentRecords() {
        val reply = message("reply").copy(role = "assistant")
        val result = story(listOf(reply), listOf(node("unfounded"), node("role").copy(subjectRole = "companion"),
            node("promise", "我们约好一起看海"), node("date", "我们的纪念日是五月一日"), node("my", "我喜欢春天")),
            listOf(StoryEvidence("unfounded", "reply"), StoryEvidence("role", "reply")))
        assertEquals(listOf("role"), result.memories.filter { it.fictional }.map { it.node.id })
        assertEquals(listOf("date", "my"), result.memories.filter { it.personal }.map { it.node.id })
        assertEquals("promise", result.memories.single { it.agreement }.node.id)
        assertEquals("date", result.memories.single { it.anniversary }.node.id)
    }

    @Test
    fun noDataInventsNeitherFirstMeetingNorAWeeklyEntry() {
        val empty = story()
        assertTrue(empty.days.isEmpty())
        assertTrue(empty.weeks.isEmpty())
        assertNull(empty.firstChat)
        assertEquals(0, empty.chatDays)
        val pastOnly = story(listOf(message("older").copy(time = monday - 1)))
        assertFalse(pastOnly.currentWeek in pastOnly.weeks)
        assertEquals(pastOnly.currentWeek, pastOnly.weekStarts.first())
        assertEquals("older", pastOnly.weeks.getValue(pastOnly.weekStarts.last()).single().firstMessageId)
    }
}
