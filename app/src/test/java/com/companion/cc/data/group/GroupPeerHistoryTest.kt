package com.companion.cc.data.group

import com.companion.cc.domain.group.PeerTie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupPeerHistoryTest {
    private val names = mapOf("a" to "青柚", "b" to "瓷墨", "c" to "小陶")
    private val day = 86_400_000L
    private fun line(seq: Long, id: String, text: String, at: Long = day + seq) =
        PeerOpening(seq, id, names.getValue(id), text, at)

    private fun ties(rows: List<PeerOpening>, who: String = "a", now: Long = rows.last().createdAt,
                     roster: Map<String, String> = names, joins: Map<String, Long> = names.mapValues { 0L }) =
        kotlinx.coroutines.runBlocking {
            GroupPeerHistory.replay(who, roster, joins, now) { after, limit -> rows.filter { it.seq > after }.take(limit) }
        }

    @Test fun `trust takes two voices and repair requires an actual acceptance`() {
        val support = listOf(line(1, "a", "瓷墨，我支持你"), line(2, "b", "青柚，我相信你"))
        assertTrue(ties(support.take(1)).isEmpty())
        assertEquals(PeerTie.TRUSTED, ties(support)["b"])
        assertEquals(PeerTie.TRUSTED, ties(support, "b")["a"])
        assertEquals(PeerTie.RECONNECTING, ties(support, now = 16 * day)["b"])
        val dispute = support + line(3, "a", "瓷墨，我不同意")
        val sorry = dispute + line(4, "b", "青柚，对不起")
        for (history in listOf(dispute, sorry, sorry + line(5, "b", "青柚，我原谅你"),
            sorry + line(5, "a", "瓷墨，好呀"), sorry + line(5, "a", "瓷墨，我接受你的道歉？"))) {
            assertEquals(PeerTie.DISAGREEMENT, ties(history)["b"])
        }
        val repaired = sorry + line(5, "a", "瓷墨，我接受你的道歉", 2 * day)
        assertEquals(PeerTie.REPAIRED, ties(repaired)["b"])
        assertEquals(PeerTie.REPAIRED, ties(repaired, "b")["a"])
        assertTrue(ties(repaired, "c").isEmpty())
    }

    @Test fun `a conversation spanning two pages keeps the pending offer`() {
        val filler = (1L..158L).map { line(it, "c", "路过") }
        val rows = filler + line(159, "b", "青柚，我反对") + line(160, "a", "瓷墨，我们和好吧") +
            line(161, "b", "青柚，我愿意和好")
        assertEquals(PeerTie.REPAIRED, ties(rows)["b"])
        assertTrue(ties(rows, joins = mapOf("a" to 0L, "b" to 160L, "c" to 0L)).isEmpty())
    }

    @Test fun `only actual reciprocal turns establish and renew familiarity`() {
        val first = listOf(line(1, "a", "＠瓷墨 有空吗？"), line(2, "b", "好呀，等一下。"))
        assertTrue(ties(first.take(1)).isEmpty())
        assertEquals(mapOf("b" to PeerTie.MET), ties(first))
        assertEquals(mapOf("a" to PeerTie.MET), ties(first, "b"))
        assertTrue(ties(first, "c").isEmpty())
        val again = first + line(3, "b", "青柚，今天继续？", 2 * day) + line(4, "a", "@瓷墨 行。", 2 * day + 2)
        assertEquals(PeerTie.FAMILIAR, ties(again)["b"])
        assertEquals(PeerTie.RECONNECTING, ties(again, now = 16 * day + 2)["b"])
        assertEquals(PeerTie.FAMILIAR, ties(again, now = 3 * day)["b"])
        assertTrue(ties(first, joins = mapOf("a" to 0L, "b" to 1L, "c" to 0L)).isEmpty())
        assertTrue(ties(first, now = day + 1).isEmpty())
        assertTrue(ties(first, roster = names + ("c" to "瓷墨")).isEmpty())
        assertTrue(ties(first, roster = names - "c").isEmpty())
    }

    @Test fun `adjacency does not turn broadcasts redirects or stale replies into evidence`() {
        val ask = line(1, "a", "瓷墨，一起吗？")
        val yes = line(2, "b", "好呀！")
        for (text in listOf("好呀，@小陶 走吧", "好呀，小陶，走吧", "好呀＠青柚 ＠小陶", "@小陶 好呀", "我在家。")) {
            assertTrue(text, ties(listOf(ask, yes.copy(opening = text))).isEmpty())
        }
        for (text in listOf("@瓷墨 @小陶 走吗？", "瓷墨、小陶，一起吗？", "瓷墨白，走吗？", "我想找瓷墨。")) {
            assertTrue(text, ties(listOf(ask.copy(opening = text), yes)).isEmpty())
        }
        assertTrue(ties(listOf(ask, yes.copy(seq = 3))).isEmpty())
        assertTrue(ties(listOf(ask, yes.copy(createdAt = day + 610_000))).isEmpty())
        assertTrue(ties(listOf(ask, yes.copy(opening = "青柚，好呀", createdAt = 2 * day))).isEmpty())
        assertTrue(ties(listOf(ask, yes.copy(senderName = "旧名字"))).isEmpty())
    }

    @Test fun `each person controls their own boundary and pressure never counts as rapport`() {
        val refused = listOf(line(1, "a", "瓷墨，聊聊？"), line(2, "b", "青柚，先别打扰我。"))
        assertEquals(PeerTie.GIVE_SPACE, ties(refused.takeLast(1))["b"])
        assertEquals(PeerTie.KEEP_DISTANCE, ties(refused, "b")["a"])
        val pushed = refused + line(3, "a", "瓷墨，我们和好吧") + line(4, "a", "瓷墨，听我说")
        assertEquals(PeerTie.GIVE_SPACE, ties(pushed)["b"])
        val reopened = pushed + line(5, "b", "青柚，可以接着聊了。")
        assertTrue(ties(reopened).isEmpty())
        val normal = reopened + line(6, "a", "瓷墨，下次一起？", 3 * day) + line(7, "b", "好啊", 3 * day + 1)
        assertEquals(PeerTie.MET, ties(normal)["b"])
    }
}
