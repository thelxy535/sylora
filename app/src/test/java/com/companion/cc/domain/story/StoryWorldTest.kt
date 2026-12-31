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
        val turn = StoryTurn(action, listOf(StoryBeat("guide", "从这里走。")), StoryScene())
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
        assertEquals(edited.text, request.getValue("newAction").jsonObject.getValue("text").jsonPrimitive.content)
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
        assertEquals(action.text, scene.getValue("newAction").jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals(4, scene.getValue("recent").jsonArray.size)
        assertFalse(data.contains("行动-2"))
        assertTrue(data.contains("行动-3"))
        assertFalse(data.contains("catalog-id"))
        assertFalse(data.contains("old-6"))
        assertThrows(IllegalArgumentException::class.java) { StoryNarration.messages(staged, action.copy(text = "不同的行动")) }
    }

    @Test fun `undo last turn keeps the action pending and can be retried or discarded`() {
        val first = StoryAction("a1", "guest", "我点亮灯")
        val second = StoryAction("a2", "guest", "推开门")
        val world = storyFixture().stage(first, 1)
            .finish(first, listOf(StoryBeat(null, "灯亮了"), StoryBeat("guide", "小心。")), 2)
            .stage(second, 3).finish(second, listOf(StoryBeat("guide", "门后是海。")), 4)
        val undone = world.undoLastTurn(5)
        assertEquals(listOf(first), undone.turns.map { it.action })
        assertEquals(second, undone.pending)
        assertEquals(5, undone.updatedAt)
        assertThrows(IllegalStateException::class.java) { undone.undoLastTurn(6) }
        assertThrows(IllegalStateException::class.java) { storyFixture().undoLastTurn(1) }
        val retried = undone.finish(second, listOf(StoryBeat(null, "门后是海。")), 7)
        assertEquals(listOf(first, second), retried.turns.map { it.action })
        assertNull(retried.pending)
        val discarded = undone.copy(pending = null, updatedAt = 8)
        assertEquals(listOf(first), discarded.turns.map { it.action })
        assertEquals(first, discarded.undoLastTurn(9).pending)
    }

    @Test fun `rewind removes the chosen turn and later ones and returns its action`() {
        val actions = listOf("a", "b", "c").map { StoryAction(it, "guest", "行动-$it") }
        var world = storyFixture()
        actions.forEachIndexed { index, action ->
            world = world.stage(action, index * 2L + 1).finish(action, listOf(StoryBeat(null, "旁白-$action")), index * 2L + 2)
        }
        val (trimmed, removed) = world.rewindBefore("b", 100)
        assertEquals(listOf("a"), trimmed.turns.map { it.action.id })
        assertEquals("b", removed.id)
        assertNull(trimmed.pending)
        assertEquals(100, trimmed.updatedAt)
        assertEquals(world.cast, trimmed.cast)
        assertThrows(IllegalStateException::class.java) { world.rewindBefore("missing", 101) }
        assertThrows(IllegalStateException::class.java) { world.copy(pending = actions[0]).rewindBefore("a", 101) }
        val (empty, firstRemoved) = world.rewindBefore("a", 102)
        assertTrue(empty.turns.isEmpty())
        assertEquals("a", firstRemoved.id)
        val retried = trimmed.stage(removed, 103).finish(removed, listOf(StoryBeat(null, "门后不是海。")), 104)
        assertEquals(listOf("a", "b"), retried.turns.map { it.action.id })
    }

    @Test fun `details can be revised only when no action is pending and keep cast untouched`() {
        val world = storyFixture()
        val revised = world.reviseDetails("  新名字 ", " 新设定 ", " ", 9)
        assertEquals("新名字", revised.title)
        assertEquals("新设定", revised.setting)
        assertEquals("", revised.opening)
        assertEquals(world.cast, revised.cast)
        assertEquals(9, revised.updatedAt)
        assertThrows(IllegalArgumentException::class.java) { world.reviseDetails(" ", "设定", "", 10) }
        assertThrows(IllegalArgumentException::class.java) { world.reviseDetails("名", " ", "", 10) }
        assertThrows(IllegalArgumentException::class.java) { world.reviseDetails("名".repeat(StoryLimits.TITLE + 1), "设定", "", 10) }
        assertThrows(IllegalArgumentException::class.java) { world.reviseDetails("名", "设定".repeat(StoryLimits.SETTING), "", 10) }
        assertThrows(IllegalArgumentException::class.java) { world.reviseDetails("名", "设定", "开".repeat(StoryLimits.OPENING + 1), 10) }
        val action = StoryAction("p", "guest", "行动")
        assertThrows(IllegalStateException::class.java) { world.stage(action, 10).reviseDetails("名", "设定", "", 11) }
    }

    @Test fun `transcript contains world, cast and every turn in order without internal ids`() {
        val first = StoryAction("secret-action-id", "guest", "我点亮灯")
        val world = storyFixture().stage(first, 1)
            .finish(first, listOf(StoryBeat(null, "灯亮了。"), StoryBeat("guide", "这边走。")), 2)
            .stage(StoryAction("pending-id", "guest", "先等等"), 3)
        val text = world.transcript()
        assertTrue(text.startsWith("潮下城"))
        assertTrue(text.contains("【世界设定】城只在落潮时露出"))
        assertTrue(text.contains("【开场】灯塔亮起"))
        assertTrue(text.contains("【登场角色】阿棠（看守灯塔）、小舟（寻找旧船）"))
        assertTrue(text.contains("【我扮演】小舟 · 主角 阿棠"))
        assertTrue(text.contains("—— 第 1 回 ——"))
        assertTrue(text.contains("旁白：灯亮了。"))
        assertTrue(text.contains("阿棠：这边走。"))
        assertTrue(text.contains("【待续写】小舟：先等等"))
        assertFalse(text.contains("secret-action-id"))
        assertFalse(text.contains("pending-id"))
        assertFalse(text.contains("catalog-id"))
        val plain = storyFixture().transcript()
        assertFalse(plain.contains("第 1 回"))
        assertFalse(plain.contains("【待续写】"))
    }
}
