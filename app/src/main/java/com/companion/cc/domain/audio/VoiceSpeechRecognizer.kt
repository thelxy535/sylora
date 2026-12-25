package com.companion.cc.domain.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Each turn owns its recognizer. Late callbacks from a destroyed service must never send a new turn. */
@Singleton
class VoiceSpeechRecognizer @Inject constructor(@ApplicationContext private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var completion: ((String?, String?) -> Unit)? = null
    private val timeout = Runnable { finish(null, "语音识别超时，请重试或改用文字") }
    private val listening = MutableStateFlow(false)
    private val result = MutableStateFlow<String?>(null)
    private val partial = MutableStateFlow<String?>(null)
    private val failure = MutableStateFlow<String?>(null)
    private val volume = MutableStateFlow(0f)
    private val ready = MutableStateFlow(false)
    val isListening = listening.asStateFlow()
    val recognitionResult = result.asStateFlow()
    val partialResult = partial.asStateFlow()
    val error = failure.asStateFlow()
    val volumeLevel = volume.asStateFlow()
    val isReady = ready.asStateFlow()

    fun startListening(language: String = "zh-CN", onDevice: Boolean = true, done: ((String?, String?) -> Unit)? = null) {
        cancelListening()
        failure.value = null
        completion = done
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finish(null, "未授予麦克风权限，可改用文字")
            return
        }
        try {
            // EXTRA_PREFER_OFFLINE is only a hint. Never create the default recognizer for offline sessions.
            val service = if (onDevice) {
                if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                    finish(null, "此设备没有可用的本机语音识别服务，请改用文字")
                    return
                }
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    finish(null, "未找到系统语音识别服务，请改用文字")
                    return
                }
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer = service
            listening.value = true
            service.setRecognitionListener(Listener(service))
            main.postDelayed(timeout, 45_000)
            service.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
        } catch (_: SecurityException) {
            finish(null, "无法使用麦克风，请检查录音权限")
        } catch (_: RuntimeException) {
            finish(null, "语音识别服务未能启动，请改用文字")
        }
    }

    fun stopListening() {
        val service = recognizer ?: return
        try {
            service.stopListening()
            endSpeech()
        } catch (_: RuntimeException) { finish(null, "语音识别中断，请重试") }
    }

    private fun endSpeech() {
        ready.value = false
        volume.value = 0f
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 10_000)
    }

    private inner class Listener(private val service: SpeechRecognizer) : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { if (recognizer === service) ready.value = true }
        override fun onBeginningOfSpeech() { if (recognizer === service) ready.value = true }
        override fun onRmsChanged(rmsdB: Float) {
            if (recognizer === service && rmsdB.isFinite()) volume.value = rmsdB.coerceIn(0f, 10f)
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onEndOfSpeech() { if (recognizer === service) endSpeech() }
        override fun onError(error: Int) {
            if (recognizer !== service) return
            finish(null, when (error) {
                SpeechRecognizer.ERROR_AUDIO -> "麦克风不可用，请检查是否被占用"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "未授予麦克风权限，可改用文字"
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没有听清，请再说一次"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别服务连接失败"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别服务正忙，请稍后重试"
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "语音服务不支持中文或缺少中文语音包"
                else -> "语音识别失败，请重试或改用文字"
            })
        }

        private fun best(bundle: Bundle?) = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        override fun onResults(results: Bundle?) {
            if (recognizer !== service) return
            val text = best(results)
            finish(text, if (text == null) "没有听清，请再说一次" else null)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (recognizer === service) partial.value = best(partialResults)
        }
    }

    private fun finish(text: String?, problem: String?) {
        val callback = completion
        cancelListening()
        result.value = text
        failure.value = problem
        callback?.invoke(text, problem)
    }

    fun cancelListening() {
        main.removeCallbacks(timeout)
        val service = recognizer
        recognizer = null
        completion = null
        listening.value = false
        ready.value = false
        result.value = null
        partial.value = null
        volume.value = 0f
        if (service != null) {
            try { service.cancel() } catch (_: RuntimeException) { /* Service disconnected. */ }
            try { service.destroy() } catch (_: RuntimeException) { /* Service disconnected. */ }
        }
    }

    fun destroy() = cancelListening()
    fun clearError() { failure.value = null }
    fun clearResult() { result.value = null }
}
