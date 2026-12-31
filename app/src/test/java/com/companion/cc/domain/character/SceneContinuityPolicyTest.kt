package com.companion.cc.domain.character

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneContinuityPolicyTest {
    @Test fun briefReactionsDoNotReplaceOngoingActivityOrBecomeHeldObjects() {
        val before = InnerState(scene = "在厨房", currentActivity = "烧水")
        val nod = SceneContinuityPolicy.update(before, "好。", "点了点头", 100)
        assertEquals("烧水", nod.currentActivity)
        assertEquals("点了点头", nod.recentAction)
        val sip = SceneContinuityPolicy.update(nod, "嗯。", "端起杯子抿了一口", 200)
        assertEquals("杯子", sip.effectiveSceneState().heldItem)
        assertEquals("烧水", sip.currentActivity)
        val empty = SceneContinuityPolicy.update(sip, "嗯。", "把杯子放下", 300)
        assertEquals("", empty.effectiveSceneState().heldItem)
    }

    @Test fun movingClearsOnlyActionsAndPostureFromTheOldRoom() {
        val before = InnerState(scene = "在房间里", currentActivity = "翻书")
        val cook = SceneContinuityPolicy.update(before, "好。", "翻着书，坐下，走进厨房，烧水", 100)
        assertEquals("厨房", cook.effectiveSceneState().room)
        assertEquals("", cook.effectiveSceneState().posture)
        assertEquals("烧水", cook.currentActivity)
        val desk = SceneContinuityPolicy.update(cook, "嗯。", "洗着菜，回到书桌，坐下", 200)
        assertEquals("书房", desk.effectiveSceneState().room)
        assertEquals("坐着", desk.effectiveSceneState().posture)
        assertEquals("", desk.currentActivity)
    }

    @Test fun otherPeoplePlansQuestionsAndQuotationsDoNotMoveTheSpeaker() {
        val before = InnerState(scene = "在厨房", currentActivity = "烧水",
            physicalScene = SceneState(room = "厨房", posture = "站着", heldItem = "杯子", activity = "烧水"))
        for (line in listOf("你回到家，坐下吧。", "他刚出门。", "她说“我在外面”。", "明天我回到家，拿起书。",
            "我准备上床了。", "如果我在外面，记得提醒我。", "你在床上吗？", "我昨天刚出门就下雨了。")) {
            val after = SceneContinuityPolicy.update(before, line, null, 300)
            assertEquals(line, before.physicalScene, after.physicalScene)
            assertEquals(line, before.scene, after.scene)
        }
    }

    @Test fun conditionalPastAndObservedGesturesDoNotBecomeCurrentState() {
        val before = InnerState(scene = "在房间里", physicalScene = SceneState(room = "房间", heldItem = "书"))
        for (text in listOf("如果下雨，我在厨房煮汤。", "昨天，我回到家，拿起杯子。", "我室友已经出门了。",
            "我刚才还在外面。", "我每次回到家都会坐下。", "我差点躺到床上。", "我看到别人端起碗。")) {
            val next = SceneContinuityPolicy.update(before, text, null, 100)
            assertEquals(text, before.physicalScene, next.physicalScene)
        }
        val observed = SceneContinuityPolicy.update(before, "嗯。", "看着朋友拿起杯子", 100)
        assertEquals(before.physicalScene, observed.physicalScene)
        val moved = SceneContinuityPolicy.update(before, "昨天我在外面，我现在在厨房但没拿起杯子。", null, 100)
        assertEquals("厨房", moved.effectiveSceneState().room)
        assertEquals("书", moved.effectiveSceneState().heldItem)
    }

    @Test fun finalRoomAndHeldItemFollowActionOrder() {
        val start = InnerState(scene = "在外面", physicalScene = SceneState(location = "外面", posture = "坐着"))
        val home = SceneContinuityPolicy.update(start, "你呢，我回到家，走进厨房。", "拿起杯子，放下杯子，端起碗", 200)
        val snapshot = home.effectiveSceneState()
        assertEquals("家", snapshot.location)
        assertEquals("厨房", snapshot.room)
        assertEquals("碗", snapshot.heldItem)
        assertEquals("", snapshot.posture)
        val outside = SceneContinuityPolicy.update(home, "我放下碗，已经出门。", null, 300)
        assertEquals("外面", outside.effectiveSceneState().location)
        assertEquals("", outside.effectiveSceneState().room)
        assertEquals("", outside.effectiveSceneState().heldItem)
        assertEquals("", outside.currentActivity)
        assertEquals("", outside.recentAction)
    }

    @Test
    fun `legacy scene becomes a structured snapshot`() {
        val previous = InnerState(scene = "在房间里，状态放松", currentActivity = "翻着书")

        val snapshot = previous.effectiveSceneState()

        assertEquals("房间", snapshot.room)
        assertEquals("翻着书", snapshot.activity)
    }

    @Test
    fun `ordinary mention does not teleport the scene`() {
        val previous = InnerState(scene = "在房间里，状态放松", currentActivity = "翻着书")
        val next = SceneContinuityPolicy.update(previous, "我才不想出门呢，先陪你聊会儿", null, 10L)

        assertEquals(previous.scene, next.scene)
    }

    @Test
    fun `explicit transition changes scene`() {
        val previous = InnerState(scene = "在房间里，状态放松")
        val next = SceneContinuityPolicy.update(previous, "我回到家了，刚把包放下", "把包放到椅背上", 10L)

        assertEquals("刚回到家", next.scene)
        assertEquals("把包放到椅背上", next.currentActivity)
        assertEquals("家", next.effectiveSceneState().location)
        assertEquals("把包放到椅背上", next.effectiveSceneState().activity)
    }

    @Test
    fun `without an action the previous activity remains`() {
        val previous = InnerState(scene = "在厨房", currentActivity = "烧水", recentAction = "看了一眼水壶")
        val next = SceneContinuityPolicy.update(previous, "嗯，听你说。", null, 10L)

        assertEquals("烧水", next.currentActivity)
        assertEquals("看了一眼水壶", next.recentAction)
    }

    @Test
    fun `negated location does not change scene`() {
        val previous = InnerState(scene = "在房间里")
        val next = SceneContinuityPolicy.update(previous, "我不在外面，还是在房间里陪你", null, 10L)

        assertEquals("在房间里", next.scene)
    }

    @Test
    fun `clothing and posture persist when the next reply does not mention them`() {
        val previous = InnerState(
            physicalScene = SceneState(
                location = "家",
                room = "卧室",
                posture = "坐着",
                clothing = "睡衣",
                heldItem = "杯子",
                activity = "看书"
            )
        )

        val next = SceneContinuityPolicy.update(previous, "嗯，我在听。", "抬眼看向你", 20L)

        assertEquals("睡衣", next.effectiveSceneState().clothing)
        assertEquals("坐着", next.effectiveSceneState().posture)
        assertEquals("杯子", next.effectiveSceneState().heldItem)
    }

    @Test
    fun `explicit dressing transition updates clothing without teleporting`() {
        val previous = InnerState(
            physicalScene = SceneState(location = "家", room = "卧室", posture = "坐着", clothing = "睡衣")
        )

        val next = SceneContinuityPolicy.update(previous, "我换上外套，准备出门。", "起身把外套穿好", 30L)

        assertEquals("外套", next.effectiveSceneState().clothing)
        assertEquals("站着", next.effectiveSceneState().posture)
        assertEquals("家", next.effectiveSceneState().location)
    }
}
