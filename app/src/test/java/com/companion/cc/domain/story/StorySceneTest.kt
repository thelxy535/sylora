package com.companion.cc.domain.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class StorySceneTest {
    private fun staged(action: StoryAction = StoryAction("a1", "guest", "我推开门", StoryIntent.ACT)): Pair<StoryWorld, StoryAction> {
        val world = storyFixture().stage(action, 1)
        return world to action
    }

    @Test fun `everyone is on stage until the scene narrows it`() {
        val world = storyFixture()
        assertEquals(listOf("guide", "guest"), world.presentActors().map { it.id })
        val narrowed = world.copy(scene = StoryScene("灯塔底层", "落潮后", listOf("guest")))
        assertEquals(listOf("guest"), narrowed.presentActors().map { it.id })
        assertFalse(narrowed.isPresent("guide"))
    }

    @Test fun `actors can enter and leave but the player cannot leave and the stage cannot empty`() {
        val world = storyFixture().copy(scene = StoryScene("灯塔", "夜", listOf("guest", "guide")))
        val left = world.exitScene("guide", 2)
        assertEquals(listOf("guest"), left.presentActors().map { it.id })
        assertThrows(IllegalStateException::class.java) { left.exitScene("guest", 3) }
        assertThrows(IllegalStateException::class.java) { world.copy(scene = StoryScene(present = listOf("guest", "guide"))).let { it.exitScene("guide", 3).exitScene("guide", 4) } }
        val back = left.enterScene("guide", 5)
        assertTrue(back.isPresent("guide"))
        assertThrows(IllegalArgumentException::class.java) { world.enterScene("stranger", 6) }
    }

    @Test fun `scene edits and snapshots keep the location readable in the transcript`() {
        val (world, action) = staged()
        val placed = world.withScene("  灯塔底层 ", " 落潮后 ", 2)
        assertEquals("灯塔底层", placed.scene.location)
        assertEquals("落潮后", placed.scene.time)
        val done = placed.finish(action, listOf(StoryBeat(null, "门后是海。")), 3)
        assertEquals(StoryScene("灯塔底层", "落潮后", emptyList()), done.turns.single().scene)
        assertTrue(done.transcript().contains("（灯塔底层 · 落潮后）"))
    }

    @Test fun `intent decides what the model is told and who may speak`() {
        val speak = StoryAction("s", "guest", "我喊他名字", StoryIntent.SPEAK, "guide")
        val msg = StoryNarration.messages(storyFixture().stage(speak, 2), speak).last().content
        assertTrue(msg.contains("\"intent\":\"SPEAK\""))
        assertTrue(msg.contains("\"target\":\"阿棠\""))

        val think = StoryAction("t", "guest", "我不想让他知道", StoryIntent.THINK)
        val thinkMsg = StoryNarration.messages(storyFixture().stage(think, 3), think).last().content
        assertTrue(thinkMsg.contains("\"intent\":\"THINK\""))

        val director = StoryAction("d", "guest", "让雨停下来", StoryIntent.DIRECT)
        val sys = StoryNarration.messages(storyFixture().stage(director, 4), director).first().content
        assertTrue(sys.contains("导演指令"))

        val pass = StoryAction("p", "guest", "（旁观）", StoryIntent.PASS)
        val passSys = StoryNarration.messages(storyFixture().stage(pass, 5), pass).first().content
        assertTrue(passSys.contains("让在场角色主动推进"))
    }

    @Test fun `a director note or a pass does not count as the player acting`() {
        val world = storyFixture()
        val director = StoryAction("d", "guest", "把时间推到三年后", StoryIntent.DIRECT)
        val staged = world.stage(director, 1)
        val done = staged.finish(director, listOf(StoryBeat(null, "三年后。"), StoryBeat("guide", "你回来了。")), 2)
        assertEquals(1, done.turns.size)
        assertEquals(StoryIntent.DIRECT, done.turns.single().action.intent)

        val pass = StoryAction("p", "guide", "（旁观）", StoryIntent.PASS)
        val passed = storyFixture().copy(playerId = "guest").stage(pass, 3)
        assertNotNull(passed.pending)
    }

    @Test fun `speaking target must exist and the prompt lists who is present`() {
        val world = storyFixture()
        val badTarget = StoryAction("x", "guest", "喂", StoryIntent.SPEAK, "stranger")
        assertThrows(IllegalStateException::class.java) { world.stage(badTarget, 1) }
        val selfTarget = StoryAction("y", "guest", "自言自语", StoryIntent.SPEAK, "guest")
        assertThrows(IllegalStateException::class.java) { world.stage(selfTarget, 1) }

        val narrowed = world.copy(scene = StoryScene("灯塔", "夜", listOf("guest", "guide")))
        val action = StoryAction("z", "guest", "我开口", StoryIntent.SPEAK, "guide")
        val scene = Json.parseToJsonElement(StoryNarration.messages(narrowed.stage(action, 2), action).last().content).jsonObject
        assertEquals(listOf("r1", "r2"), scene.getValue("present").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("SPEAK", scene.getValue("newAction").jsonObject.getValue("intent").jsonPrimitive.content)
    }

    @Test fun `the last person present can observe but neither absentees nor the player may speak`() {
        val full = storyFixture().enterScene("guest", 1)
        assertEquals(full.cast, full.presentActors())
        val solo = full.exitScene("guide", 2)
        val addressed = StoryAction("a", "guest", "有船吗", StoryIntent.SPEAK, "guide")
        assertThrows(IllegalStateException::class.java) { solo.stage(addressed, 3) }
        assertThrows(IllegalStateException::class.java) { full.stage(addressed.copy(intent = StoryIntent.THINK), 3) }
        assertThrows(IllegalStateException::class.java) { solo.switchRole("guide", 3) }
        assertThrows(IllegalStateException::class.java) { solo.saveScene(StoryScene(present = listOf("guide")), 3) }
        val pass = StoryAction("p", "guest", "旁观", StoryIntent.PASS)
        val staged = solo.stage(pass, 3)
        val payload = Json.parseToJsonElement(StoryNarration.messages(staged, pass).last().content).jsonObject
        assertEquals(listOf("r2"), payload.getValue("present").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(payload.getValue("allowedSpeakers").jsonArray.isEmpty())
        assertThrows(IllegalStateException::class.java) { StoryNarration.parse(staged, """[{"speaker":"r1","text":"我回来了"}]""") }
        assertThrows(IllegalStateException::class.java) { staged.finish(pass, listOf(StoryBeat("guide", "我回来了")), 4) }
        val raw = """[{"speaker":"narrator","text":"潮汐退去。"}]"""
        val beats = StoryNarration.parse(staged, "```JSON\r\n$raw\r\n```")
        assertEquals(listOf(StoryBeat(null, "潮汐退去。")), staged.finish(pass, beats, 4).turns.single().beats)
        assertThrows(IllegalArgumentException::class.java) { StoryNarration.parse(staged, "$raw 杂文") }
    }

    @Test fun `rewrites restore scene and role while a current branch retains later edits`() {
        val scene = StoryScene("码头", "清晨", listOf("guest", "guide"))
        val action = StoryAction("a", "guest", "船来了吗", StoryIntent.SPEAK, "guide")
        val changed = storyFixture().saveScene(scene, 1).stage(action, 2)
            .finish(action, listOf(StoryBeat("guide", "还没")), 3).switchRole("guide", 4)
            .saveScene(StoryScene("城门", "黄昏", listOf("guide")), 5)
        val undo = changed.undoLastTurn(6)
        assertEquals("guest", undo.playerId)
        assertEquals(scene, undo.scene)
        assertEquals(action, undo.pending)
        val revised = action.copy(id = "b", text = "船几点来")
        assertEquals(revised, undo.revisePending(action, revised, 7).pending)
        val (earlier, draft) = changed.rewindBefore(action.id, 8)
        assertEquals(action, earlier.stage(draft, 9).pending)
        assertEquals(scene, earlier.scene)
        val past = changed.branch(action.id, "past", "过去", 10)
        assertEquals(scene, past.scene)
        assertEquals("guest", past.playerId)
        assertEquals(changed.scene, changed.branch(null, "now", "现在", 11).scene)
        assertEquals("guide", changed.playerId)
    }

    @Test fun `old saves recover a stranded action and adding a role does not change past rosters`() {
        val action = StoryAction("a", "guest", "你还在吗", StoryIntent.SPEAK, "guide")
        val base = storyFixture()
        val legacy = base.copy(cast = base.cast + StoryActor("c", "小雨", ""), playerId = "guide", pending = action,
            scene = StoryScene(present = listOf("c")))
        val recovered = legacy.resumePlayable()
        assertEquals("guest", recovered.playerId)
        assertEquals(setOf("guest", "guide", "c"), recovered.scene.present.toSet())
        assertSame(recovered, recovered.resumePlayable())
        val original = base.copy(turns = listOf(StoryTurn(action, listOf(StoryBeat("guide", "一直在")))))
        val expanded = original.addActor(StoryActor("later", "雨声", ""), 9)
        assertTrue(expanded.isPresent("later"))
        assertFalse(expanded.branch(action.id, "copy", "过去", 10).isPresent("later"))
        assertEquals(action, expanded.undoLastTurn(11).pending)
    }

    @Test fun `prior thoughts and directions stay private and targets remain unambiguous after role changes`() {
        val actions = listOf(StoryAction("1", "guest", "灯要灭了", StoryIntent.THINK),
            StoryAction("2", "guest", "让潮水退去", StoryIntent.DIRECT), StoryAction("3", "guest", "等一下", StoryIntent.SPEAK, "guide"))
        val history = storyFixture().copy(turns = actions.map { StoryTurn(it, listOf(StoryBeat(null, "风停了"))) })
        val pass = StoryAction("4", "guide", "继续", StoryIntent.PASS)
        val payload = Json.parseToJsonElement(StoryNarration.messages(history.stage(pass, 7), pass).last().content).jsonObject
        assertEquals("r2", payload.getValue("player").jsonPrimitive.content)
        val past = payload.getValue("recent").jsonArray.map { it.jsonObject.getValue("playerAction").jsonObject }
        assertEquals(listOf("THINK", "DIRECT", "SPEAK"), past.map { it.getValue("intent").jsonPrimitive.content })
        assertEquals("r1", past.last().getValue("targetSpeaker").jsonPrimitive.content)
        assertTrue(history.transcript().contains("小舟（心想）：灯要灭了"))
        assertTrue(history.transcript().contains("小舟 对阿棠说：等一下"))
    }

    @Test fun `bounded recap keeps the last bridge to the recent turns and prefers narration`() {
        val world = storyFixture().copy(turns = (1..150).map { n ->
            StoryTurn(StoryAction("id$n", "guest", "私人想法", StoryIntent.THINK),
                listOf(StoryBeat("guide", "重复的问候。"), StoryBeat(null, "潮位$n：" + "水".repeat(80))))
        })
        val recap = world.recap()
        assertTrue(recap.length <= StoryLimits.RECAP)
        assertTrue(recap.contains("潮位146："))
        assertFalse(recap.contains("潮位147："))
        assertFalse(recap.contains("重复的问候") || recap.contains("私人想法"))
    }
}
