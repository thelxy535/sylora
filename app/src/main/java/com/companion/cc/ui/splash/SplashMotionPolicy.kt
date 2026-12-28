package com.companion.cc.ui.splash

import com.companion.cc.ui.theme.GlassEffectTier

internal fun splashDurationMillis(tier: GlassEffectTier, coreMotion: Boolean): Long =
    if (coreMotion && tier != GlassEffectTier.STEADY) 1800L else 0L
