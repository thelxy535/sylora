package com.companion.cc.ui.components

import androidx.compose.animation.core.Animatable
import com.companion.cc.ui.designsystem.AuroraCurves
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

@Composable
fun DialogEnterMotion(content: @Composable () -> Unit) {
    val motion = auroraMotionEnabled()
    val t = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion) t.animateTo(1f, tween(AuroraDuration.Select, easing = AuroraCurves.M3Emphasized))
        else t.snapTo(1f)
    }
    Box(modifier = if (!motion) Modifier else Modifier.graphicsLayer {
        alpha = t.value
        scaleX = .98f + .02f * t.value
        scaleY = scaleX
        translationY = 8.dp.toPx() * (1f - t.value)
    }) { content() }
}
