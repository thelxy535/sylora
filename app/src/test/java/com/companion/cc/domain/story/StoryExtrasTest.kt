package com.companion.cc.domain.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class StoryExtrasTest {
    private fun worldWith(turns: Int): StoryWorld {
        var world = storyFixture()
        repeat(turns) { index ->
            val action = StoryAction("a$index", "guest", "行动第${index + 1}步")
            world = world.stage(action, index * 2L + 1)
                .finish(action, listOf(StoryBeat(null, "旁白第${index + 1}句。后面还有内容"), StoryBeat("guide", "回应${index + 1}")), index * 2L + 2)
        }
        return world
    }

    @Test fun `recap only covers turns older than the recent window`() {
        assertEquals("", worldWith(4).recap())
        val recap = worldWith(7).recap()
        assertTrue(recap.contains("旁白第1句。"))
        assertFalse(recap.contains("旁白第4句。"))
        assertTrue(recap.contains("第 1 回"))
        assertTrue(recap.length <= StoryLimits.RECAP)
    }

    @Test fun `lore entries match by keyword and respect enabled flag`() {
        val lore = listOf(
            StoryLore("l1", listOf("灯塔", "light"), "灯塔只在落潮时点亮。"),
            StoryLore("l2", listOf("旧船"), "旧船属于三十年前失踪的船队。", enabled = false),
            StoryLore("l3", listOf("钟楼"), "钟楼停在三点十七分。")
        )
        val world = storyFixture().copy(lore = lore)
        assertEquals(listOf("l1"), world.loreFor("你走向灯塔").map { it.id })
        assertEquals(listOf("l1"), world.loreFor("THE LIGHT is on").map { it.id })
        assertTrue(world.loreFor("旧船在港口").isEmpty())
        assertTrue(world.loreFor("什么都没有").isEmpty())
    }

    @Test fun `branch copies progress into a new id and leaves the source untouched`() {
        val world = worldWith(3)
        val branch = world.branch(world.turns.first().action.id, "copy-id", "  副本  ", 99)
        assertEquals("copy-id", branch.id)
        assertEquals("副本", branch.title)
        assertEquals(1, branch.turns.size)
        assertNull(branch.pending)
        assertFalse(branch.favorite)
        assertEquals(3, world.turns.size)
        assertThrows(IllegalStateException::class.java) { world.branch("missing", "x", "t", 1) }
        val action = StoryAction("p", "guest", "行动")
        assertThrows(IllegalStateException::class.java) { world.stage(action, 100).branch(null, "x", "t", 101) }
        assertEquals(3, world.branch(null, "full", "全本", 102).turns.size)
    }

    @Test fun `directive and lore are clipped to limits and sent with the request`() {
        val directive = StoryDirective(pov = StoryPov.FIRST, pace = StoryPace.RICH, tone = " 多写气味 ", mature = true)
        val world = worldWith(2).reviseDirective(directive.copy(tone = "多写气味"), 10)
        assertEquals(StoryPov.FIRST, world.directive.pov)
        assertEquals("多写气味", world.directive.tone)
        val long = storyFixture().reviseDirective(StoryDirective(tone = "字".repeat(StoryLimits.TONE + 50)), 1)
        assertEquals(StoryLimits.TONE, long.directive.tone.length)

        val action = StoryAction("shot", "guest", "我点亮灯塔")
        val staged = world.copy(lore = listOf(StoryLore("l1", listOf("灯塔"), "灯塔只在落潮时点亮。")))
            .stage(action, 11)
        val scene = Json.parseToJsonElement(StoryNarration.messages(staged, action).last().content).jsonObject
        assertEquals("FIRST", scene.getValue("pov").toString().trim('"'))
        assertEquals("RICH", scene.getValue("pace").toString().trim('"'))
        assertEquals("true", scene.getValue("mature").toString())
        assertTrue(scene.getValue("lore").toString().contains("灯塔只在落潮时点亮。"))
    }

    @Test fun `suggestions are parsed from the envelope and dropped on new action`() {
        val world = worldWith(1)
        val action = StoryAction("next", "guest", "继续走")
        val staged = world.stage(action, 20)
        val raw = """{"beats":[{"speaker":"narrator","text":"门开了。"}],"suggestions":["先探头看看","叫住阿棠","原地不动"]}"""
        val parsed = StoryNarration.parseDetailed(staged, raw)
        assertEquals(listOf(StoryBeat(null, "门开了。")), parsed.beats)
        assertEquals(3, parsed.suggestions.size)
        val finished = staged.finish(action, parsed.beats, 21, parsed.suggestions)
        assertEquals(3, finished.suggestions.size)
        assertEquals(emptyList<String>(), finished.stage(StoryAction("again", "guest", "再走一步"), 22).suggestions)
        assertEquals(listOf(StoryBeat(null, "门开了。")), StoryNarration.parse(staged, raw))
        val legacy = """[{"speaker":"narrator","text":"门开了。"}]"""
        assertEquals(listOf(StoryBeat(null, "门开了。")), StoryNarration.parse(staged, legacy))
        assertEquals(emptyList<String>(), StoryNarration.parseDetailed(staged, legacy).suggestions)
        assertTrue(staged.finish(action, parsed.beats, 23, listOf("", " ", "有效", "字".repeat(StoryLimits.SUGGESTION + 5)))
            .suggestions == listOf("有效"))
    }
}
