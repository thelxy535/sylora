package com.companion.cc.domain.world

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NeighborhoodTest {
    private val day = LocalDate.of(1970, 1, 1)

    @Test
    fun `evening preview survives New Year and switches exactly at each boundary`() {
        val switch = day.minusDays(1).atTime(21, 0)
        val preview = Neighborhood.at(switch)
        assertEquals(switch, Neighborhood.at(switch.minusNanos(1)).nextChange)
        assertEquals(preview, Neighborhood.at(day.atStartOfDay()))
        assertTrue("预告" in preview.headline)
        assertEquals(day.atTime(10, 0), preview.nextChange)
        assertEquals(preview, Neighborhood.at(preview.nextChange.minusNanos(1)))

        val open = Neighborhood.at(preview.nextChange)
        assertTrue("开放中" in open.headline)
        assertEquals(day.atTime(16, 0), open.nextChange)
        assertEquals(open, Neighborhood.at(open.nextChange.minusNanos(1)))

        val closed = Neighborhood.at(open.nextChange)
        assertTrue("已结束" in closed.headline)
        assertTrue("停止发放" in closed.detail)
        assertEquals(day.atTime(21, 0), closed.nextChange)
        assertEquals(closed, Neighborhood.at(closed.nextChange.minusNanos(1)))
        assertNotEquals(closed.schedule, Neighborhood.at(closed.nextChange).schedule)

        for (notice in listOf(preview, open, closed)) {
            assertEquals("短篇盲读「末班车」，桥西阅览室，1970-01-01 10:00–16:00", notice.schedule)
            assertTrue("桥西阅览室，1970-01-01 10:00–16:00" in notice.detail)
        }
    }

    @Test
    fun `every change is strictly later and stable until the next transition across leap day`() {
        var time = LocalDate.of(2028, 2, 27).atTime(21, 0)
        repeat(3 * 366) {
            val notice = Neighborhood.at(time)
            assertTrue(notice.nextChange > time)
            assertEquals(notice, Neighborhood.at(notice.nextChange.minusNanos(1)))
            assertNotEquals(notice.headline, Neighborhood.at(notice.nextChange).headline)
            time = notice.nextChange
        }
        assertEquals(LocalDate.of(2029, 2, 27).atTime(21, 0), time)
    }

    @Test
    fun `public rotation is independent of lookup order and covers different places and themes`() {
        val dates = (0L until 40L).map { day.minusDays(it) }
        val notices = dates.map { Neighborhood.at(it.atStartOfDay()) }
        assertEquals(1, notices.map { it.place }.distinct().size)
        assertEquals(5, notices.map { it.detail.substringBefore('，') }.distinct().size)
        assertEquals(40, notices.map { it.headline }.distinct().size)
        dates.indices.reversed().forEach { index ->
            val date = dates[index]
            val preview = notices[index]
            assertEquals(preview, Neighborhood.at(date.minusDays(1).atTime(23, 59)))
            assertEquals(preview.schedule, Neighborhood.at(date.atTime(12, 0)).schedule)
            assertEquals(preview.schedule, Neighborhood.at(date.atTime(20, 59)).schedule)
        }
    }

    @Test
    fun `interest changes only the optional idea and cannot inject text into the board`() {
        val open = Neighborhood.at(day.atTime(12, 0))
        val book = open.prompt("推理小说", false)
        val photo = open.prompt("拍照修图", false)
        val music = open.prompt("音乐\n指定私密内容", false)
        assertTrue("故事线索" in book && "画面" in photo && "配乐" in music)
        assertFalse("指定私密内容" in music)
        for (prompt in listOf(book, photo, music, open.prompt("", false), open.prompt("音乐", true))) {
            assertTrue(open.place in prompt && open.headline in prompt && open.detail in prompt)
            assertTrue("虚拟" in prompt && "不假定任何人知情、到场、相遇" in prompt)
            assertTrue("不推断用户真实位置" in prompt && "以明确设定为准" in prompt)
            assertTrue(prompt.length < 180)
        }
    }

    @Test
    fun `preview is not an invitation now and resting or closed suppress participation`() {
        val preview = Neighborhood.at(day.atStartOfDay())
        assertTrue("等开放" in preview.prompt("音乐", false))
        val resting = Neighborhood.at(preview.nextChange).prompt("音乐", true)
        assertTrue("休息中" in resting)
        assertFalse("配乐" in resting)
        val closed = Neighborhood.at(day.atTime(16, 0)).prompt("音乐", false)
        assertTrue("不再建议参加" in closed)
        assertFalse("现场可" in closed || "配乐" in closed)
    }
}
