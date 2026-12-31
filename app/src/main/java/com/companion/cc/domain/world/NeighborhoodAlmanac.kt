package com.companion.cc.domain.world

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.DateTimeException
import java.time.Duration

/** Looks up a published notice, not a person's whereabouts or a past conversation. */
internal object NeighborhoodAlmanac {
    /** A busy speaker can answer a public question without abandoning a real activity. */
    fun whileBusy(now: LocalDateTime, question: String): String? {
        if (VenueRecollection.subject(question) != null) return null
        val answer = NeighborhoodRoutes.lookup(question, now) ?: lookup(now, question) ?: return null
        return "$answer\n仅回答所问信息，当前活动仍按原记录；查路线不等于本人已经动身。"
    }

    private val offsets = mapOf("前天" to -2L, "昨天" to -1L, "昨日" to -1L, "今天" to 0L, "今日" to 0L, "明天" to 1L, "明日" to 1L, "后天" to 2L)
    private val weekday = Regex("(上|这|本|下)(?:周|星期)([一二三四五六日天])")
    private val isoDay = Regex("(?<![0-9])([0-9]{4}-[0-9]{2}-[0-9]{2})(?![0-9])")
    private val unsupported = Regex("大[前后]天|[上下]{2}(?:周|星期)|周末|星期几|[0-9]+月[0-9]+[日号]")

    /** A bounded local almanac. Never silently select one endpoint of a range or a vague weekend. */
    private fun requestedDay(today: LocalDate, question: String): LocalDate? {
        if (unsupported.containsMatchIn(question)) return null
        if (Regex("(?:周|星期)[一二三四五六日天]").containsMatchIn(weekday.replace(question, ""))) return null
        val days = mutableSetOf<LocalDate>()
        for ((word, delta) in offsets) if (word in question) days += today.plusDays(delta)
        for (match in weekday.findAll(question)) {
            val week = when (match.groupValues[1]) { "下" -> 7; "上" -> -7; else -> 0 }
            val index = "一二三四五六日".indexOf(match.groupValues[2].replace('天', '日')) + 1
            days += today.plusDays((week + index - today.dayOfWeek.value).toLong())
        }
        for (match in isoDay.findAll(question)) {
            val date = try { LocalDate.parse(match.value) } catch (_: DateTimeException) { return null }
            days += date
        }
        return days.singleOrNull()?.takeIf { it.toEpochDay() - today.toEpochDay() in -14L..14L }
    }
    private val venueName = Neighborhood.venues.joinToString("|") { Regex.escape(it) }
    private val dayToken = "(?:${offsets.keys.joinToString("|")}|${weekday.pattern}|${isoDay.pattern})"
    private val dayPhrase = "$dayToken(?:[（(]$dayToken[）)])?"
    private val place = "(?:(?:栖桥)?街区(?:里)?|$venueName)"
    private val datedQuery = Regex("(?:请问[，, ]*|你知道|能告诉我)?(?:$dayPhrase(?:的)?$place|$place(?:在)?$dayPhrase)(?:的)?(?:有什么活动|有哪些活动|有活动吗|有(什么|哪些)安排|活动是什么|活动(?:时间|安排|日程|几点开始|几点结束)|(?:日程|公告|活动安排)(?:是什么|怎么安排)?|(?:几点|什么时候)(?:开放|开门|关门)|(?:开放|营业)时间)(?:吗|呢|啊)?[?？。]?")
    private val adjacentEvent = Regex("(?:请问[，, ]*)?($venueName)(?:的)?(上次|上期|上一场|上场|下次|下期|下一场)(?:的)?(?:活动)?(?:是什么|是什么时候|什么时候开始|几点开始|在哪天|是哪天|是几号|是什么主题|什么主题|怎么安排)(?:呢|啊)?[？?。]?")
    // Only an unqualified direct venue question defaults to this civil date. A failed date
    // parse (e.g. 下个月、周末、某个周五) must not silently become today's listing.
    private val venueToday = Regex("(?:请问[，, ]*)?(?:现在)?(?:" + Neighborhood.venues.joinToString("|") { Regex.escape(it) } +
        ")(?:现在)?(?:有什么活动|有哪些活动|有活动吗|的活动安排是什么|几点开门|几点关门|几点开放|什么时候开放)(?:呢|啊)?[？?。]?")
    private val streetToday = Regex("(?:请问[，, ]*)?(?:现在)?(?:栖桥)?街区(?:里)?(?:现在)?(?:有什么活动|有哪些活动|有活动吗|的日程是什么|的活动安排是什么)(?:呢|啊)?[？?。]?")
    private val countdown = Regex("(?:请问[，, ]*)?(?:今天|现在)?$place(?:今天|现在)?(?:的)?(?:这场)?活动(?:还要多久(?:才)?(?:开始|结束)|还有多久(?:才)?(?:开始|结束)|还剩多少时间|还剩多久)(?:呢|啊)?[？?。]?")

    private fun remaining(from: LocalDateTime, to: LocalDateTime): String {
        val span = Duration.between(from, to)
        val mins = span.toMinutes()
        return when {
            mins == 0L -> "不到1分钟"
            span == Duration.ofMinutes(mins) -> "${mins}分钟"
            else -> "约${mins + 1}分钟"
        }
    }
    // A specified weekend is a pair of civil dates, never just the next board on display.
    private val weekend = Regex("(?:请问[，, ]*)?(?:(这个|这|本|上个|上|下个|下)周末(?:的)?(?:栖桥)?街区|(?:栖桥)?街区(?:在)?(这个|这|本|上个|上|下个|下)周末)(?:里)?(?:有什么活动|有哪些活动|的活动安排是什么|怎么安排)(?:呢|啊)?[？?。]?")

    fun lookup(now: LocalDateTime, question: String): String? {
        // A single short, explicitly calendar-related question. Never query based on a private name,
        // forward a quoted conversation, or guess which date in a multi-day comparison was meant.
        if (question.length !in 3..240) return null
        weekend.matchEntire(question.trim())?.let { match ->
            val week = match.groupValues.drop(1).first { it.isNotEmpty() }.first()
            val offset = when (week) { '上' -> -7; '下' -> 7; else -> 0 }
            val saturday = now.toLocalDate().plusDays((offset + 6 - now.dayOfWeek.value).toLong())
            fun listing(day: LocalDate) = Neighborhood.at(day.atTime(12, 0)).schedule
            return "【街区周末日程】周六：${listing(saturday)}；周日：${listing(saturday.plusDays(1))}。两项都是公告安排，不是任何人的约定或出席记录。"
        }
        adjacentEvent.matchEntire(question.trim())?.let { match ->
            val upcoming = match.groupValues[2].startsWith("下")
            val listing = Neighborhood.neighboringListing(now, match.groupValues[1], upcoming) ?: return null
            val label = if (upcoming) "下一场尚未开始的活动" else "最近一个已结束的活动时段"
            return "【场所日程查询】$label：${listing.schedule}。这是公告安排，不是任何人的出席记录。"
        }
        // A first, complete public question can have a trailing comment. Don't use that
        // comment to infer a date or a second person's plans. Reported speech is not a query.
        val direct = question.trim()
        val stop = direct.indexOfFirst { it == '？' || it == '?' }
        val clause = if (stop < 0) direct else direct.substring(0, stop + 1)
        if (stop >= 0 && direct.drop(stop + 1).any { it == '?' || it == '？' }) return null
        val venues = Neighborhood.venues.filter { it in clause }
        val today = now.toLocalDate()
        val date = when {
            datedQuery.matches(clause) -> requestedDay(today, clause) ?: return null
            venueToday.matches(clause) || streetToday.matches(clause) || countdown.matches(clause) -> today
            else -> return null
        }
        // Always read the notice at a stated reference time: asking at night shouldn't erase the
        // daytime opening hours, and a preview for tomorrow is not evidence the activity occurred.
        val notice = Neighborhood.at(date.atTime(12, 0))
        val venue = venues.singleOrNull()
        if (venue != null && venue != notice.venue) {
            return "【场所日程查询】$date 的街区公告没有列出${venue}的活动。不能据此判断那里是否开门，也不是出席记录。"
        }
        if (countdown.matches(clause)) {
            val start = Neighborhood.at(today.atStartOfDay()).nextChange
            val end = Neighborhood.at(start).nextChange
            val status = when {
                now < start -> "尚未开始，距开始${remaining(now, start)}；按公告距结束${remaining(now, end)}"
                now < end -> "已到开始时间，距结束${remaining(now, end)}"
                else -> "今天的活动时段已结束"
            }
            return "【活动时间】$status。${notice.schedule}。仅指公告时段，不代表任何人已到场。"
        }
        val kind = when {
            date > today -> "预定日程，尚未发生"
            date < today -> "当日公告，不是出席记录"
            else -> {
                val current = Neighborhood.at(now)
                when {
                    current.schedule != notice.schedule || current.phase == Neighborhood.Phase.CLOSED -> "今天的活动时段已结束，不是出席记录"
                    current.phase == Neighborhood.Phase.PREVIEW -> "今天的活动尚未开始"
                    else -> "现在是公告列出的活动时段"
                }
            }
        }
        return if (venue != null) "【场所日程查询】$kind：${notice.schedule}。这是活动时段，不是场馆营业时间，也不是出席记录。"
        else "【街区日程查询】$kind：${notice.schedule}。日程不能证明任何人到过现场。"
    }
}
