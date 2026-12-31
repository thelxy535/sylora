package com.companion.cc.domain.character

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import com.companion.cc.domain.commitment.CommitmentRepository.CommitmentView

/**
 * 时间感注入（V9PM 深度③）。
 *
 * 把"现在几点、距上次聊天多久、有什么未完成的约定"渲染成紧凑的
 * Prompt 区块，让所有回复入口共享同一份时间上下文。首轮也提供本地时间。
 */
object TimeAwarenessBuilder {

    /** A deleted and later recreated memory must not inherit its old reminder. */
    internal fun nextFollowUp(rows: List<CommitmentView>, recalled: Map<String, Long>, now: Long): CommitmentView? =
        rows.asSequence().filter { row ->
            val memoryAt = recalled[row.promise]
            memoryAt != null && row.createdAt in memoryAt..now && row.status == "ACTIVE" && row.dueAt > now
        }.minWithOrNull(compareBy({ it.dueAt }, { it.id }))

    fun build(
        nowMs: Long,
        lastChatAtMs: Long?,
        commitment: String?,
        commitmentDueAtMs: Long?,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val lines = mutableListOf(
            "现在是${now.year}年${now.monthValue}月${now.dayOfMonth}日 ${dayOfWeekCn(now.dayOfWeek)} " +
                String.format("%02d:%02d:%02d", now.hour, now.minute, now.second)
        )
        val holiday = when (now.monthValue * 100 + now.dayOfMonth) {
            101 -> "元旦"
            501 -> "劳动节"
            601 -> "儿童节"
            1001 -> "国庆节"
            1225 -> "圣诞节"
            1231 -> "跨年夜"
            else -> null
        }
        if (holiday != null) lines.add("今天是$holiday。只在话题相关时提起，不假定对方过节，不重复祝福。")
        if (lastChatAtMs != null && lastChatAtMs in 1..nowMs) {
            val gapMs = nowMs - lastChatAtMs
            val seconds = if (gapMs < 60_000) "（${gapMs / 1000} 秒）" else ""
            lines.add("距离你上次发言已过 ${humanizeGap(gapMs)}$seconds")
            if (gapMs < RecentActivity.WINDOW_MS) {
                lines.add("仍是同一段聊天：承接有依据的进度、位置和穿着，不要自行换场。一次动作不代表一直在做，经过时间也不等于已经完成。")
            } else {
                lines.add("隔了一段时间：记得谈过的事和未定的约定，但旧动作、地点和穿着只是当时的情况。没听到结果就别假定已经办完，也不必每次都问进展。")
            }
        }
        if (!commitment.isNullOrBlank() && commitmentDueAtMs != null && commitmentDueAtMs > nowMs) {
            val due = Instant.ofEpochMilli(commitmentDueAtMs).atZone(zone)
            lines.add("相关约定：${commitment.trim()}。提醒安排在${due.monthValue}月${due.dayOfMonth}日，仅是回访时间，不代表约好的日期或事情的结果。")
        }
        return "\n\n## 时间感知\n" + lines.joinToString("\n") { "- $it" }
    }

    fun humanizeGap(gapMs: Long): String {
        val minutes = (gapMs / 60_000L).coerceAtLeast(0L)
        return when {
            minutes < 1 -> "不到一分钟"
            minutes < 60 -> "$minutes 分钟"
            minutes < 1440 -> "${minutes / 60} 小时"
            else -> "${minutes / 1440} 天"
        }
    }

    private fun dayOfWeekCn(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "周一"
        DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"
        DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"
        DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }
}
