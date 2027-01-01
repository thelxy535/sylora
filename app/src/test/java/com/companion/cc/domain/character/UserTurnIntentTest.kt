package com.companion.cc.domain.character

import com.companion.cc.domain.character.UserTurnIntent.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserTurnIntentTest {

    @Test
    fun `a closing turn is told apart from reported or negated speech`() {
        assertEquals(Intent.STOP, UserTurnIntent.of("别问了，我现在什么都不想说。"))
        assertEquals(Intent.STOP, UserTurnIntent.of("到此为止吧"))
        // Somebody else's words never close the user's own turn.
        assertEquals(Intent.OTHER, UserTurnIntent.of("他说别问了"))
        assertEquals(Intent.OTHER, UserTurnIntent.of("我不是不想聊天，只是今天话少"))
    }

    @Test
    fun `listening and advice requests are separated`() {
        assertEquals(Intent.LISTEN, UserTurnIntent.of("听我说完，我今天特别委屈"))
        assertEquals(Intent.LISTEN, UserTurnIntent.of("你别给我建议，听着就好"))
        assertEquals(Intent.HELP, UserTurnIntent.of("这件事我该怎么办才好"))
        assertEquals(Intent.CORRECTION, UserTurnIntent.of("你误会我了，我说的不是这个意思"))
        assertEquals(Intent.CORRECTION, UserTurnIntent.of("你记错了，我从来没养过猫"))
        assertEquals(Intent.SWITCH, UserTurnIntent.of("换个话题吧"))
        assertEquals(Intent.GREETING, UserTurnIntent.of("晚上好"))
    }

    @Test
    fun `a listening request outlives one reply and then fades`() {
        assertEquals(3, UserTurnIntent.nextListeningTurns(Intent.LISTEN, continuing = false, previous = 0))
        assertEquals(2, UserTurnIntent.nextListeningTurns(Intent.OTHER, continuing = true, previous = 3))
        assertEquals(0, UserTurnIntent.nextListeningTurns(Intent.OTHER, continuing = false, previous = 3))
        assertEquals(0, UserTurnIntent.nextListeningTurns(Intent.STOP, continuing = true, previous = 3))
        assertTrue(UserTurnIntent.listeningNow(Intent.LISTEN, continuing = false, listeningTurns = 0))
        assertTrue(UserTurnIntent.listeningNow(Intent.OTHER, continuing = true, listeningTurns = 2))
        assertFalse(UserTurnIntent.listeningNow(Intent.OTHER, continuing = false, listeningTurns = 2))
    }

    @Test
    fun `question permission is withdrawn where the turn is an answer or a request to stop`() {
        assertFalse(UserTurnIntent.holdsQuestions(Intent.OTHER, continuing = true, short = false, listening = false))
        assertTrue(UserTurnIntent.holdsQuestions(Intent.OTHER, continuing = true, short = true, listening = false))
        assertTrue(UserTurnIntent.holdsQuestions(Intent.OTHER, continuing = true, short = false, listening = true))
        assertTrue(UserTurnIntent.holdsQuestions(Intent.STOP, continuing = false, short = false, listening = false))
        assertTrue(UserTurnIntent.holdsQuestions(Intent.LISTEN, continuing = false, short = false, listening = false))
        assertFalse(UserTurnIntent.holdsQuestions(Intent.SWITCH, continuing = true, short = true, listening = false))
    }

    @Test
    fun `a closed or retracted turn does not reopen old facts`() {
        assertTrue(UserTurnIntent.holdsRecall(Intent.STOP))
        assertTrue(UserTurnIntent.holdsRecall(Intent.CORRECTION))
        assertFalse(UserTurnIntent.holdsRecall(Intent.OTHER))
        assertFalse(UserTurnIntent.holdsRecall(Intent.LISTEN))
    }

    @Test
    fun `built-in wording exists only for the intents that change how a turn ends`() {
        assertTrue(UserTurnIntent.guidance(Intent.STOP).contains("不追问"))
        assertTrue(UserTurnIntent.guidance(Intent.LISTEN).contains("不给方案"))
        assertTrue(UserTurnIntent.guidance(Intent.HELP).contains("具体可行的选择"))
        assertTrue(UserTurnIntent.guidance(Intent.CORRECTION).contains("撤回"))
        assertEquals("", UserTurnIntent.guidance(Intent.OTHER))
    }

    @Test
    fun `short acknowledgements are recognised without swallowing real replies`() {
        assertTrue(UserTurnIntent.shortResponse("嗯"))
        assertTrue(UserTurnIntent.shortResponse("好的。"))
        assertFalse(UserTurnIntent.shortResponse("嗯嗯，然后呢"))
    }
}
