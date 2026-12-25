package com.companion.cc.ui.splash

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import com.companion.cc.ui.onboarding.OnboardingScreen
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.onboarding.finishFirstRunGuide
import com.companion.cc.ui.onboarding.needsFirstRunGuide
import kotlinx.coroutines.async
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import com.companion.cc.ui.designsystem.AuroraCurves
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.R
import kotlinx.coroutines.delay

@Composable
internal fun SplashScreen(
    hasDeepLink: Boolean,
    onFinish: (SetupAction?) -> Unit
) {
    val context = LocalContext.current
    var guide by rememberSaveable { mutableStateOf(false) }
    if (guide) {
        OnboardingScreen(firstRun = true) { action ->
            finishFirstRunGuide(context)
            onFinish(action)
        }
        return
    }
    var animationPhase by remember { mutableIntStateOf(0) }
    val duration = splashDurationMillis(LocalVisualTheme.current.effectTier)
    val motion = auroraMotionEnabled()
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(motion, duration, hasDeepLink) {
        val firstRun = async { needsFirstRunGuide(context, hasDeepLink) }
        if (motion && duration > 0L) {
            animationPhase = 1
            delay((duration * 0.34f).toLong())
            animationPhase = 2
            delay((duration * 0.28f).toLong())
            animationPhase = 3
            delay((duration * 0.38f).toLong())
        }
        if (firstRun.await()) guide = true else finish(null)
    }

    if (motion) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedBrandIcon(animationPhase)
    }
}

@Composable
private fun AnimatedBrandIcon(phase: Int) {
    val transitionDuration = when (phase) {
        1 -> 260
        2 -> 180
        else -> 280
    }
    val scale by animateFloatAsState(
        targetValue = when (phase) {
            0 -> 0.82f
            1 -> 1.0f
            2 -> 1.035f
            else -> 1.08f
        },
        animationSpec = tween(
            durationMillis = transitionDuration,
            easing = AuroraCurves.M3Emphasized
        ),
        label = "icon_scale"
    )

    val opacity by animateFloatAsState(
        targetValue = when (phase) {
            0 -> 0f        // 初始透明
            1, 2 -> 1f     // 显示
            else -> 0f     // 淡出
        },
        animationSpec = tween(
            durationMillis = transitionDuration,
            easing = AuroraCurves.M3Emphasized
        ),
        label = "icon_alpha"
    )

    Image(
        painter = painterResource(R.drawable.ic_launcher_sylora_blue_foreground),
        contentDescription = null,
        modifier = Modifier.size(112.dp).graphicsLayer {
            alpha = opacity
            scaleX = scale
            scaleY = scale
        }
    )
}
