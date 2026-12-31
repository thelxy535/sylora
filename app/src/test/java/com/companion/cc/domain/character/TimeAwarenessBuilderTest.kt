package com.companion.cc.domain.character

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import com.companion.cc.domain.commitment.CommitmentRepository.CommitmentView

class TimeAwarenessBuilderTest {
    @Test fun `holiday follows local calendar without a previous conversation`() {
        val now = msOf(2026, 12, 25, 0, 1)
        assertTrue(TimeAwarenessBuilder.build(now, null, null, null).contains("圣诞节"))
        assertFalse(TimeAwarenessBuilder.build(now - 120_000, null, null, null).contains("圣诞节"))
    }

    private fun msOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun `block contains current time weekday and chat gap`() {
        val now = msOf(2026, 9, 5, 21, 30) // 周六
        val block = TimeAwarenessBuilder.build(now, lastChatAtMs = now - 2 * 3_600_000L, commitment = null, commitmentDueAtMs = null)
        assertTrue(block.contains("9月5日 周六 21:30"))
        assertTrue(block.contains("2 小时"))
    }

    @Test
    fun `gap humanizes minutes hours days`() {
        assertEquals("不到一分钟", TimeAwarenessBuilder.humanizeGap(30_000L))
        assertEquals("5 分钟", TimeAwarenessBuilder.humanizeGap(5 * 60_000L))
        assertEquals("3 小时", TimeAwarenessBuilder.humanizeGap(3 * 3_600_000L))
        assertEquals("2 天", TimeAwarenessBuilder.humanizeGap(2 * 86_400_000L))
    }

    @Test
    fun `short gap marks the same conversation scene`() {
        val now = msOf(2026, 9, 5, 21, 30)
        val block = TimeAwarenessBuilder.build(
            nowMs = now,
            lastChatAtMs = now - 5 * 60_000L,
            commitment = null,
            commitmentDueAtMs = null
        )

        assertTrue(block.contains("仍是同一段聊天"))
    }

    @Test
    fun `local calendar and old scene cutoff follow the injected clock`() {
        val now = Instant.parse("2026-12-24T16:01:00Z").toEpochMilli()
        fun block(age: Long) = TimeAwarenessBuilder.build(now, now - age, "出门", now + 3600000,
            ZoneId.of("Asia/Shanghai"))
        assertTrue("仍是同一段聊天" in block(RecentActivity.WINDOW_MS - 1))
        val later = block(RecentActivity.WINDOW_MS)
        assertTrue("旧动作" in later && "仍是同一段聊天" !in later)
        assertTrue("圣诞节" in later && "00:01:00" in later && "提醒安排在12月25日" in later)
        assertFalse("圣诞节" in TimeAwarenessBuilder.build(now, null, null, null, ZoneId.of("UTC")))
    }

    @Test
    fun `follow up date is not the date agreed by the characters`() {
        val now = msOf(2026, 9, 5, 12, 0)
        val block = TimeAwarenessBuilder.build(
            nowMs = now,
            lastChatAtMs = now - 60_000L,
            commitment = "提醒用户早点睡",
            commitmentDueAtMs = now + 86_400_000L
        )
        assertTrue(block.contains("提醒用户早点睡"))
        assertTrue(block.contains("提醒安排在9月6日"))
        assertFalse("约定在9月6日" in block || "未完成的约定" in block)
    }

    @Test fun `a follow up requires the current confirmation and is not repeated after delivery`() {
        val valid = CommitmentView("b", "u", "c", "周末看展", 140, "ACTIVE", 90)
        val recalled = mapOf(valid.promise to 80L)
        val invalid = listOf(valid.copy(createdAt = 79), valid.copy(status = "REMINDED"),
            valid.copy(status = "FULFILLED"), valid.copy(createdAt = 101), valid.copy(dueAt = 100),
            valid.copy(promise = "另一件事"))
        assertEquals(null, TimeAwarenessBuilder.nextFollowUp(invalid, recalled, 100))
        assertEquals(valid, TimeAwarenessBuilder.nextFollowUp(invalid + valid.copy(dueAt = 160) + valid, recalled, 100))
    }

    @Test
    fun `first turn and a future timestamp supply the clock but not an imaginary gap`() {
        val now = msOf(2026, 9, 5, 12, 0)
        val first = TimeAwarenessBuilder.build(now, null, null, null)
        assertTrue(first.contains("12:00:00"))
        assertFalse(first.contains("上次"))
        assertEquals(first, TimeAwarenessBuilder.build(now, now + 1, null, null))
        assertTrue(TimeAwarenessBuilder.build(now, now - 59_999, null, null).contains("不到一分钟（59 秒）"))
        assertTrue(TimeAwarenessBuilder.build(now, now - 60_000, null, null).contains("1 分钟"))
    }

    @Test fun `a future return is not a completed trip and protected streams release only validated replies`() = runTest {
        val at = msOf(2026, 9, 5, 23, 59)
        val plan = requireNotNull(RecentActivity.fromReply("我要去吃个饭了。", at))
        for (reply in listOf("吃完饭再聊。", "我回去了再给你发消息。", "吃完了吗？", "我还没回去。")) {
            assertEquals(null, RecentActivity.fromReply(reply, at))
            assertEquals(listOf(reply), RecentActivity.checkedReply(plan, at + 59_999, flowOf(reply)).toList())
        }
        assertEquals(listOf("吃完了"), RecentActivity.checkedReply(plan, at + 60_000, flowOf("吃完", "了")).toList())
        assertEquals(listOf("你好"), RecentActivity.checkedReply(plan, at + 20, flowOf("你", "好")).toList())
        assertTrue("在路上" in requireNotNull(RecentActivity.fromReply("快到食堂了", at)).guidance(at))
        assertTrue("正在吃饭" in requireNotNull(RecentActivity.fromReply("我才到食堂", at)).guidance(at))
        assertTrue("看书" in requireNotNull(RecentActivity.fromReply("我准备看书然后去吃饭", at)).guidance(at))
    }

    @Test fun `bounded progress uses complete evidence not words spliced across windows`() {
        val neutral = "灯罩是灰色。".repeat(210)
        val at = 1_000L
        fun hint(text: String) = RecentActivity.fromReply(text, at)?.guidance(at).orEmpty()
        assertEquals("", hint("灰".repeat(596) + "我准备去" + neutral + "吃饭。" + "白".repeat(597)))
        assertEquals("", hint(neutral + "我在排队等餐。" + neutral)) // Intentionally outside both windows.
        for ((open, close) in listOf("“" to "”", "「" to "」", "『" to "』", "\"" to "\"")) {
            assertEquals("", hint(neutral + open + "书签是蓝色。我正在排队等餐。" + close))
            assertEquals("", hint("她读到：$open" + "我正在排队等餐。".repeat(90) + close))
            assertEquals("", hint(neutral + open + "我正在排队等餐。".repeat(90) + close))
        }
        assertEquals("", hint(neutral + "她说：“[动作: 我正在排队取快递]”"))
        assertEquals("", hint("纸".repeat(590) + "。我正在排队等餐的话，以后再聊。" + neutral))
        assertEquals("", hint("纸".repeat(592) + "。我正在排队等餐吗？" + neutral))
        assertTrue("正在排队等餐" in hint("[动作: 我还在排队等餐]" + "白".repeat(2500)))
        val itinerary = hint("我准备去吃饭。" + neutral + "然后去拍照。")
        assertTrue("准备吃饭" in itinerary && "拍照" !in itinerary)
        assertEquals("", hint(neutral + "明天才去排队等餐。"))
        assertEquals("", hint(neutral + "[场景: 活动=正在排队等餐"))
        assertTrue("正在排队等餐" in hint("灰".repeat(2000) + "[动作: 我还在排队等餐]"))
        val spoken = hint("我还在排队等餐。" + neutral + "[动作: 我正在看书]")
        assertTrue("正在排队等餐" in spoken && "正在看书" !in spoken)
    }

    @Test fun `compound plans keep companions and photography without exposing source text`() {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我和小麦准备去公园拍照然后回宿舍修图。", at))
        val hint = plan.guidance(at + 20_000)
        assertTrue("回家" in hint && "拍照" in hint)
        assertTrue("同行者" in hint)
        assertFalse(listOf("小麦", "公园", "宿舍", "修图").any(hint::contains))
        assertEquals(null, RecentActivity.fromReply("也许和另一个人去拍照", at))
        assertFalse(RecentActivity.fromReply("不去拍照", at)?.guidance(at).orEmpty().contains("拍照"))
    }

    @Test fun `checked replies reject elapsed-time and companion jumps without suppressing ordinary replies`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我们准备一起去拍照", at))
        for (reply in listOf("拍完已经过去几个小时了。", "我回宿舍修图了。", "我们换成小雨陪我。", "拍完了。")) {
            assertTrue(reply, runCatching {
                RecentActivity.checkedReply(plan, at + 20_000, flowOf(reply)).toList()
            }.exceptionOrNull() is ActivityConflict)
        }
        assertEquals(listOf("还在路上，刚走到公园。"), RecentActivity.checkedReply(
            plan, at + 20_000, flowOf("还在路上，刚走到公园。")
        ).toList())
        assertEquals(listOf("拍完以后，我再发给你。"), RecentActivity.checkedReply(
            plan, at + 20_000, flowOf("拍完以后，我再发给你。")
        ).toList())
    }

    @Test fun `plans do not auto complete and a question or another person is not an activity`() = runTest {
        val at = msOf(2026, 9, 5, 11, 59)
        val completed = requireNotNull(RecentActivity.fromReply("我已经拍完，晚点回宿舍", at)).guidance(at)
        assertTrue("已结束拍照" in completed && "回家" !in completed)
        val progressing = requireNotNull(RecentActivity.fromReply("我和小暖还在去公园拍照的路上", at)).guidance(at + 10_000)
        assertTrue("在路上" in progressing && "拍照" in progressing && "同行者" in progressing)
        val plan = requireNotNull(RecentActivity.fromReply("我俩准备去食堂吃饭。", at))
        assertTrue("准备吃饭" in plan.guidance(at + 59_999))
        assertTrue("准备吃饭" in plan.guidance(at + 4 * 60_000))
        assertTrue(plan.guidance(at + RecentActivity.WINDOW_MS).isEmpty())
        assertTrue(plan.guidance(at - 1).isEmpty())
        for (text in listOf("准备去吃饭？", "你准备去吃饭吗？", "他正在上课", "我明天准备去食堂", "我不想去吃饭")) {
            assertEquals(null, RecentActivity.fromReply(text, at))
        }
        assertTrue("在路上" in requireNotNull(RecentActivity.fromReply("我在去食堂的路上", at)).guidance(at))
        assertTrue("已结束吃饭" in requireNotNull(RecentActivity.fromReply("我吃完了。", at)).guidance(at))
        assertTrue("正在拍照" in requireNotNull(RecentActivity.fromReply("我正在拍照片。", at)).guidance(at))
        assertTrue("看书" in requireNotNull(RecentActivity.fromReply("我准备看书然后去吃饭", at)).guidance(at))
        assertTrue("正在看书" in requireNotNull(RecentActivity.fromReply("[场景: 活动=正在看书]", at)).guidance(at))
        val privateReply = "[动作: 拍完了，回宿舍修图]\n[场景: 地点=宿舍; 活动=修图]"
        assertTrue(runCatching { RecentActivity.checkedReply(plan, at + 20_000, flowOf(privateReply)).toList() }
            .exceptionOrNull() is ActivityConflict)
        assertEquals(listOf("我还在路上，接着和她拍照。"), RecentActivity.checkedReply(
            plan, at + 20_000, flowOf("我还在路上，接着和她拍照。")
        ).toList())
    }

    @Test fun `future appointment and elapsed hours differ on both sides of one minute`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我和小麦准备去吃饭，顺路拍银杏。", at))
        for (delay in listOf(59_999L, 60_000L, 60_001L)) {
            for (reply in listOf("我们已经约好两个小时后再回来。", "昨天我们拍了四五个小时。", "刚拿到饭，晚点回宿舍修图。")) {
                assertEquals("$delay: $reply", listOf(reply), RecentActivity.checkedReply(plan, at + delay, flowOf(reply)).toList())
            }
            for (reply in listOf("已经过去四五个小时了。", "一转眼四五小时都过去了。")) {
                val seen = mutableListOf<String>()
                assertTrue("$delay: $reply", runCatching {
                    RecentActivity.checkedReply(plan, at + delay, flowOf("嗯，", reply)).toList(seen)
                }.exceptionOrNull() is ActivityConflict)
                assertTrue(seen.isEmpty())
            }
        }
        assertEquals(listOf("好", "呀"), RecentActivity.checkedReply(plan, at + RecentActivity.WINDOW_MS, flowOf("好", "呀")).toList())
    }

    @Test fun `only the explicit start of this trip bounds elapsed minutes`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        fun event(text: String, age: Int = 0) = requireNotNull(RecentActivity.fromReply(text, at + age * 1000L))
        val trip = event("我和小麦刚出发去食堂吃饭。")
        val confirmed = trip.advance(event("我拍了一张路边的银杏。", 10)).advance(event("我还在排队等餐。", 30))
        val claim = "从出发到现在已经过去二十分钟了。"
        suspend fun check(activity: RecentActivity, seconds: Int, text: String, reject: Boolean) {
            val seen = mutableListOf<String>()
            val result = runCatching {
                RecentActivity.checkedReply(activity, at + seconds * 1000L, flowOf("嗯，", text)).toList(seen)
            }
            if (reject) {
                assertTrue(text, result.exceptionOrNull() is ActivityConflict)
                assertTrue(seen.isEmpty())
            } else {
                result.getOrThrow()
                assertEquals(listOf("嗯，$text"), seen)
            }
        }
        check(confirmed, 40, claim, true)
        check(confirmed, 40, "从刚才出发到现在已经过了五个小时。", true)
        check(confirmed, 40, "距离我出发已经十分钟了。", true)
        check(confirmed, 40, "从这次出发到现在已经过了 12 分钟。", true)
        check(confirmed, 40, "从出发到现在已经过了两分钟。", false)
        check(confirmed, 40, "从上次出发到现在已经过了20分钟。", false)
        check(confirmed, 40, "我们约好出发20分钟后见。", false)
        check(confirmed, 40, "我上午写报告花了五个小时。", false)
        check(confirmed, 40, "她说从出发到现在过了二十分钟。", false)
        check(confirmed, 1190, claim, false)
        check(event("我准备去拍照。"), 300, "拍完已经过去几个小时了。", true)
        check(event("我准备去吃饭。"), 300, "拍完已经过去几个小时了。", false)
        check(event("我在排队。"), 40, "我已经走了两个小时了。", false)
        check(trip.advance(event("我正在排队取快递。", 20)), 40, claim, false)
        check(trip.advance(event("我说错了，其实还没出门。", 20)), 40, claim, false)
        check(event("我准备出发去食堂。"), 40, claim, false)
        check(event("我在去食堂的路上。"), 40, claim, false)
        check(event("我刚出发了。"), 40, "我到食堂了。", false)
    }

    @Test fun `a roadside snapshot is incidental unless the meal was canceled`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val departure = "我和小麦准备去吃饭。"
        val photo = "我拍了一张路边的银杏。"
        val plan = requireNotNull(RecentActivity.fromReply(departure, at))
        val taken = requireNotNull(RecentActivity.fromReply(photo, at + 15_000))
        assertEquals(listOf(photo), RecentActivity.checkedReply(plan, taken.updatedAt, flowOf(photo)).toList())
        for (progress in listOf(plan.advance(taken), requireNotNull(RecentActivity.fromReply(departure + photo, at)))) {
            val hint = progress.guidance(at + 25_000)
            assertEquals(at, progress.at)
            assertTrue(hint, "25 秒前" in hint && "吃饭" in hint && "同行者" in hint && "已经拍过照片" in hint)
            assertFalse(hint, listOf("小麦", "银杏", "路边").any(hint::contains))
        }
        val cancel = requireNotNull(RecentActivity.fromReply("我不吃饭了。", at + 8_000))
        val changed = plan.advance(cancel).advance(taken)
        assertEquals(taken.at, changed.at)
        assertTrue("拍过照片" in changed.guidance(at + 25_000) && "同行者" !in changed.guidance(at + 25_000))
        assertEquals(listOf("我去", "散步。"), RecentActivity.checkedReply(changed, at + 25_000, flowOf("我去", "散步。")).toList())
        val newPlan = requireNotNull(RecentActivity.fromReply("我准备看书。", at + 10_000))
        assertEquals(newPlan.at, plan.advance(newPlan).at)
    }

    @Test fun `public progress has a floor but old forwarded and indoor photos do not prove departure`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我和小麦准备去吃饭。", at))
        fun update(text: String) = RecentActivity.fromReply(text, at + 9_000)?.let(plan::advance) ?: plan
        for (prior in listOf(plan, update("我昨天拍了一张路边的银杏。"), update("我转发了一张路边的银杏。"),
            update("我在窗边拍了一张路边的银杏。"), update("我拍了一张窗外路边的银杏。"))) {
            assertFalse("你已经在途中" in prior.guidance(at + 10_000))
            for (bad in listOf("我还没出门。", "我刚准备去吃饭。", "我已经拿到饭了。")) {
                assertTrue(bad, runCatching { RecentActivity.checkedReply(prior, at + 10_000, flowOf(bad), publicTurn = true).toList() }.exceptionOrNull() is ActivityConflict)
            }
            for (ok in listOf("想吃面还是米饭？", "我在排队呢。", "我得看看今天有什么菜。", "计划有变，不吃饭了。")) {
                assertEquals(ok, listOf(ok), RecentActivity.checkedReply(prior, at + 10_000, flowOf(ok), publicTurn = true).toList())
            }
        }
        val seenOutside = update("我拍了一张路边的银杏。")
        assertTrue("你已经在途中" in seenOutside.guidance(at + 10_000))
        val correction = "我刚才说错了，其实还没出门。"
        assertEquals(listOf(correction), RecentActivity.checkedReply(seenOutside, at + 12_000, flowOf(correction), publicTurn = true).toList())
        val corrected = seenOutside.advance(requireNotNull(RecentActivity.fromReply(correction, at + 12_000))).guidance(at + 13_000)
        assertTrue("吃饭" in corrected && "同行者" in corrected && "你已经在途中" !in corrected)
    }

    @Test fun `a whole round trip cannot become plausible one millisecond after a minute`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我们准备出门去食堂吃饭。", at))
        for (delay in listOf(59_999L, 60_000L, 60_001L, 90_000L)) {
            for (bad in listOf("吃完饭回宿舍修图了。", "饭吃完了，我回到宿舍，正在修图。")) {
                val seen = mutableListOf<String>()
                assertTrue("$delay $bad", runCatching { RecentActivity.checkedReply(plan, at + delay, flowOf("嗯。", bad)).toList(seen) }.exceptionOrNull() is ActivityConflict)
                assertTrue(seen.isEmpty())
            }
            for (ok in listOf("我改变主意了，不吃饭了。", "我顺手拍了一张。", "吃完以后再回宿舍修图。")) {
                assertEquals(listOf(ok), RecentActivity.checkedReply(plan, at + delay, flowOf(ok)).toList())
            }
        }
        val later = "吃完饭，回宿舍修图了。"
        assertEquals(listOf(later), RecentActivity.checkedReply(plan, at + 12 * 60_000, flowOf(later)).toList())
    }

    @Test fun `a late departure and the remaining steps after waiting have separate clocks`() = runTest {
        val now = msOf(2026, 9, 5, 12, 20)
        fun event(text: String, age: Long) = requireNotNull(RecentActivity.fromReply(text, now - age))
        val plan = event("我准备去食堂吃饭。", 1_200_000)
        val leave = "我刚出发去食堂吃饭。"
        val returned = "吃完了，已经回宿舍修图了。"
        suspend fun check(activity: RecentActivity, reply: String, reject: Boolean) {
            val seen = mutableListOf<String>()
            val result = runCatching { RecentActivity.checkedReply(activity, now, flowOf("嗯。", reply)).toList(seen) }
            if (reject) {
                assertTrue(reply, result.exceptionOrNull() is ActivityConflict)
                assertTrue(seen.isEmpty())
            } else {
                result.getOrThrow()
                assertEquals(listOf("嗯。$reply"), seen)
            }
        }
        for (age in listOf(59_999L, 60_000L, 60_001L)) {
            val late = plan.advance(event(leave, age))
            assertEquals(plan.at, late.at)
            assertEquals(age < 60_000, "还不到一分钟" in late.guidance(now))
            check(late, "我吃完了。", age < 60_000)
            check(late, returned, true)
        }
        val trip = event(leave, 1_200_000)
        val photo = event("我拍了一张路边的银杏。", 10_000)
        for (age in listOf(40_000L, 300_000L)) {
            val queue = trip.advance(event("我还在排队等餐。", age)).advance(photo)
            assertTrue("${age / 1000} 秒前最后确认正在排队等餐" in queue.guidance(now))
            check(queue, returned, age == 40_000L)
            check(queue, "我刚拿到饭。", false)
            check(queue, "从出发到现在已经过了20分钟。", false)
        }
        val onSite = trip.advance(event("我还在食堂排队等餐。", 40_000))
        check(onSite, "这次到食堂后，我已经在这里排队等餐二十二分钟了。", false)
        check(onSite, "这次到食堂后，我已经在这里排队等餐23分钟了。", true)
        check(onSite, "这次到食堂后我已经等了10分钟了。", false)
        check(onSite, "这次到食堂后我在线上已经等号两个小时了。", false)
        check(onSite, "她说这次到食堂后我已经在这里排队等餐两个小时了。", false)
        check(onSite, "这次到食堂后我已经在这里排队等餐两个小时了吗？", false)
        check(onSite, "[动作: 这次到食堂后我已经在这里排队等餐两个小时了]", true)
        check(onSite, "[场景: 活动=这次到食堂后我已经在这里排队等餐两个小时了]", true)
        check(trip.advance(event("我在排队。", 40_000)), returned, false)
        check(trip.advance(photo), returned, false)
    }

    @Test fun `meal progress preserves the remaining trip bound only for that meal`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        fun event(text: String, seconds: Long) = requireNotNull(RecentActivity.fromReply(text, at + seconds * 1000))
        val wait = event("我还在食堂排队等餐。", 0)
        val pickup = wait.advance(event("我刚拿到饭。", 10))
        val ate = pickup.advance(event("我吃完了。", 20))
        val home = "我已经回宿舍修图了。"
        for (activity in listOf(wait, pickup, ate)) {
            val reply = if (activity === ate) home else "我吃完了。$home"
            for (public in listOf(false, true)) {
                val seen = mutableListOf<String>()
                assertTrue(runCatching {
                    RecentActivity.checkedReply(activity, at + 40_000, flowOf("嗯，", reply), public).toList(seen)
                }.exceptionOrNull() is ActivityConflict)
                assertTrue(seen.isEmpty())
                assertEquals(listOf(reply), RecentActivity.checkedReply(activity, at + 300_000, flowOf(reply), public).toList())
            }
        }
        for (other in listOf(pickup.advance(event("计划有变，不吃饭了。", 25)),
            ate.advance(event("我准备看书。", 30)), ate.advance(event("我在排队取快递。", 30)))) {
            assertFalse("还在等餐" in other.guidance(at + 40_000))
            assertEquals(listOf("我刚选了本书。"), RecentActivity.checkedReply(other, at + 40_000, flowOf("我刚选了本书。")).toList())
        }
        val expired = at + RecentActivity.WINDOW_MS
        assertEquals("", ate.guidance(expired))
        assertEquals(listOf("嗯，", home), RecentActivity.checkedReply(ate, expired, flowOf("嗯，", home)).toList())
    }

    @Test fun `a snapshot after dinner preserves the last wait without reviving a finished activity`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        fun event(text: String, age: Long) = requireNotNull(RecentActivity.fromReply(text, at + age * 1000))
        val meal = event("我还在食堂排队等餐。", 0).advance(event("我吃完了。", 20))
        val snapshot = event("我顺手拍了一张路边的银杏。", 30)
        val after = meal.advance(snapshot)
        val now = at + 40_000
        val hint = after.guidance(now)
        assertTrue(hint, "已结束吃饭" in hint && "40 秒前还在等餐" in hint && "20 秒前更新了用餐进度" in hint)
        assertTrue(listOf("正在吃饭", "正在拍照", "原安排并未因此结束", "银杏").none { it in hint })
        val home = "我已经回到宿舍了。"
        val seen = mutableListOf<String>()
        assertTrue(runCatching { RecentActivity.checkedReply(after, now, flowOf("嗯，", home)).toList(seen) }
            .exceptionOrNull() is ActivityConflict)
        assertTrue(seen.isEmpty())
        val reading = after.advance(event("我正在看书。", 35))
        assertTrue("正在看书" in reading.guidance(now) && "等餐" !in reading.guidance(now))
        assertEquals(listOf(home), RecentActivity.checkedReply(reading, now, flowOf(home)).toList())
        assertTrue(event("我已经下课了。", 20).advance(snapshot).incidentalPhoto)
        assertTrue(meal.advance(event("我顺手拍了一张。", 1800)).incidentalPhoto)
        assertEquals("", after.guidance(at + RecentActivity.WINDOW_MS))
    }

    @Test fun `a short outing permits individual photographs and meal progress but not returning to edit`() = runTest {
        val at = msOf(2026, 9, 5, 12, 0)
        val plan = requireNotNull(RecentActivity.fromReply("我们准备去食堂吃饭然后拍银杏。", at))
        val queue = plan.advance(requireNotNull(RecentActivity.fromReply("我在排队。", at + 20_000)))
        val hint = queue.guidance(at + 45_000)
        assertTrue("45 秒前" in hint && "25 秒前最后确认正在排队。未说明排队目的" in hint && "拍照" in hint && "同行者" in hint)
        val withPhoto = queue.advance(requireNotNull(RecentActivity.fromReply("我顺手拍了一张。", at + 40_000)))
        assertTrue("25 秒前最后确认正在排队。未说明排队目的" in withPhoto.guidance(at + 45_000))
        for (reply in listOf("我刚拿到饭。", "顺路拍了两张。", "我换了镜头。", "拍完一张啦。", "还没回宿舍。")) {
            assertEquals(reply, listOf(reply), RecentActivity.checkedReply(queue, at + 45_000, flowOf(reply)).toList())
        }
        for (reply in listOf("吃完了。", "[场景: 房间=卧室; 活动=修图]", "我们改跟另一个人一起去了。")) {
            assertTrue(reply, runCatching { RecentActivity.checkedReply(queue, at + 45_000, flowOf(reply)).toList() }.exceptionOrNull() is ActivityConflict)
        }
    }

    @Test
    fun `past commitments are not included`() {
        val now = msOf(2026, 9, 5, 12, 0)
        val block = TimeAwarenessBuilder.build(
            nowMs = now,
            lastChatAtMs = null,
            commitment = "过期约定",
            commitmentDueAtMs = now - 1000L
        )
        assertFalse(block.contains("过期约定"))
    }
}
