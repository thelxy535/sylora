package com.companion.cc.ui.voice

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.theme.Outfit
import com.companion.cc.data.theme.PortraitAlbum
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.data.theme.Wardrobe
import com.companion.cc.domain.audio.VoiceSpeechRecognizer
import com.companion.cc.domain.audio.VoiceTTSEngine
import com.companion.cc.domain.manager.VoiceManager
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.ui.chat.ChatViewModel
import com.companion.cc.ui.chat.ScenePeriod
import com.companion.cc.ui.chat.stageAvatar
import com.companion.cc.ui.chat.stageFiles
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class ChatVoiceTest {
    private class Call(scope: CoroutineScope) {
        val recognizer = mock<VoiceSpeechRecognizer>()
        val tts = mock<VoiceTTSEngine>()
        val loading = MutableStateFlow(false)
        val owner = MutableStateFlow("user")
        val manager = VoiceManager(recognizer, tts, mock<SettingsManager> {
            on { localModelIdFlow } doReturn flowOf("local")
        })
        val vm = mock<ChatViewModel> {
            on { voiceManager } doReturn manager
            on { owner } doReturn this@Call.owner
            on { currentCharacter } doReturn MutableStateFlow(ChatCharacter.BuiltIn("muse", "缪斯", null, ""))
            on { characterMissing } doReturn MutableStateFlow(false)
            on { failedDraft } doReturn MutableStateFlow(null)
            on { isLoading } doReturn loading
            on { sendMessage(eq("muse"), any(), isNull()) } doAnswer { loading.value = true; true }
        }
        var draft = ""
        val voice = ChatVoice(vm, "user", "muse", scope) { draft = it }
        val reply = Message("answer", "user", "muse", MessageRole.ASSISTANT, "你好", 1000L)

        init {
            voice.resume()
            voice.modeChanged(true)
        }

        fun begin() {
            voice.request(device = true)
            voice.permission(true)
            voice.listen()
        }

        fun result(): (String?, String?) -> Unit {
            val callback = argumentCaptor<(String?, String?) -> Unit>()
            verify(recognizer).startListening(any(), eq(true), callback.capture())
            return callback.firstValue
        }
    }

    @Test fun localModeRejectsNetworkAndDenialNeverStartsRecording() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.voice.request(device = false)
        assertEquals(VoiceStep.Setup, c.voice.step)
        c.voice.request(device = true)
        c.voice.permission(false)
        assertEquals(VoiceStep.Error, c.voice.step)
        verify(c.recognizer, never()).startListening(any(), any(), anyOrNull())
    }

    @Test fun mutedSessionSkipsSpeechAndCallPermissionsUntilTheCharacterVoiceIsRestored() = runTest {
        val c = Call(this)
        val saved = VoiceConfig(pitch = 1.2f, speed = 0.9f, volume = 0.6f, voiceId = "offline-cn")
        c.voice.openVoice()
        c.voice.apply(saved.copy(volume = 0f))
        c.manager.onReply(c.reply, saved, true)
        verify(c.tts, never()).play(any(), any(), anyOrNull(), anyOrNull())
        c.voice.openCall()
        c.voice.request(device = true)
        assertEquals(VoiceStep.Error, c.voice.step)
        verify(c.recognizer, never()).startListening(any(), any(), anyOrNull())
        c.voice.openVoice()
        c.voice.apply(null)
        c.manager.onReply(c.reply, saved, true)
        verify(c.tts).play(eq(c.reply.content), eq(saved), eq(c.reply), isNull())
    }

    @Test fun dictationFillsDraftWithoutSendingAndStaleCallbacksAreIgnored() = runTest {
        val c = Call(this)
        c.voice.toggleInput()
        c.begin()
        val final = c.result()
        final("明天见", null)
        final("重复", null)
        assertEquals("明天见", c.draft)
        verify(c.vm, never()).sendMessage(any(), any(), anyOrNull())
    }

    @Test fun onlyMatchingCommittedReplySpeaksOnceAndInterruptionReopensMic() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.begin()
        val final = c.result()
        final("你好", null)
        final("重复", null)
        verify(c.vm).sendMessage("muse", "你好", null)
        c.manager.onReply(c.reply.copy(userId = "other"), null, true)
        c.manager.onReply(c.reply.copy(companionId = "other"), null, true)
        verify(c.tts, never()).play(any(), any(), anyOrNull(), anyOrNull())
        c.manager.onReply(c.reply, null, true)
        c.manager.onReply(c.reply, null, true)
        verify(c.tts).play(eq("你好"), any(), eq(c.reply), any())
        c.loading.value = false
        c.voice.nextTurn()
        testScheduler.runCurrent()
        assertEquals(VoiceStep.Listening, c.voice.step)
        verify(c.recognizer, times(2)).startListening(any(), eq(true), any())
        c.voice.pause(permissionPrompt = false)
        assertEquals(VoicePanel.Closed, c.voice.panel)
        assertNull(c.manager.foreground)
    }

    @Test fun endingWhileWaitingStopsTheTurnAndSuppressesLateAutoPlayback() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.begin()
        c.result()("你好", null)
        c.voice.close()
        verify(c.vm).stopSending()
        c.manager.onReply(c.reply, null, true)
        verify(c.tts, never()).play(any(), any(), anyOrNull(), anyOrNull())
        c.loading.value = false
    }

    @Test fun changedOwnerAndRecognitionErrorsCannotSend() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.begin()
        val final = c.result()
        c.owner.value = "other"
        final("不能发送", null)
        c.owner.value = "user"
        final(null, "没有听清")
        assertEquals(VoiceStep.Error, c.voice.step)
        verify(c.vm, never()).sendMessage(any(), any(), anyOrNull())
    }

    @Test fun wardrobeReplacesBothModelAndExpressionSetUntilDeselected() {
        val slots = mapOf(PortraitSlot.NEUTRAL to File("idle"), PortraitSlot.HAPPY to File("happy"))
        val wardrobe = Wardrobe(mapOf(Outfit.FORMAL to File("formal")), Outfit.FORMAL)
        val album = PortraitAlbum(slots, true, 1, File("avatar"), true, wardrobe)
        assertNull(album.stageAvatar)
        assertEquals(mapOf(PortraitSlot.NEUTRAL to File("formal")), album.stageFiles)
        val restored = album.copy(wardrobe = wardrobe.copy(active = null))
        assertEquals(album.avatar, restored.stageAvatar)
        assertEquals(slots, restored.stageFiles)
        assertNull(restored.copy(useAvatar = false).stageAvatar)
    }

    @Test fun playbackFailureAndFailedGenerationReturnToTextWithoutReopeningMic() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.begin()
        c.result()("你好", null)
        c.manager.onReply(c.reply, null, false)
        val complete = argumentCaptor<(String?) -> Unit>()
        verify(c.tts).play(any(), any(), eq(c.reply), complete.capture())
        complete.firstValue("没有本机声音")
        assertEquals(VoiceStep.Error, c.voice.step)
        assertEquals("你好", c.voice.reply)
        c.loading.value = false
        verify(c.recognizer).startListening(any(), any(), any())
        val failed = Call(this)
        failed.voice.openCall()
        failed.begin()
        failed.result()("你好", null)
        failed.loading.value = false
        testScheduler.runCurrent()
        assertEquals(VoiceStep.Error, failed.voice.step)
        verify(failed.tts, never()).play(any(), any(), anyOrNull(), anyOrNull())
    }

    @Test fun playbackCompletionStartsNextTurnOnlyAfterChatFinishes() = runTest {
        val c = Call(this)
        c.voice.openCall()
        c.begin()
        c.result()("你好", null)
        c.manager.onReply(c.reply, null, false)
        val complete = argumentCaptor<(String?) -> Unit>()
        verify(c.tts).play(any(), any(), eq(c.reply), complete.capture())
        complete.firstValue(null)
        testScheduler.runCurrent()
        assertEquals(VoiceStep.Resuming, c.voice.step)
        c.loading.value = false
        testScheduler.runCurrent()
        assertEquals(VoiceStep.Listening, c.voice.step)
        verify(c.recognizer, times(2)).startListening(any(), eq(true), any())
    }

    @Test fun sceneBoundariesIncludeOvernightHours() {
        assertEquals(ScenePeriod.Night, ScenePeriod.at(4))
        assertEquals(ScenePeriod.Dawn, ScenePeriod.at(5))
        assertEquals(ScenePeriod.Day, ScenePeriod.at(9))
        assertEquals(ScenePeriod.Sunset, ScenePeriod.at(17))
        assertEquals(ScenePeriod.Night, ScenePeriod.at(20))
        assertEquals(ScenePeriod.Night, ScenePeriod.at(0))
    }
}
