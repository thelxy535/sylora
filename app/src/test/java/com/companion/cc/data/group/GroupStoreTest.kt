package com.companion.cc.data.group

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.CharacterCleanupTaskEntity
import com.companion.cc.data.local.entity.CharacterMemoryCapsuleEntity
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.data.mapper.CustomCharacterMapper
import com.companion.cc.data.repository.RoomCharacterDeletionTransaction
import com.companion.cc.domain.character.RecentActivity
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRules
import com.companion.cc.domain.group.PeerTie
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.PersonalityTraits
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GroupStoreTest {
    private lateinit var database: AppDatabase
    private lateinit var store: GroupStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        store = GroupStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test fun `peer evidence belongs to a shared membership in one daily room only`() = runTest {
        val names = mapOf("a" to "青柚", "b" to "瓷墨", "c" to "小陶")
        val ids = names.keys.toList()
        val room = store.create("u1", "茶会", ids, GroupMode.CHAT)
        suspend fun project(id: String, who: String = "a") = store.context("u1", id, who, names).peerTies
        suspend fun exchange(id: String) {
            store.append("u1", id, "a", "青柚", "@瓷墨 要一起喝茶吗？")
            store.append("u1", id, "b", "瓷墨", "好呀！")
        }
        store.append("u1", room, "a", "青柚", "@瓷墨 要一起喝茶吗？")
        store.append("u1", room, null, "我", "你们还在吗？")
        store.append("u1", room, "b", "瓷墨", "好呀！")
        assertTrue(project(room).isEmpty())
        exchange(room)
        repeat(165) { store.append("u1", room, "c", "小陶", "路过$it") }
        assertEquals(mapOf("b" to PeerTie.MET), project(room))
        assertEquals(mapOf("a" to PeerTie.MET), project(room, "b"))
        assertTrue(project(room, "c").isEmpty())
        assertTrue(store.context("u2", room, "a", names).peerTies.isEmpty())
        for (mode in GroupMode.entries) {
            val other = store.create("u1", "另一群", ids, mode)
            store.append("u1", other, "c", "小陶", "在吗？")
            assertTrue(project(other).isEmpty())
            if (mode != GroupMode.CHAT) {
                exchange(other)
                assertTrue(project(other).isEmpty())
            }
        }
        store.update("u1", room, "茶会", listOf("a", "c"), GroupMode.CHAT)
        assertTrue(project(room).isEmpty())
        store.update("u1", room, "茶会", ids, GroupMode.CHAT)
        assertTrue(project(room).isEmpty() && project(room, "b").isEmpty())
        exchange(room)
        assertEquals(PeerTie.MET, project(room)["b"])
        database.groupDao().deleteLines("u1", room)
        assertTrue(project(room).isEmpty())
    }

    @Test
    fun `create update and append enforce size validation`() = runTest {
        val roomId = store.create("u1", "  周末茶会  ", listOf("a", "b"), GroupMode.CHAT)
        val room = store.rooms("u1").first().single()
        assertEquals("周末茶会", room.name)
        assertEquals(listOf("a", "b"), room.memberIds)
        assertEquals(GroupMode.CHAT, room.mode)

        assertRejected { store.create("u1", "   ", listOf("a", "b"), GroupMode.CHAT) }
        assertRejected { store.create("u1", "x".repeat(41), listOf("a", "b"), GroupMode.CHAT) }
        assertRejected { store.create("u1", "群", listOf("a"), GroupMode.CHAT) }
        assertRejected {
            store.create("u1", "群", listOf("a", "b", "c", "d", "e", "f", "g", "h", "i"), GroupMode.CHAT)
        }
        assertRejected { store.create("u1", "群", listOf("a", "a"), GroupMode.CHAT) }
        assertRejected { store.create("u1", "群", listOf("a", "  "), GroupMode.CHAT) }
        assertRejected { store.create("   ", "群", listOf("a", "b"), GroupMode.CHAT) }
        assertRejected { store.append("u1", roomId, null, "我", "   ") }
        assertRejected { store.append("u1", roomId, null, "我", "") }
        assertRejected { store.append("u1", "missing-room", null, "我", "你好") }

        val forty = "群".repeat(40)
        val renamed = store.create("u1", forty, listOf("a", "b"), GroupMode.CHAT)
        assertEquals(forty, store.rooms("u1").first().first { it.id == renamed }.name)

        assertRejected { store.update("u1", roomId, "改名", listOf("a"), GroupMode.CHAT) }
        assertRejected { store.update("u1", roomId, "改名", listOf("a", "a"), GroupMode.CHAT) }
        assertRejected { store.update("u1", roomId, "改名", listOf("a", "b"), GroupMode.STORY) }
        assertRejected { store.update("u1", "missing-room", "改名", listOf("a", "b"), GroupMode.CHAT) }

        store.update("u1", roomId, "新茶会", listOf("b", "c"), GroupMode.CHAT)
        val updated = store.rooms("u1").first().first { it.id == roomId }
        assertEquals("新茶会", updated.name)
        assertEquals(listOf("b", "c"), updated.memberIds)
    }

    @Test fun `recent public activity projects no text and obeys membership mode expiry and deletion`() = runTest {
        val room = store.create("u1", "秘密房间", listOf("a", "b"), GroupMode.CHAT)
        val start = store.append("u1", room, "a", "甲", "我准备去食堂吃饭，暗号是蓝鸟。")
        store.append("u1", room, "b", "乙", "我正在看书。")
        store.append("u1", room, null, "我", "我准备回家")
        store.append("u1", room, "a", "甲", "嗯嗯。")
        for (mode in listOf(GroupMode.ROLEPLAY, GroupMode.STORY)) {
            val other = store.create("u1", "故事", listOf("a", "b"), mode)
            store.append("u1", other, "a", "甲", "我正在开会。")
        }
        val now = start.createdAt + 45_000
        val progress = requireNotNull(store.recentActivity("u1", "a", now)).latest.guidance(now)
        assertTrue("45 秒前" in progress && "准备吃饭" in progress)
        assertFalse(listOf("蓝鸟", "食堂", "秘密房间", "开会", "看书", "回家").any { it in progress })
        assertEquals("", store.privateMemories("u1", "a"))
        assertEquals(null, store.recentActivity("u2", "a", now))
        assertEquals(null, store.recentActivity("u1", "a", start.createdAt - 1))
        assertEquals(null, store.recentActivity("u1", "a", start.createdAt + RecentActivity.WINDOW_MS))
        store.update("u1", room, "群", listOf("b", "c"), GroupMode.CHAT)
        store.update("u1", room, "群", listOf("a", "b"), GroupMode.CHAT)
        assertEquals(null, store.recentActivity("u1", "a", now))
        assertTrue("正在看书" in requireNotNull(store.recentActivity("u1", "b", now)).latest.guidance(now))
        store.delete("u1", room)
        assertEquals(null, store.recentActivity("u1", "b", now))
    }

    private suspend fun activityLine(room: String, seq: Long, at: Long, text: String) {
        database.groupDao().insertLine(GroupLineEntity(
            id = "$room-$seq", seq = seq, roomId = room, userId = "u1", senderId = "a",
            senderName = "甲", text = text, createdAt = at, remembered = false
        ))
    }

    @Test fun `latest declaration selects a room without inheriting another rooms clock or companions`() = runTest {
        val outing = store.create("u1", "外出", listOf("a", "b"), GroupMode.CHAT)
        val lunch = store.create("u1", "午饭", listOf("a", "b"), GroupMode.CHAT)
        val at = 2_000_000L
        activityLine(outing, 1, at, "我们准备去食堂吃饭然后拍银杏。")
        activityLine(lunch, 1, at + 1_000, "我准备去吃饭。")
        activityLine(outing, 2, at + 10_000, "我在排队。")
        repeat(70) { activityLine(lunch, it + 2L, at + 11_000, "嗯。") }

        val outingState = requireNotNull(store.recentActivity("u1", "a", at + 12_000)).latest
        assertEquals(at, outingState.at)
        assertEquals(at + 10_000, outingState.updatedAt)
        val hint = outingState.guidance(at + 12_000)
        assertTrue("正在排队。未说明排队目的" in hint && "拍照" in hint && "同行者" in hint)

        activityLine(lunch, 72, at + 13_000, "我在排队。")
        val lunchState = requireNotNull(store.recentActivity("u1", "a", at + 14_000)).latest
        assertEquals(at + 1_000, lunchState.at)
        assertEquals(at + 13_000, lunchState.updatedAt)
        val separate = lunchState.guidance(at + 14_000)
        assertTrue("正在排队。未说明排队目的" in separate)
        assertFalse("拍照" in separate || "同行者" in separate)
    }

    @Test fun `a single roadside photo does not replace the shared meal outing in private projection`() = runTest {
        val room = store.create("u1", "外出", listOf("a", "b"), GroupMode.CHAT)
        val at = 2_000_000L
        activityLine(room, 1, at, "我和小麦准备去食堂吃饭。")
        activityLine(room, 2, at + 10_000, "我拍了一张路边的银杏。")
        val state = requireNotNull(store.recentActivity("u1", "a", at + 10_000)).latest
        assertEquals(at, state.at)
        val hint = state.guidance(at + 10_000)
        assertTrue("吃饭" in hint && "同行者" in hint)
        assertFalse("小麦" in hint || "银杏" in hint)
    }

    @Test
    fun `rooms and lines are isolated per account`() = runTest {
        val roomId = store.create("u1", "秘密群", listOf("a", "b"), GroupMode.CHAT)
        val line = store.append("u1", roomId, "a", "甲", "只属于 u1")
        store.remember("u1", roomId, line.id, true)
        store.create("u2", "另一个群", listOf("a", "b"), GroupMode.CHAT)

        val u2Rooms = store.rooms("u2").first()
        assertEquals(listOf("另一个群"), u2Rooms.map { it.name })
        assertTrue(store.lines("u2", roomId, 20).first().isEmpty())
        assertTrue(store.context("u2", roomId, "a").lines.isEmpty())
        assertEquals("", store.privateMemories("u2", "a"))

        assertRejected { store.append("u2", roomId, null, "我", "越权") }
        assertRejected { store.update("u2", roomId, "篡改", listOf("a", "b"), GroupMode.CHAT) }
        store.remember("u2", roomId, line.id, false)
        store.delete("u2", roomId)

        assertEquals(1, store.rooms("u1").first().size)
        assertEquals(listOf("只属于 u1"), store.lines("u1", roomId, 20).first().map { it.text })
        assertTrue(store.lines("u1", roomId, 20).first().single().remembered)
        assertTrue(store.privateMemories("u1", "a").contains("只属于 u1"))
        assertTrue(store.privateMemories("u1", "a").contains("秘密群"))
    }

    @Test
    fun `lines returns the most recent window old to new`() = runTest {
        val roomId = store.create("u1", "聊天", listOf("a", "b"), GroupMode.CHAT)
        val appended = (1..5).map { index ->
            store.append("u1", roomId, if (index % 2 == 0) "a" else null, if (index % 2 == 0) "甲" else "我", "m$index")
        }

        assertEquals(listOf("m3", "m4", "m5"), store.lines("u1", roomId, 3).first().map { it.text })
        assertEquals(appended.map { it.id }, store.lines("u1", roomId, 99).first().map { it.id })
        assertTrue(store.lines("u1", roomId, 0).first().isEmpty())
        assertTrue(store.lines("u1", roomId, -2).first().isEmpty())
        assertTrue(store.lines("u1", "missing", 10).first().isEmpty())
        assertTrue(store.lines("u1", roomId, 1).first().single().senderId == null)
    }

    @Test
    fun `context is bounded deduplicated and keeps old marked memories`() = runTest {
        val roomId = store.create("u1", "聊天", listOf("a", "b"), GroupMode.CHAT)
        val first = store.append("u1", roomId, "a", "甲", "旧记忆一")
        val second = store.append("u1", roomId, "b", "乙", "旧记忆二")
        store.remember("u1", roomId, first.id, true)
        store.remember("u1", roomId, second.id, true)
        repeat(30) { index ->
            store.append("u1", roomId, if (index % 2 == 0) "a" else "b", "成员", "近期${index + 1}")
        }

        val context = store.context("u1", roomId, "a").lines
        assertEquals(context.map { it.id }.distinct().size, context.size)
        assertEquals(context.map { it.id }, store.lines("u1", roomId, 200).first().map { it.id }.filter { row ->
            row in context.map { it.id }
        })
        assertEquals("旧记忆一", context.first().text)
        assertTrue(context.any { it.text == "旧记忆二" })
        assertTrue(context.any { it.text == "近期30" })
        assertFalse(context.any { it.text == "近期1" })
        assertTrue(context.size <= GroupRules.CONTEXT_RECENT_LIMIT + GroupRules.CONTEXT_REMEMBERED_LIMIT)

        // Marking a line that is also inside the recent window must not duplicate it.
        val recentMarked = context.last()
        store.remember("u1", roomId, recentMarked.id, true)
        val deduped = store.context("u1", roomId, "a").lines
        assertEquals(deduped.map { it.id }.distinct().size, deduped.size)
        assertEquals(1, deduped.count { it.id == recentMarked.id })
        assertTrue(deduped.first().text == "旧记忆一")

        // Many remembered lines stay bounded too.
        repeat(25) { index ->
            val line = store.append("u1", roomId, "a", "甲", "标记${index + 1}")
            store.remember("u1", roomId, line.id, true)
        }
        val bounded = store.context("u1", roomId, "a").lines
        assertTrue(bounded.size <= GroupRules.CONTEXT_RECENT_LIMIT + GroupRules.CONTEXT_REMEMBERED_LIMIT)
        assertEquals(bounded.map { it.id }.distinct().size, bounded.size)
        assertEquals("标记25", bounded.last().text)
    }

    @Test
    fun `returning days later finds only relevant visible history and never revives the old activity`() = runTest {
        val zone = ZoneId.of("Asia/Shanghai")
        val start = Instant.parse("2026-09-01T04:00:00Z")
        val then = GroupStore(database, Clock.fixed(start, zone))
        val id = then.create("u1", "周末", listOf("a", "b"), GroupMode.CHAT)
        val other = then.create("u1", "别的群", listOf("a", "b"), GroupMode.CHAT)
        then.append("u1", other, null, "我", "银杏巷的另一个秘密")
        val old = then.append("u1", id, "a", "甲", "我准备去吃饭。银杏巷的门牌是蓝色。")
        then.update("u1", id, "周末", listOf("a", "b", "c"), GroupMode.CHAT)
        val newer = then.append("u1", id, null, "我", "银杏巷的门牌后来换成了白色。")
        then.append("u1", id, null, "我", "@青柚 不相关的旧话")
        repeat(25) { then.append("u1", id, "b", "乙", "路过$it") }
        val later = GroupStore(database, Clock.fixed(start.plusSeconds(3 * 86400L), zone))
        val names = mapOf("a" to "青", "b" to "青柚", "c" to "瓷墨")
        later.append("u1", id, null, "我", "@青柚 你好")
        assertTrue(later.context("u1", id, "a", names).recalledIds.isEmpty())
        later.append("u1", id, null, "我", "@青柚 还记得银杏巷的门牌吗？")
        val last = later.append("u1", id, null, "我", "＠青柚后来呢？")
        val seen = later.context("u1", id, "a", names)
        assertEquals(setOf(old.id, newer.id), seen.recalledIds)
        assertEquals(listOf(old.id, newer.id), seen.lines.take(2).map { it.id })
        assertEquals(last.id, seen.lines.last().id)
        assertEquals(start.toEpochMilli(), seen.lastSpokeAt)
        assertEquals(null, seen.activity)
        assertEquals("", later.privateMemories("u1", "a"))
        assertEquals(setOf(newer.id), later.context("u1", id, "c", names).recalledIds)
        assertTrue(later.context("u2", id, "a").lines.isEmpty())
        later.update("u1", id, "周末", listOf("b", "c"), GroupMode.CHAT)
        assertEquals(setOf(newer.id), later.context("u1", id, "b", names).recalledIds)
        later.update("u1", id, "周末", listOf("a", "b", "c"), GroupMode.CHAT)
        repeat(20) { later.append("u1", id, "b", "乙", "别的话$it") }
        later.append("u1", id, null, "我", "银杏巷的门牌？")
        val rejoined = later.context("u1", id, "a")
        assertTrue(rejoined.recalledIds.isEmpty())
        assertEquals(null, rejoined.lastSpokeAt)
    }

    @Test
    fun `asking who went retrieves the named place not someone else's unrelated visit`() = runTest {
        val id = store.create("u1", "街区", listOf("a", "b"), GroupMode.CHAT)
        val plan = store.append("u1", id, "a", "甲", "明天打算去桥西阅览室。")
        val canceled = store.append("u1", id, "a", "甲", "桥西阅览室的约取消了，我要加班。")
        store.update("u1", id, "街区", listOf("a", "b", "c"), GroupMode.CHAT)
        repeat(30) { store.append("u1", id, "b", "乙", "昨天去过别处，去了没？第$it 回") }
        store.append("u1", id, null, "我", "你们昨天去过桥西阅览室吗？")
        for (pin in listOf(false, true)) {
            if (pin) store.remember("u1", id, plan.id, true)
            val view = store.context("u1", id, "b")
            val expected = listOf(plan.id, canceled.id)
            assertEquals(expected, view.lines.map { it.id }.filter { it in expected })
            assertEquals(if (pin) setOf(canceled.id) else expected.toSet(), view.recalledIds)
        }
        assertTrue(store.context("u1", id, "c").recalledIds.isEmpty())
    }

    @Test
    fun `a venue plan and its immediate correction stay together after a long absence`() = runTest {
        val zone = ZoneId.of("Asia/Shanghai")
        val first = Instant.parse("2026-12-27T08:00:00Z")
        val then = GroupStore(database, Clock.fixed(first, zone))
        val id = then.create("u1", "周日碰面", listOf("a", "b"), GroupMode.CHAT)
        val plan = then.append("u1", id, "a", "甲", "我想去桥西阅览室。")
        val revision = then.append("u1", id, "a", "甲", "临时有事，我去不了了。")
        then.update("u1", id, "周日碰面", listOf("a", "b", "c"), GroupMode.CHAT)
        val second = then.append("u1", id, "b", "乙", "我也想去桥西阅览室。")
        then.append("u1", id, "a", "甲", "改天吧。") // Not the author of the second plan.
        repeat(24) { then.append("u1", id, "b", "乙", "其它话题$it") }
        val later = GroupStore(database, Clock.fixed(first.plusSeconds(3 * 86400L), zone))
        later.append("u1", id, null, "我", "你们后来去了桥西阅览室吗？")
        assertEquals(setOf(plan.id, revision.id, second.id), later.context("u1", id, "b").recalledIds)
        assertEquals(setOf(second.id), later.context("u1", id, "c").recalledIds)
        assertTrue(later.context("u2", id, "b").lines.isEmpty())
        later.remember("u1", id, plan.id, true)
        val pinned = later.context("u1", id, "b")
        assertEquals(setOf(revision.id, second.id), pinned.recalledIds)
        assertEquals(listOf(plan.id, revision.id, second.id), pinned.lines.take(3).map { it.id })
        assertEquals(setOf(second.id), later.context("u1", id, "c").recalledIds)
        later.update("u1", id, "周日碰面", listOf("b", "c"), GroupMode.CHAT)
        assertFalse(revision.id in later.context("u1", id, "b").recalledIds)
    }

    @Test
    fun `topic matches are bounded and never displace marked messages or cross into fiction`() = runTest {
        for (mode in GroupMode.entries) {
            val id = store.create("u1", "夜谈", listOf("a", "b"), mode)
            val history = List(14) { store.append("u1", id, "a", "甲", "海棠花的第${it}张照片") }
            repeat(21) { store.append("u1", id, "b", "乙", "闲聊$it") }
            val question = store.append("u1", id, null, "我", "海棠花的照片呢？")
            val found = store.context("u1", id, "a")
            val count = if (mode == GroupMode.CHAT) GroupRules.CONTEXT_RECALL_LIMIT else 0
            assertEquals(history.takeLast(count).map { it.id }.toSet(), found.recalledIds)
            val marked = history.take(GroupRules.CONTEXT_REMEMBERED_LIMIT)
            marked.forEach { store.remember("u1", id, it.id, true) }
            val full = store.context("u1", id, "a")
            assertTrue(full.recalledIds.isEmpty())
            assertEquals(marked.map { it.id }, full.lines.filter { it.remembered }.map { it.id })
            assertEquals(question.id, full.lines.last().id)
            assertEquals(GroupRules.CONTEXT_RECENT_LIMIT + marked.size, full.lines.distinctBy { it.id }.size)
        }
    }

    @Test
    fun `new removed and rejoined members cannot read messages from their absence`() = runTest {
        val roomId = store.create("u1", "茶话会", listOf("a", "b"), GroupMode.CHAT)
        val before = store.append("u1", roomId, "a", "甲", "入群前的秘密")
        store.remember("u1", roomId, before.id, true)

        store.update("u1", roomId, "茶话会", listOf("a", "b", "c"), GroupMode.CHAT)
        assertTrue(store.context("u1", roomId, "c").lines.isEmpty())
        assertEquals("", store.privateMemories("u1", "c"))

        val cPresent = store.append("u1", roomId, "c", "丙", "入群后的问候")
        store.remember("u1", roomId, cPresent.id, true)
        assertEquals(listOf(cPresent.id), store.context("u1", roomId, "c").lines.map { it.id })
        val cMemories = store.privateMemories("u1", "c")
        assertTrue(cMemories.contains("入群后的问候"))
        assertTrue(cMemories.contains("茶话会"))
        assertTrue(cMemories.contains("丙"))
        assertFalse(cMemories.contains("入群前的秘密"))

        // b is removed: no read access at all while absent.
        store.update("u1", roomId, "茶话会", listOf("a", "c"), GroupMode.CHAT)
        assertTrue(store.context("u1", roomId, "b").lines.isEmpty())
        assertEquals("", store.privateMemories("u1", "b"))
        assertRejected { store.append("u1", roomId, "b", "乙", "迟到的回复") }
        val bAbsent = store.append("u1", roomId, "a", "甲", "乙不在时的谈话")
        store.remember("u1", roomId, bAbsent.id, true)

        // b rejoins later: older lines and the absence window stay hidden, including marked memories.
        store.update("u1", roomId, "茶话会", listOf("a", "b", "c"), GroupMode.CHAT)
        assertTrue(store.context("u1", roomId, "b").lines.isEmpty())
        assertEquals("", store.privateMemories("u1", "b"))
        val bBack = store.append("u1", roomId, "b", "乙", "乙回来后")
        store.remember("u1", roomId, bBack.id, true)
        assertEquals(listOf(bBack.id), store.context("u1", roomId, "b").lines.map { it.id })
        val bMemories = store.privateMemories("u1", "b")
        assertTrue(bMemories.contains("乙回来后"))
        assertFalse(bMemories.contains("乙不在时的谈话"))
        assertFalse(bMemories.contains("入群前的秘密"))

        // Existing members keep visibility of the whole shared history.
        val aMemories = store.privateMemories("u1", "a")
        assertTrue(aMemories.contains("入群前的秘密"))
        assertTrue(aMemories.contains("乙不在时的谈话"))
        assertTrue(aMemories.contains("乙回来后"))
    }

    @Test
    fun `marked group plans keep their source date and future rows do not crowd them out`() = runTest {
        val first = Instant.parse("2026-12-31T16:30:00Z") // Jan 1 locally
        val zone = ZoneId.of("Asia/Shanghai")
        val original = GroupStore(database, Clock.fixed(first, zone))
        val room = original.create("u1", "约书", listOf("a", "b"), GroupMode.CHAT)
        val plan = original.append("u1", room, "a", "甲", "明天想去阅览室。")
        original.remember("u1", room, plan.id, true)
        val future = GroupStore(database, Clock.fixed(first.plusSeconds(7 * 86400L), zone))
        repeat(GroupRules.PRIVATE_MEMORY_LINE_LIMIT) {
            val line = future.append("u1", room, "b", "乙", "未来的记录$it")
            future.remember("u1", room, line.id, true)
        }
        val later = GroupStore(database, Clock.fixed(first.plusSeconds(3 * 86400L), zone))
        assertEquals("[2027-01-01] 群聊「约书」· 甲：明天想去阅览室。", later.privateMemories("u1", "b"))
    }

    @Test
    fun `rolled back daily clock sees neither future plans nor pins until their time`() = runTest {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = Instant.parse("2027-01-01T13:00:00Z")
        val first = GroupStore(database, Clock.fixed(day, zone))
        val next = GroupStore(database, Clock.fixed(day.plusSeconds(86400), zone))
        val room = first.create("u1", "过年", listOf("a", "b"), GroupMode.CHAT)
        val plan = first.append("u1", room, "a", "甲", "明天想去阅览室。")
        first.remember("u1", room, plan.id, true)
        val question = first.append("u1", room, null, "我", "什么时候出发？")
        repeat(GroupRules.CONTEXT_RECENT_LIMIT + 1) {
            val future = next.append("u1", room, "b", "乙", "次日的新消息$it")
            next.remember("u1", room, future.id, true)
        }
        assertEquals(listOf(plan.id, question.id), first.context("u1", room, "a").lines.map { it.id })
        assertTrue(next.context("u1", room, "a").lines.any { it.text.startsWith("次日的新消息") })
        // Fiction's evidence is ordered by turn, not by a real-world simulated clock.
        val story = first.create("u1", "虚构场景", listOf("a", "b"), GroupMode.STORY)
        val scene = next.append("u1", story, "b", "乙", "第二幕。")
        assertEquals(scene.id, first.context("u1", story, "a").lines.single().id)
    }

    @Test
    fun `private memories only expose marked lines from chat groups and revoke on delete`() = runTest {
        val chat = store.create("u1", "日常群", listOf("a", "b"), GroupMode.CHAT)
        store.append("u1", chat, null, "我", "没有标记的话")
        val marked = store.append("u1", chat, "b", "小笔", "标记的共同记忆")
        store.remember("u1", chat, marked.id, true)

        val story = store.create("u1", "剧情群", listOf("a", "b"), GroupMode.STORY)
        val storyLine = store.append("u1", story, "a", "甲", "剧情里的秘密")
        store.remember("u1", story, storyLine.id, true)

        val roleplay = store.create("u1", "扮演群", listOf("a", "b"), GroupMode.ROLEPLAY)
        val roleLine = store.append("u1", roleplay, "a", "甲", "扮演里的秘密")
        store.remember("u1", roleplay, roleLine.id, true)

        val memories = store.privateMemories("u1", "a")
        assertTrue(memories.contains("日常群"))
        assertTrue(memories.contains("小笔"))
        assertTrue(memories.contains("标记的共同记忆"))
        assertFalse(memories.contains("没有标记的话"))
        assertFalse(memories.contains("剧情里的秘密"))
        assertFalse(memories.contains("扮演里的秘密"))
        assertFalse(memories.contains("剧情群"))

        // Unmarking removes it from private memory while keeping group context.
        store.remember("u1", chat, marked.id, false)
        assertEquals("", store.privateMemories("u1", "a"))
        assertTrue(store.context("u1", chat, "a").lines.any { it.id == marked.id })

        // Deleting the group revokes every shared memory it held.
        store.remember("u1", chat, marked.id, true)
        assertTrue(store.privateMemories("u1", "a").isNotEmpty())
        store.delete("u1", chat)
        assertEquals("", store.privateMemories("u1", "a"))
        assertTrue(store.context("u1", chat, "a").lines.isEmpty())
        assertTrue(store.lines("u1", chat, 20).first().isEmpty())
        assertEquals(listOf(story, roleplay).toSet(), store.rooms("u1").first().map { it.id }.toSet())
    }

    @Test
    fun `private memories are length bounded and private chat never leaks into groups`() = runTest {
        val chat = store.create("u1", "很长很长的群", listOf("a", "b"), GroupMode.CHAT)
        database.messageDao().insertMessage(
            MessageEntity("private-1", "u1", "a", "user", "普通私聊内容", 1L)
        )
        repeat(20) { index ->
            val line = store.append(
                "u1", chat, if (index % 2 == 0) "a" else null,
                if (index % 2 == 0) "甲" else "我",
                "私有记忆${index + 1}-" + "内容".repeat(40)
            )
            store.remember("u1", chat, line.id, true)
        }

        val memories = store.privateMemories("u1", "a")
        assertTrue(memories.isNotEmpty())
        assertTrue(memories.length <= GroupRules.PRIVATE_MEMORY_MAX_CHARS)
        assertTrue(memories.contains("很长很长的群"))
        assertTrue(memories.contains("甲"))
        assertTrue(memories.contains("我"))
        assertFalse(memories.contains("普通私聊内容"))
        // Newest whole entries fit first; older ones are dropped instead of cutting a line mid-way.
        val lines = memories.lines()
        val indices = lines.map { it.substringAfter("私有记忆").substringBefore('-').toInt() }
        assertTrue(indices.size in 2..19)
        assertEquals((21 - indices.size..20).toList(), indices)
        val first = lines.first()
        val preceding = first.replace("私有记忆${indices.first()}-", "私有记忆${indices.first() - 1}-")
        assertTrue(memories.length + 1 + preceding.length > GroupRules.PRIVATE_MEMORY_MAX_CHARS)
        assertTrue(lines.all { it.matches(Regex("\\[\\d{4}-\\d{2}-\\d{2}] 群聊「很长很长的群」· .+")) })
        assertTrue(memories.lines().all { it.contains("：") })
        assertTrue(memories.lines().all { it.endsWith("内容") })

        // Group lines are also kept out of private chat storage.
        store.append("u1", chat, null, "我", "群里才说的话")
        val privateMessages = database.messageDao().getAllMessagesOnce("u1", "a")
        assertEquals(listOf("普通私聊内容"), privateMessages.map { it.content })
        assertFalse(store.context("u1", chat, "a").lines.any { it.text == "普通私聊内容" })
        assertFalse(store.privateMemories("u1", "a").contains("群里才说的话"))
    }

    @Test
    fun `deleting a character removes membership and authored lines from groups`() = runTest {
        database.customCharacterDao().insert(
            CustomCharacterMapper.toEntity(
                CustomCharacter(
                    id = "a",
                    userId = "u1",
                    name = "甲",
                    avatar = null,
                    description = "",
                    personality = PersonalityTraits.default(),
                    backstory = "",
                    greetingMessage = "",
                    exampleDialogues = emptyList(),
                    voiceConfig = null,
                    behaviorRules = null
                )
            )
        )
        val roomId = store.create("u1", "群", listOf("a", "b"), GroupMode.CHAT)
        val byA = store.append("u1", roomId, "a", "甲", "甲说的话")
        val byB = store.append("u1", roomId, "b", "乙", "乙说的话")
        val byUser = store.append("u1", roomId, null, "我", "用户说的话")
        store.remember("u1", roomId, byA.id, true)
        store.remember("u1", roomId, byB.id, true)
        store.remember("u1", roomId, byUser.id, true)

        val deleted = RoomCharacterDeletionTransaction(database).deleteAtomically(
            userId = "u1",
            characterId = "a",
            capsuleFactory = {
                CharacterMemoryCapsuleEntity(
                    id = "capsule", userId = "u1", sourceCharacterId = "a", schemaVersion = 2,
                    revivalTokenHash = "hash", encryptedRevivalToken = "token",
                    encryptedPayload = "payload", createdAt = 1L, deletedAt = 1L
                )
            },
            cleanupTask = CharacterCleanupTaskEntity(
                id = "cleanup", userId = "u1", characterId = "a", createdAt = 1L, updatedAt = 1L
            )
        )

        assertTrue(deleted)
        val room = store.rooms("u1").first().single()
        assertEquals(listOf("b"), room.memberIds)
        assertEquals(listOf(byB.id, byUser.id), store.lines("u1", roomId, 20).first().map { it.id })
        assertTrue(store.context("u1", roomId, "a").lines.isEmpty())
        assertEquals("", store.privateMemories("u1", "a"))
        val remaining = store.privateMemories("u1", "b")
        assertTrue(remaining.contains("乙说的话"))
        assertTrue(remaining.contains("用户说的话"))
        assertFalse(remaining.contains("甲说的话"))
    }

    private suspend fun assertRejected(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("expected IllegalArgumentException but was $error", error is IllegalArgumentException)
    }
}
