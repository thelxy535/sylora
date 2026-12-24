package com.companion.cc.ui.chat

import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.model.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortraitExpressionTest {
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
