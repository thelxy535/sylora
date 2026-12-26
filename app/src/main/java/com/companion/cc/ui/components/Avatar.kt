package com.companion.cc.ui.components

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.companion.cc.domain.model.companions
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest

/** User images take precedence over the default glass marks. */
@Composable
fun Avatar(
    avatarUrl: String?,
    emoji: String?,
    size: Dp = 40.dp,
    emojiSize: TextUnit = 24.sp,
    backgroundColor: Color? = null,
    onClick: (() -> Unit)? = null,
    showRing: Boolean = false,
    showOnlineRing: Boolean = false,
) {
    val modifier = Modifier.size(size).clip(CircleShape)
        .semantics { contentDescription = "头像" }
        .then(if (onClick == null) Modifier else Modifier.tactileClickable(onClick = onClick))
    val tokens = LocalVisualTheme.current.tokens
    val motion = auroraMotionEnabled()
    val base = backgroundColor ?: MaterialTheme.colorScheme.primaryContainer
    val builtin = companions.firstOrNull { it.emoji == emoji }
    val mark = builtin != null || emoji == "\u2728"
    val context = LocalContext.current
    val imageRequest = remember(context, avatarUrl, motion) {
        avatarUrl?.takeIf { it.isNotBlank() }?.let {
            ImageRequest.Builder(context)
                .data(it)
                .networkCachePolicy(CachePolicy.DISABLED)
                .crossfade(motion)
                .build()
        }
    }
    val aperture = builtin?.id == "xiaocan"
    val core = when {
        aperture -> Color(0xFF302F54)
        mark -> Color(0xFF182D4D)
        else -> base
    }
    Box(
        modifier.drawWithCache {
            val r = this.size.minDimension * .5f
            val middle = Offset(r, r)
            val halo = Brush.linearGradient(listOf(Color.White.copy(alpha = .54f), Color.Transparent,
                Color.Transparent, tokens.accent.copy(alpha = .36f)))
            val rim = Brush.linearGradient(listOf(Color.White.copy(alpha = .82f), Color.White.copy(alpha = .17f),
                Color.White.copy(alpha = .54f)))
            val edge = Stroke(if (showRing) 1.dp.toPx() else .6.dp.toPx())
            val line = Stroke(r * .044f)
            val star = if (mark && !aperture) Path().apply {
                moveTo(r, .43f * r)
                quadraticBezierTo(1.05f * r, .95f * r, 1.57f * r, r)
                quadraticBezierTo(1.05f * r, 1.05f * r, r, 1.57f * r)
                quadraticBezierTo(.95f * r, 1.05f * r, .43f * r, r)
                quadraticBezierTo(.95f * r, .95f * r, r, .43f * r)
                close()
            } else null
            onDrawWithContent {
                drawCircle(core)
                drawCircle(halo)
                if (star != null) drawPath(star, Color.White)
                if (aperture) {
                    drawCircle(Color.White, r * .46f, style = line)
                    repeat(6) { index ->
                        rotate(index * 60f, middle) {
                            drawLine(Color.White, Offset(r, r * .54f), Offset(1.265f * r, r), line.width)
                        }
                    }
                }
                drawContent()
                drawCircle(rim, (r - edge.width / 2).coerceAtLeast(0f), style = edge)
                if (showOnlineRing) drawCircle(tokens.status.success, (r - edge.width).coerceAtLeast(0f), style = edge)
            }
        },
        contentAlignment = Alignment.Center
    ) {
        if (!mark) {
            if (emoji.isNullOrBlank()) {
                Icon(Icons.Default.AccountCircle, null, Modifier.size(size), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            } else {
                val cap = with(LocalDensity.current) { (size * .62f).toSp() }
                Text(emoji, fontSize = if (emojiSize > cap) cap else emojiSize, maxLines = 1,
                    modifier = Modifier.wrapContentSize(Alignment.Center))
            }
        }
        if (imageRequest != null) {
            AsyncImage(model = imageRequest, contentDescription = null,
                modifier = Modifier.size(size), contentScale = ContentScale.Crop)
        }
    }
}

/**
 * 用户头像
 * 优先显示自定义头像，否则显示默认图标
 */
@Composable
fun UserAvatar(
    avatarUrl: String?,
    size: Dp = 40.dp,
    onClick: (() -> Unit)? = null
) {
    Avatar(
        avatarUrl = avatarUrl,
        emoji = null,
        size = size,
        backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
        onClick = onClick
    )
}

/**
 * AI 伴侣头像
 * 优先显示自定义头像，其次显示 emoji
 */
@Composable
fun CompanionAvatar(
    avatarUrl: String?,
    emoji: String,
    size: Dp = 40.dp,
    onClick: (() -> Unit)? = null,
    showOnlineRing: Boolean = false,
) {
    Avatar(
        avatarUrl = avatarUrl,
        emoji = emoji,
        size = size,
        emojiSize = (size.value * 0.6).sp,
        backgroundColor = androidx.compose.ui.graphics.Color(0xFF8FB8FF),
        onClick = onClick,
        showRing = true,
        showOnlineRing = showOnlineRing
    )
}

/** Stable color for user-created characters. */
fun auraColorFor(name: String): Color = when (kotlin.math.abs(name.hashCode()) % 3) {
    0 -> Color(0xFF8FB8FF) // 蓝
    1 -> Color(0xFF7FD4AE) // 绿
    else -> Color(0xFFF0A8C8) // 粉
}
