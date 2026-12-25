package com.companion.cc.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.ResolvedCharacterAvatar
import com.companion.cc.ui.components.CompanionAvatar
import kotlinx.coroutines.flow.StateFlow

/** The stage occupies only the viewport between the shared header and composer. */
@Composable
internal fun ImmersiveChat(
    name: String,
    character: ChatCharacter?,
    avatar: ResolvedCharacterAvatar,
    panel: PortraitPanel?,
    emotion: StateFlow<EmotionalState>,
    replying: Boolean,
    latest: Message?,
    stream: ActiveStreamState?,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.clipToBounds().semantics { paneTitle = "沉浸模式" }) {
        // Keep the portrait in one composition as the keyboard changes the available aspect ratio.
        val sideBySide = maxWidth > maxHeight * 1.3f
        val art = if (sideBySide) {
            Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.4f)
        } else {
            // Let the lower part of a full-length figure extend behind the dialogue panel.
            val inset = if (panel?.album?.visible == true) 0.dp else minOf(maxHeight * 0.34f, 184.dp)
            Modifier.fillMaxSize().padding(bottom = inset)
        }
        val colors = MaterialTheme.colorScheme
        BoxWithConstraints(art.spotlight(colors.primary, colors.tertiary), contentAlignment = Alignment.Center) {
            if (panel != null && panel.album.visible) {
                ImmersivePortrait(panel, emotion, replying, Modifier.fillMaxSize())
            } else {
                val diameter = minOf(maxWidth, maxHeight, 416.dp) * 0.48f
                if (diameter > 0.dp) {
                    val fallback = remember(character, avatar) {
                        character?.let { CharacterAvatarResolver.resolve(it, avatar.avatarUrl) } ?: avatar
                    }
                    // Opening a stage must not fetch an external image from an imported character card.
                    val localUrl = fallback.avatarUrl?.takeIf {
                        it.startsWith('/') || it.startsWith("content://") || it.startsWith("file://") ||
                            it.startsWith("android.resource://")
                    }
                    Box(Modifier.clearAndSetSemantics { contentDescription = "$name 的头像" }) {
                        CompanionAvatar(avatarUrl = localUrl, emoji = fallback.emoji, size = diameter)
                    }
                }
            }
        }

        val dialogue = if (sideBySide) {
            Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.6f)
        } else {
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth()
                .heightIn(max = maxOf(148.dp, maxHeight * 0.38f))
        }
        StageDialogue(
            name = name,
            latest = latest,
            stream = stream,
            replying = replying,
            onHistory = onHistory,
            modifier = dialogue.padding(horizontal = if (sideBySide) 8.dp else 16.dp, vertical = 8.dp)
        )
    }
}

/** Quiet, theme-tinted orbital light behind either a transparent portrait or a circular avatar. */
private fun Modifier.spotlight(primary: Color, accent: Color) = drawWithCache {
    val radius = size.minDimension * 0.5f
    val glow = Brush.radialGradient(
        colors = listOf(primary.copy(alpha = 0.28f), accent.copy(alpha = 0.12f), Color.Transparent),
        radius = radius.coerceAtLeast(1f)
    )
    val line = Stroke(1.dp.toPx())
    onDrawBehind {
        drawCircle(glow, radius)
        drawCircle(primary.copy(alpha = 0.22f), radius * 0.64f, style = line)
        drawCircle(accent.copy(alpha = 0.14f), radius * 0.89f, style = line)
        drawCircle(primary.copy(alpha = 0.68f), 3.dp.toPx(), center + Offset(radius * 0.384f, -radius * 0.512f))
        drawCircle(accent.copy(alpha = 0.58f), 4.dp.toPx(), center + Offset(-radius * 0.712f, radius * 0.534f))
    }
}

@Composable
private fun StageDialogue(
    name: String,
    latest: Message?,
    stream: ActiveStreamState?,
    replying: Boolean,
    onHistory: () -> Unit,
    modifier: Modifier
) {
    // Room may replace the transient assistant row while generation is in progress. Render
    // the stream itself until commit, never the empty row or an older stored reply.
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
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = colors.surface.copy(alpha = 0.96f),
        contentColor = colors.onSurface,
        tonalElevation = 3.dp
    ) {
        BoxWithConstraints {
            val compact = maxHeight < 112.dp
            Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 12.dp)) {
                if (!compact) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (fromUser) "我" else name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onHistory) {
                            Icon(Icons.Default.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("全部消息", maxLines = 1)
                        }
                    }
                }
                key(stream?.assistantMessageId ?: latest?.id) {
                    // Pin a live response to its tail without restarting a reveal on each chunk.
                    // A stored message opens at the beginning. Both are scrollable in full.
                    val followTail = remember { stream != null }
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState(), reverseScrolling = followTail)
                            .semantics { if (stream == null) liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (compact && fromUser) "我：$dialogue" else dialogue,
                            color = colors.onSurface,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (!action.isNullOrBlank()) {
                            Text(action, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
