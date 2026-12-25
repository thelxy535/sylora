package com.companion.cc.domain.audio

import kotlin.math.sqrt

/** Text offsets are UTF-16, matching Android's onRangeStart. No invented duration for engines without timing. */
internal data class VoicePlayback(val messageId: String?, val offset: Int, val length: Int, val startedAt: Long? = null) {
    val fraction: Float get() = offset.toFloat() / length
}

internal fun speechBoundary(text: String, from: Int): Int {
    val limit = minOf(from + 100, text.length)
    if (limit == text.length) return limit
    for (i in limit - 1 downTo from + 20) {
        if (text[i] in "。！？；.!?;\n") return i + 1
    }
    return if (text[limit].isLowSurrogate()) limit - 1 else limit
}

/** Only amplitudes are kept. Synthesis callbacks can lead audible playback by several seconds. */
internal class SpeechEnvelope(private val rate: Int, channels: Int) {
    private val samplesPerWindow = (rate / 20 * channels).coerceAtLeast(1)
    private val energy = FloatArray(1800) // up to 90 seconds per chunk
    private var written = 0
    private var count = 0
    private var sum = 0.0

    @Synchronized fun appendPcm16(bytes: ByteArray) {
        var i = 0
        while (i + 1 < bytes.size && written < energy.size) {
            val sample = ((bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)) / 32768.0
            sum += sample * sample
            if (++count == samplesPerWindow) {
                energy[written++] = ((sqrt(sum / count) - 0.008) * 6.0).toFloat().coerceIn(0f, 1f)
                count = 0
                sum = 0.0
            }
            i += 2
        }
    }

    @Synchronized fun level(frame: Int, elapsedMs: Long): Float {
        val index = ((frame.toLong() * 1000 / rate + elapsedMs) / 50).toInt()
        return if (index in 0 until written) energy[index] else 0f
    }
}

internal class SpeechSignal(val id: String, val user: String, val character: String) {
    @Volatile var envelope: SpeechEnvelope? = null
    @Volatile private var frame = 0
    @Volatile private var anchor = -1L
    @Volatile private var hasRange = false

    fun position(now: Long, audioFrame: Int? = null) {
        frame = audioFrame?.coerceAtLeast(0) ?: 0
        hasRange = audioFrame != null
        anchor = now
    }

    fun level(userId: String, characterId: String, now: Long): Float {
        if (user != userId || character != characterId || anchor < 0) return 0f
        val elapsed = (now - anchor).coerceAtLeast(0)
        // Engines with range callbacks but no PCM can still mark the onset of a spoken word.
        return envelope?.level(frame, elapsed) ?: if (hasRange && elapsed < 130L) 0.48f else 0f
    }
}

/** Read directly by the renderer at its own frame rate; never triggers recomposition. */
internal object PortraitSpeech {
    @Volatile var current: SpeechSignal? = null
}
