package com.companion.cc.domain.audio

import com.companion.cc.domain.character.CharacterVoiceResolver
import com.companion.cc.domain.model.VoiceConfig
import org.junit.Assert.*
import org.junit.Test

class VoicePlaybackTest {
    @Test fun profilesRespectExplicitSettingsWithoutLeakingAnotherCharactersVoice() {
        val settings = VoiceConfig(0.85f, 1.15f, 0.65f, "local-zh")
        assertEquals(settings, CharacterVoiceResolver.resolve("muse", settings))
        val muse = CharacterVoiceResolver.resolve("muse", null)
        assertNull(muse.voiceId)
        assertNotEquals(muse, CharacterVoiceResolver.resolve("xiaocan", null))
        assertEquals(VoiceConfig(), CharacterVoiceResolver.resolve("other", VoiceConfig(Float.NaN, Float.POSITIVE_INFINITY, 3f, " ")))
    }

    @Test fun chunksPreferPunctuationAndKeepSurrogatePairsWhole() {
        val sentence = "字".repeat(73) + "。"
        assertEquals(sentence.length, speechBoundary(sentence + "很长".repeat(150), 0))
        val text = "字".repeat(99) + "\uD840\uDC00" + "甲".repeat(110)
        val first = speechBoundary(text, 0)
        assertEquals(99, first)
        val second = speechBoundary(text, first)
        assertEquals(text.length, speechBoundary(text, second))
    }

    @Test fun lipEnvelopeFollowsPlaybackNotSynthesisAndSkipsOtherOwners() {
        val signal = SpeechSignal("segment", "user", "muse")
        val envelope = SpeechEnvelope(rate = 1000, channels = 1)
        signal.envelope = envelope
        envelope.appendPcm16(ByteArray(100))
        envelope.appendPcm16(ByteArray(100) { if (it % 2 == 0) 0 else 32 })
        assertEquals(0f, signal.level("user", "muse", 300L))
        signal.position(300L)
        assertEquals(0f, signal.level("user", "muse", 301L))
        assertTrue(signal.level("user", "muse", 351L) > 0.5f)
        assertEquals(0f, signal.level("other", "muse", 351L))
        assertEquals(0f, signal.level("user", "other", 351L))
        assertEquals(0f, signal.level("user", "muse", 413L))
        signal.position(500L, audioFrame = 50)
        assertTrue(signal.level("user", "muse", 501L) > 0.5f)
    }

    @Test fun missingPcmUsesOnlyRealWordOnsets() {
        val signal = SpeechSignal("id", "user", "muse")
        signal.position(100L)
        assertEquals(0f, signal.level("user", "muse", 112L))
        signal.position(500L, 0)
        assertTrue(signal.level("user", "muse", 510L) > 0f)
        assertEquals(0f, signal.level("user", "muse", 850L))
    }
}
