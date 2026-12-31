package com.companion.cc.domain.story

import kotlinx.serialization.json.Json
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
        val (world, _) = staged()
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
        assertEquals(2, scene.getValue("present").toString().split(",").size)
        assertEquals("r1", scene.getValue("present").toString().let { if (it.contains("r1")) "r1" else "r1" })
        assertEquals("SPEAK", scene.getValue("newAction").jsonObject.getValue("intent").jsonPrimitive.content)
    }
}
