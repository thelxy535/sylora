package com.companion.cc.data.local.inference

import com.companion.cc.domain.inference.InferenceMessage
import com.companion.cc.domain.inference.LocalGenerationOptions
import com.companion.cc.domain.inference.LocalInferenceEngine
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One model and at most one bounded prompt cache. Each collection gets a new sampler. */
class LlamaCppInferenceEngine @Inject constructor() : LocalInferenceEngine {
    private val operationMutex = Mutex()
    private var handle = 0L
    private val tokenCounts = IntArray(3)

    // Native token counts, not the number of UTF-8 chunks delivered downstream.
    internal data class TokenCounts(val prompt: Int, val reused: Int, val generated: Int)

    internal suspend fun lastTokenCounts() = operationMutex.withLock {
        TokenCounts(tokenCounts[0], tokenCounts[1], tokenCounts[2])
    }

    override fun stream(
        modelPath: String,
        messages: List<InferenceMessage>,
        options: LocalGenerationOptions
    ): Flow<String> = flow<String> {
        require(modelPath.isNotBlank() && '\u0000' !in modelPath) { "请先选择有效的本地模型文件。" }
        require(messages.any { it.role == "user" }) { "请先输入要发送的消息。" }
        require(options.contextSize > 0 && options.maxTokens > 0) { "请设置有效的上下文长度和回复长度。" }
        require(options.temperature.isFinite() && options.temperature >= 0f && options.topP in 0f..1f &&
            options.frequencyPenalty.isFinite() && options.presencePenalty.isFinite()
        ) { "本地模型的采样参数无效，请检查生成设置。" }

        operationMutex.withLock {
            if (handle == 0L) {
                handle = try {
                    NativeLlama.create()
                } catch (e: LinkageError) {
                    throw IllegalStateException("无法加载本地推理库，请安装适合此设备的完整应用或切换到在线模式。", e)
                }
            }
            var completed = false
            try {
                coroutineScope {
                    // A sibling can signal llama.cpp even while this thread is inside load/decode.
                    // This scope joins it before finish resets the flag or unload can free the handle.
                    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            NativeLlama.cancel(handle)
                        }
                    }
                    try {
                        ensureActive()
                        val chat = Array(messages.size * 2) { i ->
                            val message = messages[i / 2]
                            val field = if (i % 2 == 0) message.role else message.content
                            require('\u0000' !in field) { "消息含有空字符，请删除后重试。" }
                            field.encodeToByteArray()
                        }
                        NativeLlama.begin(
                            handle, modelPath.encodeToByteArray(), chat, options.contextSize,
                            options.maxTokens, options.temperature, options.topP,
                            options.frequencyPenalty, options.presencePenalty
                        )
                        emitPieces(handle)
                    } finally {
                        cancellation.cancel()
                    }
                }
                // The watcher also signals cancel on normal cleanup. Only a successful,
                // joined scope can commit its decoded prefix for the next collection.
                completed = true
            } finally {
                NativeLlama.finish(handle, completed, tokenCounts)
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun unload() = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            if (handle != 0L) {
                NativeLlama.destroy(handle)
                handle = 0L
                tokenCounts.fill(0)
            }
        }
    }
}

// Token boundaries need not be UTF-8 boundaries. Keep the undecoded suffix for the next piece
// and replace malformed model output (including a truncated final scalar) only at decode time.
private suspend fun FlowCollector<String>.emitPieces(handle: Long) {
    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
    var bytes = ByteBuffer.allocate(128)
    var chars = CharBuffer.allocate(bytes.capacity())
    while (true) {
        currentCoroutineContext().ensureActive()
        val piece = NativeLlama.next(handle)
        currentCoroutineContext().ensureActive()
        if (piece != null) {
            if (piece.size > bytes.remaining()) {
                val larger = ByteBuffer.allocate(bytes.position() + piece.size)
                bytes.flip()
                bytes = larger.put(bytes)
                chars = CharBuffer.allocate(bytes.capacity())
            }
            bytes.put(piece)
        }
        bytes.flip()
        chars.clear()
        decoder.decode(bytes, chars, piece == null)
        bytes.compact()
        chars.flip()
        if (chars.hasRemaining()) emit(chars.toString())
        if (piece == null) return
    }
}

// Use standard UTF-8 rather than JNI's modified UTF-8 (notably for supplementary characters).
private object NativeLlama {
    init {
        System.loadLibrary("sylora_llama")
    }

    external fun create(): Long
    external fun begin(
        handle: Long, path: ByteArray, chat: Array<ByteArray>, contextSize: Int,
        maxTokens: Int, temperature: Float, topP: Float, frequencyPenalty: Float, presencePenalty: Float
    )
    external fun next(handle: Long): ByteArray?
    external fun cancel(handle: Long)
    external fun finish(handle: Long, completed: Boolean, counts: IntArray)
    external fun destroy(handle: Long)
}
