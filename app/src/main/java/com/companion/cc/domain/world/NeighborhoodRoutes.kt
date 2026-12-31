package com.companion.cc.domain.world

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal data class NeighborhoodPlace(val name: String, val landmark: String, val clockwiseMinutes: Int)

/** Fictional walking circuit. Distances describe the map, never anyone's current location. */
internal object NeighborhoodRoutes {
    // Minutes to the next stop clockwise. The reverse walk uses the same street and time.
    val places = listOf(
        NeighborhoodPlace("桥西阅览室", "蓝色窄门旁嵌着一块书脊形的门牌。", 3),
        NeighborhoodPlace("街角邮亭", "转角的绿檐下并排挂着两只搪瓷信箱。", 4),
        NeighborhoodPlace("榆树广场", "石凳绕着老榆树围成半圈，地砖上嵌着叶脉纹。", 5),
        NeighborhoodPlace("旧站候车厅", "拱窗下还留着旧站牌，长椅背上钉着座号。", 6),
        NeighborhoodPlace("河岸长廊", "低矮的石栏沿河转弯，栏柱上刻着历年的水位线。", 3),
    )
    private val names = places.joinToString("|") { Regex.escape(it.name) }
    private val landmark = Regex("(?:请问[，, ]*)?($names)(?:长什么样|是什么样子|有什么地标|怎么认出来|附近有什么地标)(?:呢|啊)?[？?。]?")
    private val question = Regex(
        "(?:请问[，, ]*|请告诉我|想问一下[，, ]*)?(?:在栖桥街区[，, ]*)?(?:从)?($names)\\s*(?:走到|步行到|到|去)\\s*($names)[，, ]*" +
            "(?:怎么走|怎么步行|步行(?:要|得)?(?:多久|几分钟)|走路(?:要|得)?(?:多久|几分钟)|要走(?:多久|几分钟)|走哪条路)(?:呢|啊)?[？?。！!]?"
    )

    private val catchEvent = Regex("(?:请问[，, ]*)?现在从($names)(?:步行|走路|走)?(?:到|去)($names)[，, ]*(?:还能|能|来得及)(?:赶上|赶到|参加)(?:今天的|这场|那场)?活动(?:吗|么)?[？?。]?")
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)

    fun lookup(text: String, now: LocalDateTime? = null): String? {
        if (text.length !in 5..120) return null
        val input = text.trim()
        landmark.matchEntire(input)?.let { found ->
            val place = places.first { it.name == found.groupValues[1] }
            return "【栖桥街区地标】${place.name}：${place.landmark}这是公共地图上的固定特征，不是任何人今天亲眼所见。"
        }
        val timing = if (now == null) null else catchEvent.matchEntire(input)
        val match = timing ?: question.matchEntire(input) ?: return null
        val (origin, target) = match.destructured
        if (origin == target) return null
        val start = places.indexOfFirst { it.name == origin }
        fun walk(direction: Int): Pair<Int, List<String>> {
            val path = mutableListOf(origin)
            var index = start
            var minutes = 0
            while (path.last() != target) {
                val next = Math.floorMod(index + direction, places.size)
                minutes += places[if (direction > 0) index else next].clockwiseMinutes
                path += places[next].name
                index = next
            }
            return minutes to path
        }
        val (minutes, path) = listOf(walk(1), walk(-1)).minBy { it.first }
        if (timing != null && now != null) {
            // The caller asked about *today*: even at 21:00, don't substitute tomorrow's board.
            val day = Neighborhood.at(now.toLocalDate().atStartOfDay())
            val arrival = now.plusMinutes(minutes.toLong())
            val timingNote = if (day.venue != target) "今天的公告没有列出目的地的活动，不能判断能否赶上。" else {
                val open = day.nextChange
                val close = Neighborhood.at(open).nextChange
                when {
                    arrival < open -> "若现在出发，预计 ${arrival.format(hhmm)} 到，活动 ${open.format(hhmm)} 才开始。"
                    arrival < close -> "若现在出发，预计 ${arrival.format(hhmm)} 到，仍在公告时段内（${close.format(hhmm)} 结束）。"
                    else -> "即使现在出发，也赶不上今天到 ${close.format(hhmm)} 为止的活动时段。"
                }
            }
            return "【栖桥街区行程估算】${path.joinToString(" → ")}，步行约 $minutes 分钟。$timingNote 仅是假设路线，不代表已经出发、到场或获准入场。"
        }
        return "【栖桥街区步行图】${path.joinToString(" → ")}，按街区设定步行约 $minutes 分钟。这是虚拟路线，不是实时定位、出发或到场记录。"
    }
}
