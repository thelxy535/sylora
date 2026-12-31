package com.companion.cc.domain.world

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeighborhoodAlmanacTest {
    private val now = LocalDateTime.of(2028, 3, 1, 23, 55)

    @Test fun previousAndNextAtOneVenueRespectStartEndAndEveningRollover() {
        val morning = LocalDateTime.of(2028, 12, 31, 0, 0)
        val today = Neighborhood.at(morning)
        val start = today.nextChange
        val end = Neighborhood.at(start).nextChange
        val previous = Neighborhood.at(morning.minusDays(5))
        val following = Neighborhood.at(morning.plusDays(5))
        fun check(t: LocalDateTime, last: NeighborhoodSnapshot, next: NeighborhoodSnapshot) {
            assertTrue(last.schedule in requireNotNull(NeighborhoodAlmanac.lookup(t, "${today.venue}上一场活动是什么主题？")))
            assertTrue(next.schedule in requireNotNull(NeighborhoodAlmanac.lookup(t, "请问，${today.venue}的下一场活动是什么时候？")))
        }
        check(start.minusNanos(1), previous, today)
        check(start, previous, following)
        check(end.minusNanos(1), previous, following)
        check(end, today, following)
        check(morning.withHour(23), today, following)
        for (q in listOf("你上次去${today.venue}是什么时候？", "${today.venue}下一场你去吗？", "去年${today.venue}上期活动是什么？"))
            assertNull(q, NeighborhoodAlmanac.lookup(now, q))
    }

    @Test fun previousDayIsDatedAndComesFromTheSameCalendarAcrossLeapDay() {
        val notice = Neighborhood.at(LocalDateTime.of(2028, 2, 29, 12, 0))
        val answer = requireNotNull(NeighborhoodAlmanac.lookup(now, "昨天街区有什么活动？"))
        assertTrue("2028-02-29" in answer && notice.schedule in answer)
        assertTrue("不是出席记录" in answer)
    }

    @Test fun tomorrowIsOnlyAPlanAndDoesNotEchoUserText() {
        val answer = requireNotNull(NeighborhoodAlmanac.lookup(now, "明天街区有什么活动？小夏也想去"))
        assertTrue("2028-03-02" in answer && "尚未发生" in answer && "小夏" !in answer)
        assertTrue(listOf("现场可", "开放中", "已结束").none { it in answer })
        assertEquals(answer, NeighborhoodAlmanac.lookup(now.withHour(7), "明日街区有什么活动？"))
        assertEquals(answer, NeighborhoodAlmanac.lookup(now, "你知道明天街区几点开放吗？"))
    }

    @Test fun tonightCanAskAboutTodaysBoardEvenAfterTomorrowIsOnDisplay() {
        val answer = requireNotNull(NeighborhoodAlmanac.lookup(now, "今天街区有什么活动？"))
        assertTrue(Neighborhood.at(now.withHour(12)).schedule in answer)
        assertTrue("今天的活动时段已结束" in answer && "2028-03-02" !in answer)
        for (q in listOf("请问，栖桥街区里现在有什么活动？", "街区有活动吗", "现在街区有哪些活动呢？")) {
            assertEquals(q, answer, NeighborhoodAlmanac.lookup(now, q))
        }
        for (q in listOf("上个月街区有什么活动？", "你记得上次街区里有什么活动？", "她说：‘街区有活动吗？’")) {
            assertNull(q, NeighborhoodAlmanac.lookup(now, q))
        }
    }

    @Test fun personalQuestionsAndAmbiguousDatesDoNotOpenTheAlmanac() {
        for (query in listOf("昨天你去哪了？", "明天街区见", "你昨天在街区遇见谁？", "昨天你在街区几点回家的？", "明天你在街区几点开始上班？", "明天几点做手术？", "昨天和明天街区有什么活动？", "今天和明天的街区日程")) {
            assertNull(query, NeighborhoodAlmanac.lookup(now, query))
        }
    }

    @Test fun onlyTheSpeakersOwnPublicQuestionSuppliesTheDateAndVenue() {
        val tomorrow = NeighborhoodAlmanac.lookup(now, "明天街区有什么活动？")
        assertTrue(tomorrow != null)
        assertEquals(tomorrow, NeighborhoodAlmanac.lookup(now, "明天街区有什么活动？昨天我还没看公告"))
        assertEquals(tomorrow, NeighborhoodAlmanac.lookup(now, "请问，栖桥街区明天的活动安排是什么？"))
        for (q in listOf("她问：‘明天街区有什么活动？’", "昨天你在街区的活动几点结束？", "明天街区有什么活动？你会去吗？", "她说昨天街区公告写错了", "明天街区日程是你定的吗？"))
            assertNull(q, NeighborhoodAlmanac.lookup(now, q))
    }

    @Test fun explicitSingleDatesAndWeekdaysOpenTheSameListingAcrossNewYear() {
        val sunday = LocalDateTime.of(2028, 12, 31, 23, 45)
        val tomorrow = NeighborhoodAlmanac.lookup(sunday, "明天街区有什么活动？")
        assertTrue(requireNotNull(tomorrow).contains("2029-01-01"))
        for (day in listOf("下周一", "下星期一", "2029-01-01", "明天（下周一）")) {
            assertEquals(day, tomorrow, NeighborhoodAlmanac.lookup(sunday, "${day}街区有什么活动？"))
        }
        assertTrue(requireNotNull(NeighborhoodAlmanac.lookup(sunday, "上周日街区有什么活动？")).contains("2028-12-24"))
        assertTrue(requireNotNull(NeighborhoodAlmanac.lookup(sunday, "后天街区有什么活动？")).contains("2029-01-02"))
        for (day in listOf("周末", "下下周末", "下下周一", "大后天", "2028-02-30", "2030-01-01", "明天到下周三", "明天和周五", "周五")) {
            assertNull(day, NeighborhoodAlmanac.lookup(sunday, "${day}街区有什么活动？"))
        }
    }

    @Test fun explicitWeekendsKeepBothCivilDatesEvenAfterSundayNightRollover() {
        val sun = LocalDateTime.of(2028, 12, 31, 23, 45)
        for ((query, delta) in listOf("这个周末街区有什么活动？" to -1L, "栖桥街区下周末有哪些活动？" to 6L, "上个周末的街区有什么活动？" to -8L)) {
            val result = requireNotNull(NeighborhoodAlmanac.lookup(sun, query))
            val sat = sun.plusDays(delta).withHour(12)
            assertTrue(Neighborhood.at(sat).schedule in result && Neighborhood.at(sat.plusDays(1)).schedule in result)
            assertTrue("不是任何人的约定或出席记录" in result)
        }
        for (q in listOf("你这个周末在街区见谁了？", "这周末和下周末街区有哪些活动？", "他说：下周末街区有什么活动？")) assertNull(q, NeighborhoodAlmanac.lookup(sun, q))
    }

    @Test fun namedVenueHoursAreEventHoursNotOpeningHoursOrPersonalWhereabouts() {
        val board = Neighborhood.at(now.plusDays(1).withHour(12))
        val other = Neighborhood.venues.first { it != board.venue }
        val listed = requireNotNull(NeighborhoodAlmanac.lookup(now, "明天${board.venue}几点开门？"))
        assertTrue(board.schedule in listed && "不是场馆营业时间" in listed)
        val unlisted = requireNotNull(NeighborhoodAlmanac.lookup(now, "明天${other}有什么活动？"))
        assertTrue(other in unlisted && "没有列出" in unlisted && board.venue !in unlisted)
        assertNull(NeighborhoodAlmanac.lookup(now, "昨天你在${other}见了谁？"))
        assertNull(NeighborhoodAlmanac.lookup(now, "明天${other}和${board.venue}有哪些活动？"))
    }

    @Test fun sameVenueQuestionChangesAtTheOpeningAndClosingInstantsNotAtMidnight() {
        val before = now.toLocalDate().atStartOfDay()
        val preview = Neighborhood.at(before)
        val start = preview.nextChange
        val end = Neighborhood.at(start).nextChange
        val q = "${preview.venue}现在有活动吗？"
        for ((t, expected) in listOf(start.minusNanos(1) to "尚未开始", start to "现在是公告列出的活动时段",
            end.minusNanos(1) to "现在是公告列出的活动时段", end to "今天的活动时段已结束", now to "今天的活动时段已结束")) {
            val result = requireNotNull(NeighborhoodAlmanac.lookup(t, q))
            assertTrue("$t: $result", expected in result && preview.schedule in result && "不是场馆营业时间" in result)
        }
    }

    @Test fun countdownUsesTodaysActualSlotAndNeverGuessesPersonalTime() {
        val today = Neighborhood.at(now.toLocalDate().atStartOfDay())
        val start = today.nextChange
        val end = Neighborhood.at(start).nextChange
        fun answer(t: LocalDateTime) = requireNotNull(NeighborhoodAlmanac.lookup(t, "${today.venue}的这场活动还有多久结束？"))
        assertTrue("距开始不到1分钟" in answer(start.minusNanos(1)))
        assertTrue("已到开始时间" in answer(start))
        assertTrue("距结束2分钟。" in answer(end.minusMinutes(2)))
        assertTrue("距结束约2分钟。" in answer(end.minusSeconds(61)))
        assertTrue("距结束不到1分钟" in answer(end.minusNanos(1)))
        assertTrue("时段已结束" in answer(end) && today.schedule in answer(now))
        val other = Neighborhood.venues.first { it != today.venue }
        assertTrue("没有列出" in requireNotNull(NeighborhoodAlmanac.lookup(start, "${other}活动还剩多久？")))
        assertNull(NeighborhoodAlmanac.lookup(start, "你在${today.venue}的活动还有多久结束？"))
    }

    @Test fun bareVenueQuestionsUseTodaysDateEvenWhenTheBoardShowsTomorrow() {
        val today = Neighborhood.at(now.withHour(12))
        val tomorrow = Neighborhood.at(now)
        val notice = requireNotNull(NeighborhoodAlmanac.lookup(now, "请问，${today.venue}有什么活动？"))
        assertTrue(today.schedule in notice && "时段已结束" in notice)
        val other = requireNotNull(NeighborhoodAlmanac.lookup(now, "${tomorrow.venue}现在有活动吗？"))
        assertTrue("没有列出" in other && tomorrow.schedule !in other)
        for (prefix in listOf("周五", "下个月", "去年", "你记不记得去年"))
            assertNull(NeighborhoodAlmanac.lookup(now, "$prefix${today.venue}有什么活动？"))
    }
}
