package com.companion.cc.ui.theme

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.companion.cc.domain.model.VisualCustomization

/** Current resolved visual system for material extensions not represented by ColorScheme. */
val LocalVisualTheme = staticCompositionLocalOf {
    VisualThemeResolver.resolve(
        isDark = false,
        route = VisualRoute.HOME,
        companionId = null,
        customization = VisualCustomization.default(),
        effectTier = GlassEffectTier.STEADY
    )
}

val LocalTactileIntensityPreference = staticCompositionLocalOf {
    TactileIntensityPreference.SYSTEM
}

val LocalVisualCustomization = staticCompositionLocalOf {
    VisualCustomization.default()
}

internal val LocalSurfaceMaterial = staticCompositionLocalOf { com.companion.cc.ui.designsystem.MaterialStyle.GLASS }
internal val LocalSimpleMaterial = staticCompositionLocalOf { false }
// A small Canvas does not require Android 12 backdrop blur, but still obeys system limits.
internal val LocalCoreMotion = staticCompositionLocalOf { false }

private val fluxShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val LocalGlassEffectProfile = staticCompositionLocalOf {
    GlassEffectProfile(
        backdropBackend = GlassBackdropBackend.NONE,
        followsPointer = false,
        releaseDurationMillis = 180
    )
}

/**
 * Application-wide Material 3 and visual-token provider.
 *
 * Route-specific scenes may provide a more specific VisualTheme later while
 * retaining the same global color, typography, and system-bar policy.
 */
@Composable
fun AppVisualTheme(
    darkTheme: Boolean,
    fontSize: String,
    customization: VisualCustomization,
    tactileIntensity: TactileIntensityPreference = TactileIntensityPreference.SYSTEM,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val environment = rememberGlassEffectEnvironment(context)
    val effectTier = GlassEffectPolicy.resolve(
        preference = customization.effectsPreference,
        environment = environment
    )
    val effectProfile = GlassEffectPolicy.profile(effectTier, environment)
    val visualTheme = remember(darkTheme, customization, effectTier) {
        VisualThemeResolver.resolve(darkTheme, VisualRoute.HOME, null, customization, effectTier)
    }
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
                window.navigationBarDividerColor = android.graphics.Color.TRANSPARENT
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalVisualTheme provides visualTheme,
        LocalVisualCustomization provides customization,
        LocalTactileIntensityPreference provides tactileIntensity,
        LocalGlassEffectProfile provides effectProfile,
        LocalCoreMotion provides GlassEffectPolicy.allowCoreMotion(effectTier, environment),
        LocalFontScale provides getFontScale(fontSize)
    ) {
        // Theme changes are atomic: interpolating only the ink loses contrast against the new canvas.
        MaterialTheme(colorScheme = visualTheme.materialColors, typography = createTypography(fontSize), shapes = fluxShapes) {
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides visualTheme.tokens.contentPrimary
            ) {
                content()
            }
        }
    }
}

@Composable
private fun rememberGlassEffectEnvironment(context: Context): GlassEffectEnvironment {
    val activityManager = remember(context) {
        context.getSystemService(ActivityManager::class.java)
    }
    val powerManager = remember(context) {
        context.getSystemService(PowerManager::class.java)
    }
    var powerSaveMode by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode ?: false)
    }

    var animationsEnabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                animationsEnabled = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    powerSaveMode = powerManager?.isPowerSaveMode ?: false
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    return GlassEffectEnvironment(
        sdkInt = Build.VERSION.SDK_INT,
        isLowRamDevice = activityManager?.isLowRamDevice ?: false,
        isPowerSaveMode = powerSaveMode,
        areSystemAnimationsEnabled = animationsEnabled
    )
}
