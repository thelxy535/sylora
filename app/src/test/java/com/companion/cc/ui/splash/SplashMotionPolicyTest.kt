package com.companion.cc.ui.splash

import com.companion.cc.ui.theme.GlassEffectTier
import org.junit.Assert.assertEquals
import org.junit.Test

class SplashMotionPolicyTest {
    @Test
    fun reducedMotionAndDeviceLimitsSkipTheReveal() {
        assertEquals(0L, splashDurationMillis(GlassEffectTier.STEADY, coreMotion = true))
        for (tier in GlassEffectTier.entries) {
            assertEquals(0L, splashDurationMillis(tier, coreMotion = false))
        }
    }

    @Test
    fun supportedDevicesAnimateEvenWithoutPlatformBlur() {
        assertEquals(1800L, splashDurationMillis(GlassEffectTier.BALANCED, coreMotion = true))
        assertEquals(1800L, splashDurationMillis(GlassEffectTier.IMMERSIVE, coreMotion = true))
    }
}
