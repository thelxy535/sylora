package com.companion.cc.ui.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction

/** The clickable area stays put; the content and contact tint share one short response. */
fun Modifier.pressableV5(
    onClick: () -> Unit,
    haptic: Boolean = true,
    isNight: Boolean = false,
    outlineShape: Shape = RoundedCornerShape(18.dp),
    role: Role? = Role.Button,
    onClickLabel: String? = null,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val activate = if (haptic) rememberTactileAction(action = onClick) else onClick
    clickable(interactionSource = interaction, indication = null, role = role, onClickLabel = onClickLabel, onClick = activate)
        .pressResponse(interaction, isNight, outlineShape)
}

@Composable
internal fun Modifier.pressResponse(interaction: MutableInteractionSource, isNight: Boolean, outlineShape: Shape): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val tint = if (isNight) Color.White else LocalVisualTheme.current.tokens.glass.contactTint
    val amount = if (auroraMotionEnabled()) animateFloatAsState(
        if (pressed) 1f else 0f,
        tween(if (pressed) AuroraDuration.Press else AuroraDuration.Fade, easing = AuroraCurves.M3Emphasized),
        label = "contact"
    ) else null
    val transform = if (amount == null) Modifier else Modifier.graphicsLayer {
        scaleX = 1f - amount.value * (if (size.width > 120.dp.toPx()) .012f else .035f)
        scaleY = scaleX
    }
    // Only the contact light needs an outline. Clipping the row itself cuts large glyphs at the corners.
    return then(transform).drawWithCache {
        val outline = outlineShape.createOutline(size, layoutDirection, this)
        onDrawWithContent {
            drawContent()
            val progress = amount?.value ?: if (pressed) 1f else 0f
            if (progress > 0f) drawOutline(outline, tint, alpha = progress * .12f)
        }
    }
}

/** Keep the current message action even when a streamed row is updated without changing its ID. */
fun Modifier.bubbleLongPress(onLongPress: () -> Unit): Modifier = composed {
    val activate by rememberUpdatedState(rememberTactileAction(gesture = TactileGesture.LONG_PRESS, action = onLongPress))
    this.semantics { onLongClick(label = "消息操作") { activate(); true } }
        .pointerInput(Unit) { detectTapGestures(onLongPress = { activate() }) }
}

/* ═══ Aurora 头像：径向渐变 + 内侧描边 ═══ */
@Composable
fun AuroraAvatar(
    modifier: Modifier = Modifier,
    coreColor: Color,
    haloColor: Color,
) {
    Canvas(modifier = modifier.clip(CircleShape)) {
        val radius = size.minDimension / 2f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(coreColor, haloColor, Color.Transparent),
                radius = radius,
            ),
            radius = radius,
        )
        drawCircle(
            color = haloColor,
            radius = (radius - 1.dp.toPx()).coerceAtLeast(0f),
            style = Stroke(1.dp.toPx()),
        )
    }
}


object AuroraPopupSpec {
    val enterDuration = 320   // M3-emphasized 入场
    val exitDuration = 180    // fadeOut 退场
    val enterEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)  // emphasized

    // Compose: AnimatedVisibility(visible, enter = fadeIn(tween(320)) + scaleIn(initialScale=.96f, animationSpec=tween(320, easing=enterEasing)), exit = fadeOut(tween(exitDuration)) + scaleOut(targetScale=.96f, animationSpec=tween(exitDuration)))
    // Scrim: fade 单独 280ms 入 / 180ms 出
}
