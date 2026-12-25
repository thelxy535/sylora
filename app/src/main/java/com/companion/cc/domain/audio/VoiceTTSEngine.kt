package com.companion.cc.domain.audio

import android.content.Context
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.companion.cc.domain.character.CharacterVoiceResolver
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.VoiceConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Main-thread playback. Only PCM measurement runs on the synthesis callback thread. */
@Singleton
class VoiceTTSEngine @Inject constructor(@ApplicationContext private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var generation = 0L
    private var serial = 0L
    private val ready = MutableStateFlow(false)
    private val speaking = MutableStateFlow(false)
    private val failure = MutableStateFlow<String?>(null)
    private val installed = MutableStateFlow<List<Voice>>(emptyList())
    private val progress = MutableStateFlow<VoicePlayback?>(null)
    val isReady = ready.asStateFlow()
    val isSpeaking = speaking.asStateFlow()
    val error = failure.asStateFlow()
    internal val voices = installed.asStateFlow()
    internal val playback = progress.asStateFlow()

    private class Request(val text: String, val config: VoiceConfig, val message: Message?, val done: ((String?) -> Unit)?) {
        var from = 0
        var end = 0
    }
    private var request: Request? = null
    @Volatile private var segment: SpeechSignal? = null
    private val initTimeout = Runnable { initializationFailed() }
    private val playbackTimeout = Runnable { finish("语音播放超时，请检查系统朗读服务") }

    fun initialize() {
        if (tts != null) return
        failure.value = null
        val epoch = ++generation
        main.postDelayed(initTimeout, 12_000)
        try {
            tts = TextToSpeech(context) { status ->
                main.post {
                    if (generation != epoch) return@post
                    main.removeCallbacks(initTimeout)
                    val engine = tts
                    if (status != TextToSpeech.SUCCESS || engine == null) {
                        initializationFailed()
                        return@post
                    }
                    try {
                        installed.value = engine.voices.orEmpty().filter {
                            it.locale.language == Locale.CHINESE.language && !it.isNetworkConnectionRequired &&
                                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
                        }.sortedWith(compareByDescending<Voice> { it.locale.country == "CN" }.thenByDescending { it.quality }.thenBy { it.name })
                        if (installed.value.isEmpty()) {
                            initializationFailed("请在系统文字转语音设置中安装离线中文声音")
                            return@post
                        }
                        if (engine.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS) {
                            initializationFailed()
                            return@post
                        }
                        ready.value = true
                        request?.let { start(engine, it) }
                    } catch (_: RuntimeException) { initializationFailed() }
                }
            }
        } catch (_: RuntimeException) { initializationFailed() }
    }

    private fun initializationFailed(reason: String = "系统朗读服务不可用，请检查文字转语音设置") {
        release()
        finish(reason)
    }

    fun speak(text: String, pitch: Float = 1f, speed: Float = 1f) {
        play(text, VoiceConfig(pitch, speed))
    }

    internal fun play(text: String, config: VoiceConfig, message: Message? = null, done: ((String?) -> Unit)? = null) {
        stop()
        failure.value = null
        val content = text.trim()
        if (content.isEmpty()) {
            failure.value = "没有可以朗读的文字"
            done?.invoke(failure.value)
            return
        }
        val next = Request(content, CharacterVoiceResolver.resolve(message?.companionId.orEmpty(), config), message, done)
        request = next
        progress.value = VoicePlayback(message?.id, 0, content.length)
        val engine = tts
        if (ready.value && engine != null) start(engine, next) else initialize()
    }

    private fun start(engine: TextToSpeech, next: Request) {
        val config = next.config
        val voice = installed.value.firstOrNull { config.voiceId == null || it.name == config.voiceId }
        if (voice == null) {
            finish("该声音未安装，请重新选择离线声音")
            return
        }
        try {
            // Never use the engine default: it may require a network connection.
            if (engine.setVoice(voice) != TextToSpeech.SUCCESS || engine.voice?.name != voice.name ||
                engine.setPitch(config.pitch) != TextToSpeech.SUCCESS || engine.setSpeechRate(config.speed) != TextToSpeech.SUCCESS) {
                finish("系统无法使用所选声音，请重新选择")
                return
            }
            enqueue(engine, next)
        } catch (_: RuntimeException) { finish("系统朗读服务异常") }
    }

    private fun enqueue(engine: TextToSpeech, next: Request) {
        val id = (++serial).toString()
        val message = next.message
        next.end = speechBoundary(next.text, next.from)
        segment = SpeechSignal(id, message?.userId.orEmpty(), message?.companionId.orEmpty())
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, next.config.volume) }
        main.removeCallbacks(playbackTimeout)
        main.postDelayed(playbackTimeout, 90_000)
        try {
            if (engine.speak(next.text.substring(next.from, next.end), TextToSpeech.QUEUE_FLUSH, params, id) != TextToSpeech.SUCCESS) {
                finish("语音播放失败，请检查所选声音")
            }
        } catch (_: RuntimeException) { finish("系统朗读服务异常") }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onBeginSynthesis(id: String?, sampleRate: Int, audioFormat: Int, channelCount: Int) {
            val signal = segment ?: return
            if (id == signal.id && signal.user.isNotEmpty() && sampleRate > 0 && channelCount > 0 && audioFormat == AudioFormat.ENCODING_PCM_16BIT) {
                signal.envelope = SpeechEnvelope(sampleRate, channelCount)
            }
        }

        override fun onAudioAvailable(id: String?, audio: ByteArray?) {
            val signal = segment ?: return
            if (signal.id == id && audio != null) signal.envelope?.appendPcm16(audio)
        }

        override fun onStart(id: String?) = dispatch(id) { next, signal ->
            speaking.value = true
            val now = SystemClock.elapsedRealtime()
            signal.position(now)
            if (signal.user.isNotEmpty()) PortraitSpeech.current = signal
            progress.value = VoicePlayback(next.message?.id, next.from, next.text.length, progress.value?.startedAt ?: now)
        }

        override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) = dispatch(id) { next, signal ->
            signal.position(SystemClock.elapsedRealtime(), frame)
            val old = progress.value ?: return@dispatch
            val offset = next.from + start.coerceIn(0, next.end - next.from)
            if (offset > old.offset) progress.value = old.copy(offset = offset)
        }

        override fun onDone(id: String?) = dispatch(id) { next, signal ->
            if (PortraitSpeech.current === signal) PortraitSpeech.current = null
            next.from = next.end
            val engine = tts
            if (next.end == next.text.length || engine == null) finish(null) else enqueue(engine, next)
        }

        @Deprecated("Android requires this callback for legacy engines")
        override fun onError(id: String?) = playbackError(id)
        override fun onError(id: String?, errorCode: Int) = playbackError(id)
        private fun playbackError(id: String?) = dispatch(id) { _, _ -> finish("语音播放失败，请检查所选声音") }
        override fun onStop(id: String?, interrupted: Boolean) = dispatch(id) { _, _ -> finish("系统中断了朗读") }
    }

    private fun dispatch(id: String?, event: (Request, SpeechSignal) -> Unit) {
        main.post {
            val signal = segment ?: return@post
            val current = request ?: return@post
            if (signal.id == id) event(current, signal)
        }
    }

    private fun finish(reason: String?) {
        val done = request?.done
        reset(stopEngine = reason != null)
        failure.value = reason
        done?.invoke(reason)
    }

    private fun reset(stopEngine: Boolean) {
        main.removeCallbacks(playbackTimeout)
        if (PortraitSpeech.current === segment) PortraitSpeech.current = null
        segment = null
        val playing = request != null
        request = null
        speaking.value = false
        progress.value = null
        if (playing && stopEngine) try { tts?.stop() } catch (_: IllegalStateException) { /* Service disconnected. */ }
    }

    fun stop() = reset(stopEngine = true)
    fun clearError() { failure.value = null }

    private fun release() {
        ++generation
        main.removeCallbacks(initTimeout)
        ready.value = false
        installed.value = emptyList()
        val old = tts
        tts = null
        try { old?.shutdown() } catch (_: IllegalStateException) { /* Service disconnected. */ }
    }

    fun shutdown() {
        stop()
        release()
    }
}
