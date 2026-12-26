package com.companion.cc.ui.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.companion.cc.domain.character.CharacterVoiceResolver
import com.companion.cc.domain.manager.VoiceManager
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.ui.chat.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class VoicePanel { Closed, Settings, Dictation, Call }
internal enum class VoiceStep { Setup, Permission, Start, Listening, Waiting, Speaking, Resuming, Error }

/** Foreground, half-duplex turns. Only a final recognition result can enter the normal chat send path. */
internal class ChatVoice(
    private val viewModel: ChatViewModel,
    private val owner: String,
    private val character: String,
    private val scope: CoroutineScope,
    private val dictate: (String) -> Unit
) : VoiceManager.Foreground {
    val manager = viewModel.voiceManager
    var panel by mutableStateOf(VoicePanel.Closed)
        private set
    var step by mutableStateOf(VoiceStep.Setup)
        private set
    var localOnly by mutableStateOf<Boolean?>(null)
        private set
    var onDevice by mutableStateOf(true)
        private set
    var transcript by mutableStateOf("")
        private set
    var reply by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var resumed by mutableStateOf(false)
        private set
    private var override: VoiceConfig? = null
    private var awaiting: Job? = null
    private var interrupted: Job? = null
    private val active get() = resumed && manager.foreground === this && viewModel.owner.value == owner &&
        viewModel.currentCharacter.value?.id == character && !viewModel.characterMissing.value
    val config get() = CharacterVoiceResolver.resolve(character, override ?: viewModel.characterVoice)

    fun modeChanged(local: Boolean) {
        if (localOnly != null && localOnly != local) close()
        localOnly = local
        if (local) onDevice = true
    }

    fun resume() {
        manager.foreground = this
        resumed = true
    }

    override fun leave() {
        resumed = false
        close()
    }

    fun pause(permissionPrompt: Boolean) {
        resumed = false
        if (manager.foreground === this && !(permissionPrompt && step == VoiceStep.Permission)) manager.foreground = null
    }

    fun close() {
        if (step == VoiceStep.Waiting && viewModel.owner.value == owner && viewModel.currentCharacter.value?.id == character) {
            interrupted = scope.launch { viewModel.isLoading.first { !it } }
            viewModel.stopSending()
        }
        awaiting?.cancel()
        awaiting = null
        if (manager.foreground === this) {
            manager.cancelVoiceInput()
            manager.stopSpeaking()
            manager.clearErrors()
        }
        transcript = ""
        reply = ""
        error = null
        step = VoiceStep.Setup
        panel = VoicePanel.Closed
    }

    private fun show(next: VoicePanel) {
        if (!active) return
        close()
        onDevice = true
        panel = next
    }

    fun toggleInput() {
        if (panel == VoicePanel.Dictation && step == VoiceStep.Listening) manager.stopVoiceInput()
        else show(VoicePanel.Dictation)
    }
    fun openCall() = show(VoicePanel.Call)
    fun openVoice() = show(VoicePanel.Settings)
    fun apply(config: VoiceConfig?) {
        override = config
        close()
    }

    fun request(device: Boolean) {
        if (!active || localOnly == null || !device && localOnly != false) return
        if (panel == VoicePanel.Call && config.volume == 0f) {
            fail("角色音量为零，请在角色声音中调整。")
            return
        }
        onDevice = device
        error = null
        step = VoiceStep.Permission
    }

    fun permission(granted: Boolean) {
        if (step != VoiceStep.Permission) return
        if (granted) step = VoiceStep.Start else fail("需要麦克风权限。可在系统应用设置中允许录音，或改用文字。")
    }

    private fun fail(reason: String) {
        error = reason
        step = VoiceStep.Error
    }

    fun listen() {
        if (!active || !onDevice && localOnly != false) {
            close()
            return
        }
        if (panel == VoicePanel.Call && (viewModel.failedDraft.value != null || viewModel.isLoading.value)) {
            fail("请先回到聊天，等待当前回复完成或处理未发送的消息。")
            return
        }
        manager.stopSpeaking()
        manager.clearErrors()
        step = VoiceStep.Listening
        manager.speechRecognizer.startListening(onDevice = onDevice) { text, problem ->
            if (!active || step != VoiceStep.Listening) return@startListening
            manager.clearRecognitionResult()
            if (text == null) {
                fail(problem ?: "没有听清，请重试")
            } else if (panel == VoicePanel.Dictation) {
                dictate(text)
                close()
            } else {
                transcript = text
                reply = ""
                send(text)
            }
        }
    }

    private fun send(text: String) {
        step = VoiceStep.Waiting
        if (viewModel.isLoading.value || !viewModel.sendMessage(character, text)) {
            fail("未能发送，请回到聊天检查当前对话。")
            return
        }
        // A synchronous reply may have committed inside sendMessage. Never infer a reply from the last Room row.
        if (step == VoiceStep.Waiting) awaiting = scope.launch {
            viewModel.isLoading.first { !it }
            if (step == VoiceStep.Waiting && active) fail("没有收到回复，请回到聊天检查或重试。")
        }
    }

    private fun owned(message: Message) = message.userId == owner && message.companionId == character &&
        message.role == MessageRole.ASSISTANT && message.content.isNotBlank()

    override fun committed(message: Message, config: VoiceConfig?, autoPlay: Boolean) {
        if (!active || !owned(message)) return
        if (interrupted?.isActive == true) return
        if (panel == VoicePanel.Call && step == VoiceStep.Waiting) {
            awaiting?.cancel()
            awaiting = null
            reply = message.content
            step = VoiceStep.Speaking
            val selected = CharacterVoiceResolver.resolve(character, override ?: config)
            if (selected.volume == 0f) {
                fail("角色音量为零，请在角色声音中调整。")
                return
            }
            manager.ttsEngine.play(message.content, selected, message) { problem ->
                if (!active || step != VoiceStep.Speaking) return@play
                if (problem != null) fail(problem) else nextTurn()
            }
        } else if (autoPlay && panel == VoicePanel.Closed) {
            val selected = CharacterVoiceResolver.resolve(character, override ?: config)
            if (selected.volume > 0f) manager.ttsEngine.play(message.content, selected, message)
        }
    }

    fun nextTurn() {
        manager.stopSpeaking()
        step = VoiceStep.Resuming
        // Sending can still be finishing post-commit work (notifications, memory) when playback ends.
        awaiting = scope.launch {
            viewModel.isLoading.first { !it }
            if (active && step == VoiceStep.Resuming && panel == VoicePanel.Call) listen()
        }
    }

    fun play(message: Message) {
        if (!active || !owned(message) || panel != VoicePanel.Closed) return
        if (manager.ttsEngine.playback.value?.messageId == message.id) {
            manager.stopSpeaking()
            return
        }
        val selected = config
        if (selected.volume == 0f) openVoice() else manager.ttsEngine.play(message.content, selected, message)
    }
}

@Composable
internal fun rememberChatVoice(
    viewModel: ChatViewModel,
    owner: String,
    companionId: String,
    name: String,
    onDictation: (String) -> Unit
): ChatVoice = key(viewModel, owner, companionId) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onDictation)
    val voice = remember { ChatVoice(viewModel, owner, companionId, scope) { latest(it) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), voice::permission)
    DisposableEffect(voice, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> voice.resume()
                Lifecycle.Event.ON_PAUSE -> voice.pause(permissionPrompt = true)
                Lifecycle.Event.ON_STOP -> voice.pause(permissionPrompt = false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            voice.pause(permissionPrompt = false)
        }
    }
    LaunchedEffect(voice) { voice.manager.localOnly.collect(voice::modeChanged) }
    LaunchedEffect(voice.step) {
        if (voice.step == VoiceStep.Permission) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) voice.permission(true)
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(voice.step, voice.resumed) {
        if (voice.resumed && voice.step == VoiceStep.Start) voice.listen()
    }
    when (voice.panel) {
        VoicePanel.Closed -> Unit
        VoicePanel.Settings -> ChatVoiceSettings(voice.config, voice::apply, voice::close)
        VoicePanel.Dictation, VoicePanel.Call -> VoiceDialog(voice, name)
    }
    voice
}
