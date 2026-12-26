package com.companion.cc.domain.character

import com.companion.cc.domain.model.VoiceConfig

/** Explicit character settings win. Built-ins get a stable profile even with just one installed voice. */
object CharacterVoiceResolver {
    const val DEFAULT_PITCH = 1.0f
    const val DEFAULT_SPEED = 1.0f

    private const val MIN = 0.5f
    private const val MAX = 2.0f

    fun pitch(config: VoiceConfig?): Float = config?.pitch?.takeIf { it.isFinite() }?.coerceIn(MIN, MAX) ?: DEFAULT_PITCH

    fun speed(config: VoiceConfig?): Float = config?.speed?.takeIf { it.isFinite() }?.coerceIn(MIN, MAX) ?: DEFAULT_SPEED

    fun resolve(characterId: String, config: VoiceConfig?): VoiceConfig {
        if (config != null) return config.copy(
            pitch = pitch(config), speed = speed(config),
            volume = config.volume.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f,
            voiceId = config.voiceId?.takeIf { it.isNotBlank() }
        )
        val seed = characterId.hashCode() and Int.MAX_VALUE
        return VoiceConfig(pitch = 0.88f + (seed % 13) * 0.02f, speed = 0.92f + (seed / 13 % 9) * 0.02f)
    }
}
