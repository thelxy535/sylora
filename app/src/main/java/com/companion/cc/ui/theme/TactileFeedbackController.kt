package com.companion.cc.ui.theme

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/** Device-aware tactile output. System settings and hardware always remain authoritative. */
class TactileFeedbackController(private val context: Context) {
    private val vibrator: Vibrator?
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    @Suppress("DEPRECATION")
    private val systemEnabled: Boolean
        get() = Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

    private val powerSave: Boolean
        get() = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    internal fun capabilityMessage(preference: TactileIntensityPreference, effectTier: GlassEffectTier) =
        tactileCapabilityMessage(vibrator?.hasVibrator() == true, systemEnabled, powerSave, preference, effectTier)

    @Suppress("DEPRECATION")
    fun perform(
        gesture: TactileGesture,
        preference: TactileIntensityPreference,
        effectTier: GlassEffectTier
    ): Boolean {
        if (preference == TactileIntensityPreference.OFF || !TactilePolicy.shouldPerformHaptic(gesture, effectTier = effectTier)) {
            return false
        }
        val motor = vibrator ?: return false
        val result = TactileIntensityPolicy.resolve(
            preference = preference,
            systemHapticsEnabled = systemEnabled,
            hasVibrator = motor.hasVibrator(),
            hasAmplitudeControl = motor.hasAmplitudeControl(),
            powerSave = powerSave,
            effectTier = effectTier
        )
        if (!result.enabled) return false

        val heavy = gesture == TactileGesture.LONG_PRESS || gesture == TactileGesture.DESTRUCTIVE_CONFIRM
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && result.useSystemDefault) {
            VibrationEffect.createPredefined(if (heavy) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_CLICK)
        } else {
            val duration = if (heavy) result.clickMillis * 32 / 18 else result.clickMillis
            VibrationEffect.createOneShot(duration, result.amplitude ?: VibrationEffect.DEFAULT_AMPLITUDE)
        }
        return try {
            // The platform maps sonification to touch feedback, not a notification or ringtone.
            motor.vibrate(effect, touchAttributes)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        val touchAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
