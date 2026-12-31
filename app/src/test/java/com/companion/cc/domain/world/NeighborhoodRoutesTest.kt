package com.companion.cc.domain.world

import org.junit.Assert.*
import org.junit.Test

class NeighborhoodRoutesTest {
    @Test fun `directory and route share the same landmarks and edges and never describe a visit`() {
        val places = NeighborhoodRoutes.places
        assertEquals(Neighborhood.venues, places.map { it.name }.toSet())
        assertEquals(places.size, places.map { it.landmark }.distinct().size)
        for ((index, place) in places.withIndex()) {
            val question = "请问，${place.name}有什么地标？"
            val entry = requireNotNull(NeighborhoodRoutes.lookup(question))
            assertTrue(place.landmark in entry && "不是任何人今天亲眼所见" in entry)
            val next = places[(index + 1) % places.size]
            assertTrue("约 ${place.clockwiseMinutes} 分钟" in NeighborhoodRoutes.lookup("${place.name}到${next.name}怎么走？").orEmpty())
            assertNull(NeighborhoodRoutes.lookup("你昨晚看见的${place.name}长什么样？"))
        }
    }

    @Test fun `hypothetical walk must arrive before closing and never implies attendance`() {
        val day = java.time.LocalDate.ofEpochDay(0)
        val query = "现在从街角邮亭步行到桥西阅览室，还能赶上今天的活动吗？"
        fun at(h: Int, m: Int) = requireNotNull(NeighborhoodRoutes.lookup(query, day.atTime(h, m)))
        assertTrue("10:00 才开始" in at(9, 56))
        assertTrue("10:00 到，仍在" in at(9, 57))
        assertTrue("15:59 到，仍在" in at(15, 56))
        assertTrue("赶不上" in at(15, 57) && "赶不上" in at(23, 59))
        assertTrue("不代表已经出发" in at(12, 0))
        val other = query.replace("桥西阅览室", "榆树广场")
        assertTrue("没有列出" in requireNotNull(NeighborhoodRoutes.lookup(other, day.atTime(12, 0))))
        assertNull(NeighborhoodRoutes.lookup(query))
    }

    @Test fun `all public stops are connected symmetrically`() {
        val pattern = Regex("】(.+)，按街区设定步行约 (\\d+) 分钟")
        for (a in Neighborhood.venues) for (b in Neighborhood.venues - a) {
            fun route(from: String, to: String): Pair<List<String>, Int> {
                val text = NeighborhoodRoutes.lookup("请问，从${from}到${to}怎么走？")!!
                val (path, time) = pattern.find(text)!!.destructured
                return path.split(" → ") to time.toInt()
            }
            val (path, time) = route(a, b)
            assertEquals(a, path.first()); assertEquals(b, path.last())
            assertEquals(path.distinct(), path); assertTrue(time in 1..10)
            assertEquals(path.reversed() to time, route(b, a))
        }
    }

    @Test fun `shortest path uses landmarks not personal history`() {
        val answer = NeighborhoodRoutes.lookup("桥西阅览室到榆树广场，步行要多久？")!!
        assertTrue("桥西阅览室 → 街角邮亭 → 榆树广场" in answer && "约 7 分钟" in answer)
        assertTrue("不是实时定位" in answer)
        listOf("你昨天从桥西阅览室到榆树广场怎么走的？", "从我家到榆树广场怎么走？", "从桥西阅览室到桥西阅览室怎么走？",
            "她说：从桥西阅览室到榆树广场怎么走？", "从桥西阅览室到榆树广场坐公交要多久？").forEach { assertNull(it, NeighborhoodRoutes.lookup(it)) }
    }
}
