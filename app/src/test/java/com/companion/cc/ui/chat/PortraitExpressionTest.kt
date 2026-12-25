package com.companion.cc.ui.chat

import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortraitExpressionTest {
    @Test fun freshAssistantActionWinsOverTextAndDoesNotReplayOldOrUserCues() {
        val reply = Message("reply", "u", "c", MessageRole.ASSISTANT, "太好了", 5000L, action = "皱了皱眉")
        assertEquals(PortraitSlot.ANXIOUS, portraitCue(reply, 6000L))
        assertEquals(PortraitSlot.HAPPY, portraitCue(reply.copy(action = null), 6000L))
        assertEquals(PortraitSlot.TIRED, portraitCue(reply.copy(action = "打了个哈欠"), 6000L))
        assertNull(portraitCue(reply.copy(role = MessageRole.USER), 6000L))
        assertNull(portraitCue(reply, 90_000L))
        assertNull(portraitCue(reply, 3000L))
        assertNull(portraitCue(reply.copy(content = ""), 6000L))
        assertNull(portraitCue(reply.copy(content = "你开心吗？", action = "没有笑着回应"), 6000L))
        assertNull(portraitCue(reply.copy(origin = "system"), 6000L))
    }
    @Test fun replyingPrefersReplyArtThenMoodThenNeutral() {
        val idle = setOf(PortraitSlot.NEUTRAL, PortraitSlot.HAPPY)
        assertEquals(PortraitSlot.REPLYING, selectPortrait(Mood.EXCITED, true, idle + PortraitSlot.REPLYING))
        assertEquals(PortraitSlot.HAPPY, selectPortrait(Mood.EXCITED, true, idle))
        assertEquals(PortraitSlot.NEUTRAL, selectPortrait(Mood.ANXIOUS, true, idle))
        assertEquals(PortraitSlot.HAPPY, selectPortrait(Mood.CONTENT, false, idle + PortraitSlot.REPLYING))
    }

    @Test fun orphanedVariantsDoNotShowAStage() {
        assertNull(selectPortrait(Mood.ANXIOUS, true, setOf(PortraitSlot.ANXIOUS, PortraitSlot.REPLYING)))
    }
}
