package com.companion.cc.ui.onboarding

import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.domain.model.compactModel
import com.companion.cc.domain.model.dailyModel
import com.companion.cc.domain.model.lightModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupPolicyTest {
    private val mib = 1024L * 1024
    private fun phone(available: Long, total: Long = 4096, low: Boolean = false, is64Bit: Boolean = true) =
        LocalModelMemory(total * mib, available * mib, 512 * mib, low, is64Bit)

    @Test fun freshLaunchIsNotAnUpgradeNotificationOrCompletedVisit() {
        assertTrue(shouldOfferGuide(false, 10, 10, false))
        assertFalse(shouldOfferGuide(true, 10, 10, false))
        assertFalse(shouldOfferGuide(false, 10, 11, false))
        assertFalse(shouldOfferGuide(false, 10, 10, true))
        assertFalse(shouldOfferGuide(false, 0, 0, false))
    }

    @Test fun preservesSystemHeadroomAndPrefersAnAppropriateChineseChatModel() {
        val storage = 2048 * mib
        assertEquals(dailyModel, DeviceAdvice(phone(3200), storage).recommended)
        assertEquals(lightModel, DeviceAdvice(phone(1600), storage).recommended)
        assertEquals(compactModel, DeviceAdvice(phone(1200), storage).recommended)
        assertNull(DeviceAdvice(phone(800), storage).recommended)
        assertNull(DeviceAdvice(phone(3200, low = true), storage).recommended)
        assertNull(DeviceAdvice(phone(0, total = 0), storage).recommended)
        assertNull(DeviceAdvice(phone(3200, is64Bit = false), storage).recommended)
    }

    @Test fun downloadRequiresSpaceForTheFileAndRepositoryReserve() {
        val memory = phone(1200)
        val minimum = compactModel.bytes + 64 * mib
        assertNull(DeviceAdvice(memory, minimum - 1).recommended)
        assertEquals(compactModel, DeviceAdvice(memory, minimum).recommended)
    }

    @Test fun narrowsThePaletteAndMovesSecondaryTextBelowTheLabel() {
        assertTrue(useSingleColumn(320, 1f))
        assertTrue(useSingleColumn(360, 1.5f))
        assertTrue(useSingleColumn(320, 2f * 1.25f))
        assertFalse(useSingleColumn(411, 1.25f))
    }
}
