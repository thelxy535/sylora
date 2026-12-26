package com.companion.cc.data.local.inference

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Test

class InferenceHeatTest {
    @Test fun missingSensorsStillLeaveHeadroomAndNeverDisableInference() {
        val unknown = InferenceHeat.from(null, null)
        assertEquals(InferenceHeat.UNKNOWN, unknown)
        assertEquals(1, unknown.threads(1))
        assertEquals(3, unknown.threads(4))
        assertEquals(6, unknown.threads(16))
        assertEquals(1, InferenceHeat.WARM.threads(1))
    }

    @Test fun resourceLimitsNeverIncreaseTheThermalBudget() {
        val normal = InferenceConditions(8, InferenceHeat.NORMAL, 330)
        assertEquals(2, normal.copy(powerSave = true).threads)
        assertEquals(2, normal.copy(lowRam = true).threads)
        assertEquals(1, normal.copy(heat = InferenceHeat.HOT, lowRam = true, powerSave = true).threads)
        assertEquals(1, normal.copy(processors = 1, powerSave = true).threads)
        assertEquals(6, normal.threads)
    }
    @Test fun hotterSignalWinsAndCoolingRestoresCapacity() {
        fun threads(status: Int?, tenths: Int?) = InferenceHeat.from(status, tenths).threads(8)
        assertEquals(6, threads(null, 399))
        assertEquals(3, threads(null, 400))
        assertEquals(3, threads(PowerManager.THERMAL_STATUS_MODERATE, 330))
        assertEquals(1, threads(PowerManager.THERMAL_STATUS_NONE, 430))
        assertEquals(1, threads(PowerManager.THERMAL_STATUS_SEVERE, 320))
        assertEquals(1, threads(PowerManager.THERMAL_STATUS_CRITICAL, null))
        assertEquals(6, threads(PowerManager.THERMAL_STATUS_NONE, 350))
    }
}
