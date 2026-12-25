package com.companion.cc.data.local.inference

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

internal enum class InferenceHeat {
    UNKNOWN, NORMAL, WARM, HOT;

    fun threads(processors: Int): Int {
        // Leave a core for the UI and avoid saturating the memory bus on large CPUs.
        val normal = (processors - 1).coerceIn(1, 6)
        return when (this) {
            HOT -> 1
            WARM -> (normal / 2).coerceAtLeast(1)
            NORMAL, UNKNOWN -> normal
        }
    }

    companion object {
        // Battery temperature is a separate signal, not a CPU temperature reading.
        fun from(status: Int?, batteryTenths: Int?): InferenceHeat = when {
            status != null && status >= PowerManager.THERMAL_STATUS_SEVERE ||
                batteryTenths != null && batteryTenths >= 430 -> HOT
            status != null && status >= PowerManager.THERMAL_STATUS_MODERATE ||
                batteryTenths != null && batteryTenths >= 400 -> WARM
            status == null && batteryTenths == null -> UNKNOWN
            else -> NORMAL
        }
    }
}

internal data class InferenceConditions(
    val processors: Int,
    val heat: InferenceHeat,
    val batteryTenths: Int?,
    val powerSave: Boolean = false,
    val lowRam: Boolean = false
) {
    val threads = heat.threads(processors).let { if (powerSave || lowRam) minOf(it, 2) else it }
}

class LocalInferenceDevice @Inject constructor(@ApplicationContext private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    internal val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    private val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    internal val cpu = if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != Build.UNKNOWN) {
        Build.SOC_MODEL
    } else {
        Build.HARDWARE
    }

    internal fun availableStorage() = context.filesDir.usableSpace

    internal fun conditions(): InferenceConditions {
        val status = try {
            if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus else null
        } catch (_: SecurityException) {
            null
        }
        val battery = try {
            context.registerReceiver(null, batteryFilter)
        } catch (_: SecurityException) {
            null
        }
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE && battery.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) }
        return InferenceConditions(Runtime.getRuntime().availableProcessors(), InferenceHeat.from(status, tenths),
            tenths, powerSave = power?.isPowerSaveMode == true, lowRam = lowRam)
    }
}
