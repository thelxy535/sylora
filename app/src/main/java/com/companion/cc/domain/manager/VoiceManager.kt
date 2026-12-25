package com.companion.cc.domain.manager

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.audio.VoiceSpeechRecognizer
import com.companion.cc.domain.audio.VoiceTTSEngine
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.VoiceConfig
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** One foreground chat may use the microphone and speaker. A background commit must stay silent. */
@Singleton
class VoiceManager @Inject constructor(
    internal val speechRecognizer: VoiceSpeechRecognizer,
    internal val ttsEngine: VoiceTTSEngine,
    settings: SettingsManager
) {
    val isSpeaking = ttsEngine.isSpeaking
    val ttsReady = ttsEngine.isReady
    val ttsError = ttsEngine.error
    val isListening = speechRecognizer.isListening
    val recognitionResult = speechRecognizer.recognitionResult
    val sttError = speechRecognizer.error
    val volumeLevel = speechRecognizer.volumeLevel
    internal val localOnly = settings.localModelIdFlow.map { it != null }.catch { cause ->
        if (cause is IOException) emit(true) else throw cause
    }

    internal interface Foreground {
        fun committed(message: Message, config: VoiceConfig?, autoPlay: Boolean)
        fun leave()
    }

    internal var foreground: Foreground? = null
        set(value) {
            if (field === value) return
            field?.leave()
            field = value
        }

    fun onReply(message: Message, config: VoiceConfig?, autoPlay: Boolean) {
        foreground?.committed(message, config, autoPlay)
    }

    fun initialize() = ttsEngine.initialize()
    fun startVoiceInput() {
        stopSpeaking()
        speechRecognizer.startListening()
    }
    fun stopVoiceInput() = speechRecognizer.stopListening()
    fun cancelVoiceInput() = speechRecognizer.cancelListening()
    fun speak(text: String, pitch: Float = 1f, speed: Float = 1f) {
        cancelVoiceInput()
        ttsEngine.speak(text, pitch, speed)
    }
    fun stopSpeaking() = ttsEngine.stop()
    fun clearRecognitionResult() = speechRecognizer.clearResult()
    fun clearErrors() {
        ttsEngine.clearError()
        speechRecognizer.clearError()
    }
    fun destroy() {
        foreground = null
        speechRecognizer.destroy()
        ttsEngine.shutdown()
    }
}
