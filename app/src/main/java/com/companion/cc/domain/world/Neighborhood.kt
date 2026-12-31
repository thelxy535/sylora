package com.companion.cc.domain.world

import java.time.LocalDateTime
import java.time.LocalTime

/** One public board, independent of character wake days, conversations and device location. */
object Neighborhood {
    // The fixed schedule is queryable in advance. Only the board's focus rolls over at 21:00.
    private val rollover = LocalTime.of(21, 0)
    private val themes = listOf("末班车", "窗台上的信", "河对岸的灯", "雨巷", "旧招牌", "屋顶花园", "风筝线", "清晨的集市")

    // Each venue takes a turn interpreting the same theme before a new series starts.
    private val programs = listOf(
        Program("桥西阅览室", "短篇盲读", 10, 16, "读匿名开篇，猜下一句", "盲读卡停止发放"),
        Program("河岸长廊", "街拍小展", 11, 18, "对照同一取景点的两张照片", "展板进入换展期"),
        Program("旧站候车厅", "声音地图", 16, 20, "戴耳机辨认一段环境声", "试听台关闭"),
        Program("榆树广场", "速写长桌", 14, 17, "借支铅笔画一张小卡", "画具停止借用"),
        Program("街角邮亭", "一行诗接龙", 12, 19, "给主题续写一行诗", "本期截稿"),
    )

    internal val venues: Set<String> = programs.map { it.venue }.toSet()

    /** Next not-yet-started or most recent finished listing at one venue. At most one rotation. */
    internal fun neighboringListing(now: LocalDateTime, venue: String, upcoming: Boolean): NeighborhoodSnapshot? {
        if (venue !in venues) return null
        for (offset in 0..programs.size) {
            val date = now.toLocalDate().plusDays((if (upcoming) offset else -offset).toLong())
            val preview = at(date.atStartOfDay())
            if (preview.venue != venue) continue
            val start = preview.nextChange
            if (if (upcoming) start > now else at(start).nextChange <= now) return preview
        }
        return null
    }

    fun at(now: LocalDateTime): NeighborhoodSnapshot {
        // An absolute date keeps the evening preview valid through midnight, even at New Year.
        val date = if (now.toLocalTime() >= rollover) now.toLocalDate().plusDays(1) else now.toLocalDate()
        val day = date.toEpochDay()
        val count = programs.size.toLong()
        val program = programs[Math.floorMod(day, count).toInt()]
        val theme = themes[Math.floorMod(Math.floorDiv(day, count), themes.size.toLong()).toInt()]
        val start = date.atTime(program.startHour, 0)
        val end = date.atTime(program.endHour, 0)
        val (phase, nextChange) = when {
            now < start -> Phase.PREVIEW to start
            now < end -> Phase.OPEN to end
            else -> Phase.CLOSED to date.atTime(rollover)
        }
        val progress = when (phase) {
            Phase.PREVIEW -> "届时可${program.activity}"
            Phase.OPEN -> "现场可${program.activity}"
            Phase.CLOSED -> "${program.closing}，$rollover 公告板转入下期预告"
        }
        val title = "${program.name}「$theme」"
        val slot = "${program.venue}，$date ${start.toLocalTime()}–${end.toLocalTime()}"
        return NeighborhoodSnapshot(
            place = "栖桥街区",
            venue = program.venue,
            headline = "$title·${phase.label}",
            detail = "$slot；$progress。",
            schedule = "$title，$slot",
            nextChange = nextChange,
            phase = phase,
        )
    }

    private data class Program(
        val venue: String,
        val name: String,
        val startHour: Int,
        val endHour: Int,
        val activity: String,
        val closing: String,
    )

    internal enum class Phase(val label: String) { PREVIEW("预告"), OPEN("开放中"), CLOSED("已结束") }
}

data class NeighborhoodSnapshot internal constructor(
    val place: String,
    val venue: String,
    val headline: String,
    val detail: String,
    /** Dated listing only; no phase or claims about what happened at that time. */
    val schedule: String,
    val nextChange: LocalDateTime,
    internal val phase: Neighborhood.Phase,
) {
    fun prompt(interest: String, resting: Boolean): String {
        val option = when {
            resting -> "休息中，不安排出门或推进活动。"
            phase == Neighborhood.Phase.CLOSED -> "只作背景，不再建议参加本期。"
            else -> {
                // Only a lens on the public theme; never echo free-form character input here.
                val idea = when {
                    listOf("推理", "阅读", "小说", "写作").any { it in interest } -> "把主题当成故事线索"
                    listOf("摄影", "拍照", "修图", "街拍", "画").any { it in interest } -> "用主题构思一张画面"
                    listOf("音乐", "听歌", "歌单", "唱片").any { it in interest } -> "为主题想一首配乐"
                    else -> "留意这期主题"
                }
                val timing = if (phase == Neighborhood.Phase.PREVIEW) "等开放再考虑参加" else "是否参加随意"
                "若感兴趣可$idea，$timing。"
            }
        }
        return "【虚拟$place】$headline。$detail$option" +
            "仅为公告，不假定任何人知情、到场、相遇或事情已发生，不推断用户真实位置；冲突以明确设定为准。"
    }
}
