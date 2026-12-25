package com.companion.cc.ui.splash

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import com.companion.cc.ui.designsystem.AuroraCurves
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.R
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
    onNavigateToHome: () -> Unit
) {
    var animationPhase by remember { mutableIntStateOf(0) }
    val duration = splashDurationMillis(LocalVisualTheme.current.effectTier)
    val motion = auroraMotionEnabled()
    LaunchedEffect(motion, duration) {
        if (!motion || duration == 0L) {
            onNavigateToHome()
            return@LaunchedEffect
        }
        // 阶段1: 核心出现
        animationPhase = 1
        delay((duration * 0.34f).toLong())

        // 阶段2: 光环稳定
        animationPhase = 2
        delay((duration * 0.28f).toLong())

        // 阶段3: 轻微转场
        animationPhase = 3
        delay((duration * 0.38f).toLong())

        // 进入首页
        onNavigateToHome()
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
