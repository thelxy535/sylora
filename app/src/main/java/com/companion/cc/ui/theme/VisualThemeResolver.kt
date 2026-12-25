package com.companion.cc.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.companion.cc.domain.model.BackdropTarget
import com.companion.cc.domain.model.VisualCustomization

/** Resolves every active visual role from deterministic, persisted inputs. */
object VisualThemeResolver {
    fun resolve(
        isDark: Boolean,
        route: VisualRoute,
        companionId: String?,
        customization: VisualCustomization,
        effectTier: GlassEffectTier
    ): VisualTheme {
        val accent = customization.accentHex.toColorOrNull()
            ?: when (customization.fluxTheme) {
                "glacier" -> Color(0xFF99DEFF)
                "dawn" -> Color(0xFF8A412B)
                else -> builtInAccent(companionId, isDark)
            }
        val colors = if (isDark) {
            darkScheme(accent)
        } else {
            lightScheme(accent)
        }
        val backdrop = backdropFor(
            isDark = isDark,
            route = route,
            companionId = companionId,
            accent = accent,
            customization = customization,
            effectTier = effectTier
        )
        val glass = glassFor(isDark, effectTier, customization.glassOpacity)

        return VisualTheme(
            materialColors = colors,
            tokens = VisualTokens(
                accent = accent,
                contentPrimary = colors.onSurface,
                contentSecondary = colors.onSurfaceVariant,
                contentMuted = if (isDark) Color(0xFFBCC8DF) else Color(0xFF505C74),
                glass = glass,
                status = statusColors(isDark),
                chart = chartColors(isDark),
                backdrop = backdrop
            ),
            effectTier = effectTier
        )
    }

    private fun lightScheme(accent: Color) = lightColorScheme(
        primary = accent,
        onPrimary = foregroundFor(accent),
        primaryContainer = blend(accent, LightCanvas, 0.17f),
        onPrimaryContainer = DarkInk,
        inversePrimary = blend(accent, Color.White, 0.22f),
        secondary = Color(0xFF77536A),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFFFD9E6),
        onSecondaryContainer = Color(0xFF2D1522),
        tertiary = Color(0xFF476179),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFCFE6FF),
        onTertiaryContainer = Color(0xFF001E31),
        background = LightCanvas,
        onBackground = DarkInk,
        surface = LightSurface,
        onSurface = DarkInk,
        surfaceVariant = LightSurfaceVariant,
        onSurfaceVariant = Color(0xFF414D65),
        surfaceTint = accent,
        inverseSurface = Color(0xFF302D36),
        inverseOnSurface = Color(0xFFF5F1FA),
        error = Color(0xFFBA1A1A),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF7A7582),
        outlineVariant = Color(0xFFCBC5D3),
        scrim = Color.Black
    )

    private fun darkScheme(accent: Color) = darkColorScheme(
        primary = accent,
        onPrimary = foregroundFor(accent),
        primaryContainer = blend(accent, DarkSurface, 0.23f),
        onPrimaryContainer = Color(0xFFF1F4FF),
        inversePrimary = blend(accent, Color.Black, 0.18f),
        secondary = Color(0xFFE8B9CF),
        onSecondary = Color(0xFF462636),
        secondaryContainer = Color(0xFF5F3D4C),
        onSecondaryContainer = Color(0xFFFFD9E6),
        tertiary = Color(0xFFB2CAE4),
        onTertiary = Color(0xFF1C344A),
        tertiaryContainer = Color(0xFF344B62),
        onTertiaryContainer = Color(0xFFCFE6FF),
        background = DarkCanvas,
        onBackground = Color(0xFFF1F4FF),
        surface = DarkSurface,
        onSurface = Color(0xFFF1F4FF),
        surfaceVariant = Color(0xFF30394F),
        onSurfaceVariant = Color(0xFFCCD6EB),
        surfaceTint = accent,
        inverseSurface = Color(0xFFE8E4EE),
        inverseOnSurface = Color(0xFF302D36),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF948F9B),
        outlineVariant = Color(0xFF48464F),
        scrim = Color.Black
    )

    private fun backdropFor(
        isDark: Boolean,
        route: VisualRoute,
        companionId: String?,
        accent: Color,
        customization: VisualCustomization,
        effectTier: GlassEffectTier
    ): BackdropSpec {
        val target = when (route) {
            VisualRoute.CHAT -> BackdropTarget.CHAT
            VisualRoute.HOME -> BackdropTarget.HOME
            VisualRoute.UTILITY -> BackdropTarget.UTILITY
        }
        val (start, end) = when {
            customization.fluxTheme == "glacier" -> Color(0xFF13191F) to Color(0xFF1B2D3E)
            customization.fluxTheme == "dawn" -> Color(0xFFF6F1EB) to Color(0xFFFAE9DD)
            isDark -> DarkCanvas to Color(0xFF10192B)
            else -> LightCanvas to Color(0xFFE9EEF8)
        }
        val identityBloom = when (companionId) {
            "xiaocan" -> if (isDark) Color(0xFFFF9DBA) else Color(0xFFD96B8B)
            "muse" -> if (isDark) Color(0xFFB7A7FF) else Color(0xFF6657C8)
            else -> if (isDark) Color(0xFF48B5BD) else Color(0xFF58B6B5)
        }
        return BackdropSpec(
            baseStart = start,
            baseEnd = end,
            primaryBloom = accent.copy(alpha = if (isDark) 0.17f else 0.14f),
            secondaryBloom = identityBloom.copy(alpha = if (isDark) 0.14f else 0.12f),
            userBackdrop = customization.backdropFor(target),
            isDark = isDark,
            motionScale = when (effectTier) {
                GlassEffectTier.IMMERSIVE -> 1f
                GlassEffectTier.BALANCED -> 0.48f
                GlassEffectTier.STEADY -> 0f
            }
        )
    }

    private fun glassFor(
        isDark: Boolean,
        effectTier: GlassEffectTier,
        opacity: Float
    ): GlassSurfaceSpec {
        val immersive = effectTier == GlassEffectTier.IMMERSIVE
        val balanced = effectTier == GlassEffectTier.BALANCED
        val normalized = opacity.coerceIn(0.28f, 0.88f)
        // Repeated surfaces shield small text; controls and dialogs always have the densest fill.
        val baseFill = if (isDark) Color(0xFF202A40) else Color.White
        val density = (normalized - 0.28f) / 0.60f
        val fillAlpha = when {
            immersive -> 0.76f + density * 0.12f
            balanced -> 0.82f + density * 0.10f
            else -> 0.90f + density * 0.05f
        }
        return GlassSurfaceSpec(
            fill = baseFill.copy(alpha = fillAlpha),
            strongFill = baseFill.copy(alpha = (fillAlpha + 0.12f).coerceAtMost(0.99f)),
            compactFill = baseFill.copy(alpha = fillAlpha + 0.04f),
            border = if (isDark) Color(0x40C7D8FF) else Color(0x32536A97),
            highlight = Color.White.copy(alpha = if (isDark) 0.055f else 0.16f),
            shadow = if (isDark) Color(0x57030814) else Color(0x23405B8D),
            scrim = Color.Black.copy(alpha = if (isDark) 0.42f else 0.25f),
            blurRadiusDp = when {
                immersive -> 6f + normalized * 18f
                balanced -> 4f + normalized * 10f
                else -> 0f
            },
            backdropDetail = 1f - ((normalized - 0.28f) / 0.6f).coerceIn(0f, 1f),
            usesBackdropBlur = immersive,
            contactTint = if (isDark) Color(0xFFDCE8DF) else Color(0xFF46544B),
            contactHighlightAlpha = if (isDark) {
                if (immersive) 0.14f else 0.10f
            } else {
                if (immersive) 0.14f else 0.10f
            },
            contactShadeAlpha = if (isDark) {
                if (immersive) 0.07f else 0.05f
            } else {
                if (immersive) 0.06f else 0.04f
            },
            pressScale = when (effectTier) {
                GlassEffectTier.IMMERSIVE -> 0.992f
                GlassEffectTier.BALANCED -> 0.994f
                GlassEffectTier.STEADY -> 0.996f
            },
            contactRadiusDp = when (effectTier) {
                GlassEffectTier.IMMERSIVE -> 76f
                GlassEffectTier.BALANCED -> 60f
                GlassEffectTier.STEADY -> 46f
            },
            edgeResponseAlpha = when (effectTier) {
                GlassEffectTier.IMMERSIVE -> 0.09f
                GlassEffectTier.BALANCED -> 0.06f
                GlassEffectTier.STEADY -> 0.035f
            },
            releaseDurationMillis = when (effectTier) {
                GlassEffectTier.IMMERSIVE -> 220
                GlassEffectTier.BALANCED -> 200
                GlassEffectTier.STEADY -> 180
            }
        )
    }

    private fun statusColors(isDark: Boolean): VisualStatusColors = if (isDark) {
        VisualStatusColors(
            success = Color(0xFF7CE2A7), onSuccess = Color(0xFF00391C), successContainer = Color(0xFF005227),
            warning = Color(0xFFFFD37D), onWarning = Color(0xFF3D2900), warningContainer = Color(0xFF5A3D00),
            info = Color(0xFFA6C8FF), onInfo = Color(0xFF00315E), infoContainer = Color(0xFF004A77),
            importance = Color(0xFFFFD27A), importanceContainer = Color(0xFF5B4100)
        )
    } else {
        VisualStatusColors(
            success = Color(0xFF006D36), onSuccess = Color.White, successContainer = Color(0xFF8FF6B1),
            warning = Color(0xFF805600), onWarning = Color.White, warningContainer = Color(0xFFFFDEA6),
            info = Color(0xFF005E99), onInfo = Color.White, infoContainer = Color(0xFFCDE5FF),
            importance = Color(0xFF795900), importanceContainer = Color(0xFFFFE08B)
        )
    }

    private fun chartColors(isDark: Boolean): VisualChartColors = if (isDark) {
        VisualChartColors(
            trend = Color(0xFFB8B1FF), affection = Color(0xFFFFB1C8), trust = Color(0xFFB8B1FF),
            interest = Color(0xFFFFD27A), positive = Color(0xFF7CE2A7), neutral = Color(0xFFA6C8FF), negative = Color(0xFFFFB4AB)
        )
    } else {
        VisualChartColors(
            trend = Color(0xFF625CD2), affection = Color(0xFFC85277), trust = Color(0xFF2F6F9F), interest = Color(0xFF8A6200), positive = Color(0xFF006D36), neutral = Color(0xFF005E99), negative = Color(0xFFBA1A1A)
        )
    }

    private fun builtInAccent(companionId: String?, isDark: Boolean): Color = when (companionId) {
        "xiaocan" -> if (isDark) Color(0xFFC6C5FF) else Color(0xFF534B8B)
        else -> if (isDark) Color(0xFFA3DDFF) else Color(0xFF155D83)
    }

    private fun foregroundFor(color: Color): Color =
        if (color.luminance() > 0.179f) Color.Black else Color.White

    private fun blend(foreground: Color, background: Color, foregroundWeight: Float): Color {
        val weight = foregroundWeight.coerceIn(0f, 1f)
        return Color(
            red = foreground.red * weight + background.red * (1f - weight),
            green = foreground.green * weight + background.green * (1f - weight),
            blue = foreground.blue * weight + background.blue * (1f - weight),
            alpha = foreground.alpha * weight + background.alpha * (1f - weight)
        )
    }

    private fun String?.toColorOrNull(): Color? {
        val compact = this?.trim()?.removePrefix("#") ?: return null
        val expanded = when (compact.length) {
            3 -> compact.map { "$it$it" }.joinToString(separator = "")
            6 -> compact
            else -> return null
        }
        if (!expanded.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            return null
        }
        return Color(0xFF000000 or expanded.toLong(16))
    }

    private val LightCanvas = Color(0xFFF6F6F4)
    private val LightSurface = Color(0xFFFCFDFF)
    private val LightSurfaceVariant = Color(0xFFE9EEF8)
    private val DarkCanvas = Color(0xFF05070E)
    private val DarkSurface = Color(0xFF141B28)
    private val DarkInk = Color(0xFF182338)
}
