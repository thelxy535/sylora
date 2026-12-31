package com.companion.cc.domain.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VenueRecollectionTest {
    @Test fun `checking an agreement is not evidence that it exists or a request for a public event`() {
        val place = "桥西阅览室"
        for (q in listOf("我们明天去${place}的约还算数吗？", "我们在${place}见面的计划改到哪天了", "你们说好去${place}还去不去")) {
            assertEquals(q, true, VenueRecollection.isPlanCheck(q))
            assertEquals(q, place, VenueRecollection.subject(q))
        }
        for (q in listOf("${place}的活动取消了吗？", "我们在${place}见面的约取消了", "她说：我们在${place}的约还算数吗？", "我们在${place}和河岸长廊的约还算数吗？")) {
            assertEquals(q, false, VenueRecollection.isPlanCheck(q))
            assertNull(q, VenueRecollection.subject(q))
        }
    }
    @Test fun `personal questions use one exact venue not a time or a declaration`() {
        val place = "桥西阅览室"
        for (q in listOf("你去过${place}吗", "昨天谁去了$place", "你到场了吗？地点是$place", "后来你去了${place}没")) {
            assertEquals(q, place, VenueRecollection.subject(q))
        }
        for (q in listOf("昨天我去过$place", "我本来想去${place}，但没去成。", "${place}的活动几点开始？", "你去过旧站候车厅和${place}吗？", "你去过桥西吗？")) {
            assertNull(q, VenueRecollection.subject(q))
        }
    }
}
