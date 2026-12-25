package com.companion.cc.ui.chat

import androidx.compose.foundation.background
import com.companion.cc.ui.designsystem.staggerRise
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.pressableV5
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.ui.designsystem.bubbleLongPress
import com.companion.cc.ui.theme.LocalVisualCustomization
import com.companion.cc.ui.theme.LocalVisualTheme
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal enum class ScenePeriod(val label: String) {
    Dawn("清晨"), Day("白昼"), Sunset("黄昏"), Night("夜晚");

    companion object {
        fun at(hour: Int) = when (hour) {
            in 5..8 -> Dawn
            in 9..16 -> Day
            in 17..19 -> Sunset
            else -> Night
        }
    }
}

@Composable
private fun currentScene(): ScenePeriod {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scene by produceState(ScenePeriod.at(LocalTime.now().hour), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val now = LocalTime.now()
                value = ScenePeriod.at(now.hour)
                delay((60L - now.second) * 1000L)
            }
        }
    }
    return scene
}

/** The stage occupies only the viewport between the shared header and composer. */
@Composable
internal fun ImmersiveChat(
    name: String,
    panel: PortraitPanel?,
    emotion: StateFlow<EmotionalState>,
    replying: Boolean,
    latest: Message?,
    stream: ActiveStreamState?,
    onMessageLongPress: (Message) -> Unit,
    modifier: Modifier = Modifier
) {
    val scene = currentScene()
    val colors = MaterialTheme.colorScheme
    val light = when (scene) {
        ScenePeriod.Dawn -> colors.tertiary
        ScenePeriod.Day -> colors.primary
        ScenePeriod.Sunset -> lerp(colors.tertiary, Color(0xFFFF914D), 0.52f)
        ScenePeriod.Night -> lerp(colors.primary, Color(0xFF38418B), 0.55f)
    }
    BoxWithConstraints(modifier.clipToBounds().semantics { paneTitle = "沉浸模式 · ${scene.label}" }
        .drawWithCache {
            val x = when (scene) {
                ScenePeriod.Dawn -> 0.16f
                ScenePeriod.Sunset -> 0.84f
                else -> 0.5f
            }
            val glow = Brush.radialGradient(listOf(light.copy(alpha = 0.17f), Color.Transparent),
                center = Offset(size.width * x, size.height * 0.18f), radius = size.maxDimension.coerceAtLeast(1f) * 0.8f)
            onDrawBehind { drawRect(glow) }
        }
        .staggerRise(played = true, index = 0, durationMillis = AuroraDuration.Select)) {
        val line = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
        val sideBySide = maxWidth > maxHeight * 1.3f
        val dialogueHeight = maxOf(maxHeight * 0.36f, 72.dp + line * 4).coerceAtMost(maxHeight * 0.57f)
        val hasPortrait = panel != null && panel.album.visible
        val art = when {
            sideBySide -> Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.4f)
            hasPortrait -> Modifier.fillMaxSize()
            else -> Modifier.fillMaxSize().padding(bottom = dialogueHeight)
        }
        // Keep a single portrait composition across IME size and orientation changes.
        BoxWithConstraints(art, contentAlignment = Alignment.Center) {
            if (panel != null && hasPortrait) {
                ImmersivePortrait(panel, emotion, replying, Modifier.fillMaxSize(), latest)
            } else {
                val diameter = minOf(maxWidth * (if (sideBySide) 0.78f else 0.43f), maxHeight * 0.72f, 236.dp)
                if (diameter > 0.dp) {
                    GlassStarCore(name, panel?.open, Modifier.size(diameter))
                }
            }
        }

        val dialogue = if (sideBySide) {
            Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.6f)
        } else {
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = dialogueHeight)
        }
        val shade = MaterialTheme.colorScheme.surface
        val contrast = if (hasPortrait && !sideBySide) Modifier.background(
            Brush.verticalGradient(0f to Color.Transparent, 0.22f to shade.copy(alpha = 0.9f), 1f to shade)
        ).padding(top = minOf(40.dp, dialogueHeight * .18f)) else Modifier
        StageDialogue(
            name = name,
            period = scene,
            latest = latest,
            stream = stream,
            replying = replying,
            onMessageLongPress = onMessageLongPress,
            modifier = dialogue.then(contrast).padding(horizontal = when {
                sideBySide -> 12.dp
                maxWidth < 360.dp || line > 36.dp -> 18.dp
                else -> 24.dp
            }, vertical = if (sideBySide || maxHeight < 320.dp) 4.dp else 16.dp)
        )
    }
}

/** Four tapered rays, shared by the speaker mark and the optical center of the lens. */
@Composable
internal fun ChatStar(modifier: Modifier, color: Color) {
    Spacer(modifier.drawWithCache {
        val r = size.minDimension * 0.5f
        val x = size.center.x
        val y = size.center.y
        val neck = r * 0.19f
        val star = Path().apply {
            moveTo(x, y - r)
            cubicTo(x + neck, y - neck, x + neck, y - neck, x + r, y)
            cubicTo(x + neck, y + neck, x + neck, y + neck, x, y + r)
            cubicTo(x - neck, y + neck, x - neck, y + neck, x - r, y)
            cubicTo(x - neck, y - neck, x - neck, y - neck, x, y - r)
            close()
        }
        onDrawBehind { drawPath(star, color) }
    })
}

/** A translucent lens, not a bitmap: the scene's light remains visible through its center. */
@Composable
private fun GlassStarCore(name: String, onOpen: (() -> Unit)?, modifier: Modifier) {
    val tokens = LocalVisualTheme.current.tokens
    val night = tokens.backdrop.isDark
    val refractionTint = when (LocalVisualCustomization.current.fluxTheme) {
        "glacier" -> Color(0xFF19BAE8)
        "dawn" -> Color(0xFFFFAE68)
        else -> if (night) Color(0xFF337BEE) else Color(0xFFB8C3EA)
    }
    val light = lerp(tokens.accent, Color.White, if (night) 0.6f else 0.82f)
    val poolTint = lerp(tokens.accent, refractionTint, 0.72f)
    val edge = if (night) light else tokens.accent
    val action = if (onOpen != null) Modifier.semantics { role = Role.Button }
        .pressableV5(onOpen, isNight = night, outlineShape = CircleShape, onClickLabel = "角色形象") else Modifier
    Box(modifier.semantics { contentDescription = "$name 的星核" }.drawWithCache {
        val r = (size.minDimension * 0.5f).coerceAtLeast(1f)
        val c = size.center
        val halo = Brush.radialGradient(listOf(poolTint.copy(alpha = 0.32f), Color.Transparent), c, r * 1.55f)
        val lens = Brush.radialGradient(
            0f to poolTint.copy(alpha = 0.24f), 0.72f to poolTint.copy(alpha = 0.12f),
            0.91f to tokens.backdrop.baseEnd.copy(alpha = 0.35f), 0.98f to light.copy(alpha = 0.32f),
            1f to edge.copy(alpha = 0.48f), center = c, radius = r
        )
        val pool = Brush.radialGradient(
            0f to light.copy(alpha = 0.82f), 0.26f to poolTint.copy(alpha = 0.68f),
            1f to Color.Transparent, center = c + Offset(r * 0.26f, r * 0.32f), radius = r * 0.8f
        )
        val reflection = Brush.radialGradient(listOf(light.copy(alpha = 0.46f), Color.Transparent),
            c - Offset(r * 0.63f, r * 0.8f), r * 0.76f)
        val refraction = Brush.linearGradient(
            0f to Color.Transparent, 0.41f to Color.Transparent, 0.5f to light.copy(alpha = 0.2f),
            0.61f to Color.Transparent, 1f to Color.Transparent,
            start = c + Offset(r * 0.46f, -r), end = c + Offset(-r * 0.46f, r)
        )
        val rim = Brush.sweepGradient(
            0f to edge.copy(alpha = 0.22f), 0.13f to light.copy(alpha = 0.9f),
            0.34f to edge.copy(alpha = 0.18f), 0.55f to edge.copy(alpha = 0.5f),
            0.65f to Color.White, 0.8f to edge.copy(alpha = 0.55f), 1f to edge.copy(alpha = 0.22f), center = c
        )
        val outer = Stroke(r * 0.026f)
        val inner = Stroke(r * 0.009f)
        onDrawBehind {
            drawCircle(halo, r * 1.55f)
            drawCircle(lens, r)
            drawCircle(pool, r)
            drawCircle(reflection, r)
            drawCircle(refraction, r * 0.96f)
            drawCircle(rim, r * 0.986f, style = outer)
            drawCircle(rim, r * 0.925f, alpha = 0.42f, style = inner)
        }
    }.then(action), contentAlignment = Alignment.Center) {
        ChatStar(Modifier.fillMaxSize(0.24f), if (night) Color.White else tokens.contentPrimary)
    }
}

private val stageClock = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun StageDialogue(
    name: String,
    period: ScenePeriod,
    latest: Message?,
    stream: ActiveStreamState?,
    replying: Boolean,
    onMessageLongPress: (Message) -> Unit,
    modifier: Modifier
) {
    // The stream can arrive before its Room row. Never label it with the user's timestamp or actions.
    val fromUser = stream == null && latest?.role == MessageRole.USER
    val raw = stream?.text ?: latest?.content.orEmpty()
    val parsed = remember(raw, fromUser) {
        if (!fromUser && raw.isNotBlank()) MessageContentParser.parse(raw) else null
    }
    val action = if (stream != null || fromUser) null else latest?.action ?: parsed?.action
    val dialogue = when {
        fromUser && !latest?.imageUrl.isNullOrBlank() && raw.isBlank() -> "已发送图片"
        fromUser -> raw.trim()
        parsed != null && parsed.dialogue.isNotBlank() -> parsed.dialogue
        !action.isNullOrBlank() -> "……"
        replying -> "正在思考…"
        else -> "在下方输入消息，开始对话"
    }
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyLarge
    val stored = latest?.takeIf { stream == null }
    val actions = if (stored != null) Modifier.bubbleLongPress { onMessageLongPress(stored) } else Modifier
    BoxWithConstraints(modifier.then(actions)) {
        val line = with(LocalDensity.current) { body.lineHeight.toDp() }
        val compact = maxHeight < 48.dp + line * 2
        val showPeriod = maxWidth >= 260.dp && line <= 36.dp
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!compact) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatStar(Modifier.size(14.dp), colors.onPrimaryContainer)
                    Text(if (fromUser) "我" else name, style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (stored != null) {
                        val time = remember(stored.timestamp) {
                            stageClock.format(Instant.ofEpochMilli(stored.timestamp).atZone(ZoneId.systemDefault()))
                        }
                        Text("/    $time", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    if (showPeriod) {
                        Text(period.label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            key(stream?.assistantMessageId ?: latest?.id) {
                val followTail = remember { stream != null }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = followTail)
                    .semantics { if (stream == null) liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (compact && fromUser) "我：$dialogue" else dialogue, color = colors.onSurface,
                        style = if (compact || line > 36.dp) body else body.copy(fontSize = body.fontSize * 1.2f, lineHeight = body.lineHeight * 1.3f))
                    if (!action.isNullOrBlank()) {
                        Text(action, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
