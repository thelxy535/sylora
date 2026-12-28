package com.companion.cc.domain.character

import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.Attitude
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerStateTest {
    @Test fun `one affectionate message does not skip stages and repair restores prior closeness`() {
        var state = InnerState(relationshipStage = "初识")
        fun turn(attitude: Attitude = Attitude.WARM) {
            state = InnerStateTransition.afterInteraction(state, TemperamentProfile(),
                EmotionalState.happy().copy(attitude = attitude), "一直在，想你了", now = 1000L + state.completedTurns)
        }
        turn()
        assertEquals("初识", state.relationshipStage)
        repeat(3) { turn() }
        assertEquals("熟悉", state.relationshipStage)
        repeat(8) { turn() }
        assertEquals("亲近", state.relationshipStage)
        turn(Attitude.UPSET)
        turn(Attitude.COLD)
        assertEquals("需要修复", state.relationshipStage)
        val gson = Gson()
        state = gson.fromJson(gson.toJson(state), InnerState::class.java)
        turn(Attitude.NEUTRAL)
        assertEquals("亲近", state.relationshipStage)
        assertEquals(1014L, state.lastInteractionAt)
    }

    @Test fun `a second reply after a break never resurrects the old scene`() {
        val before = InnerState(relationshipStage = "亲近", scene = "在厨房", currentActivity = "洗杯子",
            physicalScene = SceneState(room = "厨房", heldItem = "杯子"), recentAction = "挽袖子",
            lastInteractionAt = 1000L, sceneUpdatedAt = 1000L, caringAbout = "周五的面试")
        fun reply(state: InnerState, at: Long, text: String) = SceneContinuityPolicy.update(
            InnerStateTransition.afterInteraction(state, TemperamentProfile(), EmotionalState.default(), "嗨", at),
            text, null, at
        )
        val cutoff = 1000L + RecentActivity.WINDOW_MS
        assertEquals("杯子", reply(before, cutoff - 1, "嗯。").effectiveSceneState().heldItem)
        val fresh = reply(before, cutoff, "好呀。")
        val second = reply(fresh, cutoff + 1000, "听起来不错。")
        assertTrue(second.effectiveSceneState().isEmpty())
        assertEquals("", second.recentAction)
        assertEquals("", second.scene)
        assertEquals("亲近", second.relationshipStage)
        assertEquals("周五的面试", second.caringAbout)
        assertEquals("厨房", reply(before, cutoff, "我刚进了厨房。").effectiveSceneState().room)
    }

    @Test fun `legacy states keep their relationship and physical continuity`() {
        val legacy = Gson().fromJson("""{"relationshipStage":"亲近","scene":"在厨房"}""", InnerState::class.java)
        val after = InnerStateTransition.afterInteraction(legacy, TemperamentProfile(), EmotionalState.default(), "好呀")
        assertEquals("亲近", after.relationshipStage)
        assertEquals("厨房", after.effectiveSceneState().room)
        assertEquals(1, after.completedTurns)
    }

    @Test
    fun `tired state raises hesitation without replacing the character`() {
        val before = InnerState(shareImpulse = 0.7f, hesitation = 0.2f)
        val after = InnerStateTransition.afterInteraction(
            before,
            TemperamentProfile(expressiveness = 0.8f, shareImpulse = 0.7f),
            EmotionalState(mood = Mood.TIRED, energy = 0.2f, affection = 0.5f, stress = 0.4f),
            "今天有点累"
        )

        assertTrue(after.hesitation > before.hesitation)
        assertTrue(after.shareImpulse in 0f..1f)
        assertTrue(after.hesitation - before.hesitation < 0.5f)
    }

    @Test
    fun `positive interaction leaves a small meaningful aftertaste`() {
        val after = InnerStateTransition.afterInteraction(
            InnerState(),
            TemperamentProfile(),
            EmotionalState(mood = Mood.HAPPY, energy = 0.8f, affection = 0.8f, stress = 0.1f),
            "和你聊天很开心"
        )

        assertTrue(after.lastInteractionMeaning.isNotBlank())
        assertTrue(after.emotionalAftertaste.isNotBlank())
    }
}
