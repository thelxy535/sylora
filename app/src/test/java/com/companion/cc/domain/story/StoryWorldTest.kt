package com.companion.cc.domain.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

internal fun storyFixture() = StoryWorld(
    id = "world", title = "潮下城", setting = "城只在落潮时露出", opening = "灯塔亮起",
    cast = listOf(StoryActor("guide", "阿棠", "看守灯塔", "catalog-id"), StoryActor("guest", "小舟", "寻找旧船")),
    protagonistId = "guide", playerId = "guest", updatedAt = 0
)

class StoryWorldTest {
    @Test fun `the supporting character can act and the protagonist stays unchanged on role switch`() {
        val world = storyFixture()
        val action = StoryAction("a", "guest", "我举起火把")
        val staged = world.stage(action, 1)
        assertThrows(IllegalStateException::class.java) { staged.switchRole("guide", 2) }
        assertThrows(IllegalStateException::class.java) { staged.stage(action, 2) }
        assertThrows(IllegalStateException::class.java) { staged.finish(action.copy(id = "stale"), listOf(StoryBeat(null, "起风了")), 2) }
        assertThrows(IllegalStateException::class.java) { staged.finish(action, listOf(StoryBeat("guest", "替玩家回答")), 2) }
        val turn = StoryTurn(action, listOf(StoryBeat("guide", "从这里走。")))
        val next = staged.finish(action, turn.beats, 2).switchRole("guide", 3)
        assertNull(next.pending)
        assertEquals(listOf(turn), next.turns)
        assertEquals("guide", next.protagonistId)
        assertEquals("guide", next.playerId)
        assertThrows(IllegalStateException::class.java) { next.stage(action, 4) }
        assertThrows(IllegalArgumentException::class.java) { next.switchRole("stranger", 4) }
    }

    @Test fun `parser accepts narrator and nonplayer cast but rejects player or unknown speakers`() {
        val world = storyFixture()
        val valid = """[{"speaker":"narrator","text":"灯灭了。"},{"speaker":"r1","text":"快过来。"}]"""
        assertEquals(listOf(StoryBeat(null, "灯灭了。"), StoryBeat("guide", "快过来。")), StoryNarration.parse(world, valid))
        for (speaker in listOf("r2", "r3", "guest")) {
            assertThrows(IllegalStateException::class.java) { StoryNarration.parse(world, """[{"speaker":"$speaker","text":"试探"}]""") }
        }
        val swapped = world.switchRole("guide", 1)
        assertThrows(IllegalStateException::class.java) { StoryNarration.parse(swapped, valid) }
        assertEquals(listOf(StoryBeat("guest", "回来。")), StoryNarration.parse(swapped, """[{"speaker":"r2","text":"回来。"}]"""))
        assertThrows(IllegalStateException::class.java) { StoryNarration.parse(world, "[]") }
    }

    @Test fun `editing pending action preserves history and rejects completion of the old action`() {
        val previous = StoryAction("earlier", "guest", "我点亮灯")
        val world = storyFixture().stage(previous, 1).finish(previous, listOf(StoryBeat(null, "石门打开")), 2)
        val pending = StoryAction("original", "guest", "走进门里")
        val staged = world.stage(pending, 3)
        val edited = pending.copy(id = "edited", text = "先看看门内的脚印")
        assertThrows(IllegalStateException::class.java) { staged.revisePending(pending, edited.copy(actorId = "guide"), 4) }
        assertThrows(IllegalStateException::class.java) { staged.revisePending(pending, edited.copy(text = " "), 4) }
        assertThrows(IllegalStateException::class.java) { staged.revisePending(pending, edited.copy(id = pending.id), 4) }
        val revised = staged.revisePending(pending, edited, 4)
        assertEquals(edited, revised.pending)
        assertEquals(world.turns, revised.turns)
        assertThrows(IllegalStateException::class.java) { revised.revisePending(pending, pending.copy(id = "stale"), 5) }
        assertThrows(IllegalStateException::class.java) { revised.finish(pending, listOf(StoryBeat(null, "门关上了")), 5) }
        val request = Json.parseToJsonElement(StoryNarration.messages(revised, edited).last().content).jsonObject
        assertEquals(edited.text, request.getValue("newAction").jsonPrimitive.content)
        val completed = revised.finish(edited, listOf(StoryBeat(null, "脚印通向楼梯")), 5)
        assertEquals(listOf(previous, edited), completed.turns.map(StoryTurn::action))
        assertNull(completed.pending)
    }

    @Test fun `the request uses bounded story context and does not transmit catalog identifiers`() {
        val past = (1..6).map { n ->
            StoryTurn(StoryAction("old-$n", "guest", "行动-$n"), listOf(StoryBeat("guide", "回应-$n")))
        }
        val action = StoryAction("draft", "guest", "说：\"潮要涨了\"\n然后看向门口")
        val staged = storyFixture().copy(turns = past).stage(action, 7)
        val messages = StoryNarration.messages(staged, action)
        assertEquals(listOf("system", "user"), messages.map { it.role })
        val data = messages.last().content
        val scene = Json.parseToJsonElement(data).jsonObject
        assertEquals("r2", scene.getValue("player").jsonPrimitive.content)
        assertEquals("r1", scene.getValue("protagonist").jsonPrimitive.content)
        assertEquals(action.text, scene.getValue("newAction").jsonPrimitive.content)
        assertEquals(4, scene.getValue("recent").jsonArray.size)
        assertFalse(data.contains("行动-2"))
        assertTrue(data.contains("行动-3"))
        assertFalse(data.contains("catalog-id"))
        assertFalse(data.contains("old-6"))
        assertThrows(IllegalArgumentException::class.java) { StoryNarration.messages(staged, action.copy(text = "不同的行动")) }
    }
}
