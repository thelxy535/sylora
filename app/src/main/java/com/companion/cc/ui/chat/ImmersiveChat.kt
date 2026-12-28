package com.companion.cc.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.bubbleLongPress
import com.companion.cc.ui.designsystem.smoothCorner
import com.companion.cc.ui.designsystem.staggerRise
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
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
    listening: Boolean,
    speaking: Boolean,
    drafting: Boolean,
    latest: Message?,
    stream: ActiveStreamState?,
    onMessageLongPress: (Message) -> Unit,
    modifier: Modifier = Modifier
) {
    val scene = currentScene()
    val colors = MaterialTheme.colorScheme
    val tokens = LocalVisualTheme.current.tokens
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
            val glow = Brush.radialGradient(
                listOf(light.copy(alpha = if (tokens.backdrop.isDark) 0.22f else 0.16f), Color.Transparent),
                center = Offset(size.width * x, size.height * 0.18f),
                radius = size.maxDimension.coerceAtLeast(1f) * 0.86f
            )
            onDrawBehind { drawRect(glow) }
        }
        .staggerRise(played = true, index = 0, durationMillis = AuroraDuration.Select)) {
        val stageWidth = maxWidth
        val stageHeight = maxHeight
        val body = MaterialTheme.typography.bodyLarge
        val line = with(LocalDensity.current) { body.lineHeight.toDp() }
        val sideBySide = stageWidth >= 300.dp && stageWidth > stageHeight * 1.25f
        val portrait = panel?.takeIf { it.album.visible }
        val tight = stageHeight < 280.dp || line > 36.dp
        val gutter = if (stageWidth < 360.dp || line > 36.dp) 12.dp else 16.dp
        val bottomGap = if (stageHeight < 280.dp) 4.dp else 10.dp
        val cardPadH = if (stageWidth < 360.dp || line > 36.dp || sideBySide) 14.dp else 18.dp
        val cardPadV = if (stageHeight >= 320.dp && line <= 36.dp) 14.dp else 10.dp
        val cardShape = smoothCorner(28.dp)
        val cardPadding = PaddingValues(horizontal = cardPadH, vertical = cardPadV)
        val shade = colors.surface

        if (sideBySide) {
            // Landscape and tall IME: keep the figure/core and the dialogue in separate columns.
            val artShare = if (tight) 0.34f else 0.4f
            val vertical = if (tight) 4.dp else 10.dp
            Row(Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    Modifier.weight(artShare).fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    if (portrait != null) {
                        ImmersivePortrait(portrait, emotion, replying, Modifier.fillMaxSize(), latest)
                    } else {
                        val fit = minOf(maxWidth, maxHeight)
                        if (fit >= 48.dp) {
                            val target = minOf(maxWidth * 0.72f, maxHeight * 0.72f, 236.dp)
                            val diameter = minOf(maxOf(target, 48.dp), fit)
                            StageCore(
                                name, panel?.open, emotion, listening, replying, speaking, drafting, stream,
                                Modifier.size(diameter)
                            )
                        }
                    }
                }
                BoxWithConstraints(
                    Modifier.weight(1f - artShare).fillMaxHeight()
                        .padding(start = 2.dp, end = gutter, top = vertical, bottom = vertical),
                    contentAlignment = Alignment.Center
                ) {
                    DialogueCard(
                        name = name,
                        period = scene,
                        latest = latest,
                        stream = stream,
                        replying = replying,
                        onMessageLongPress = onMessageLongPress,
                        shape = cardShape,
                        contentPadding = cardPadding,
                        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight)
                    )
                }
            }
        } else if (portrait != null) {
            // Full-bleed artwork behind a bounded foreground card; never cover the top controls.
            val clearOfControls = (stageHeight - 56.dp).coerceAtLeast(48.dp)
            val cardCap = (stageHeight * 0.54f).coerceAtMost(clearOfControls)
            val cardMax = (cardCap - bottomGap).coerceAtLeast(0.dp)
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    ImmersivePortrait(portrait, emotion, replying, Modifier.fillMaxSize(), latest)
                    Box(Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.30f to Color.Transparent,
                            0.52f to shade.copy(alpha = 0.58f),
                            1f to shade.copy(alpha = 0.92f)
                        )
                    ))
                }
                DialogueCard(
                    name = name,
                    period = scene,
                    latest = latest,
                    stream = stream,
                    replying = replying,
                    onMessageLongPress = onMessageLongPress,
                    shape = cardShape,
                    contentPadding = cardPadding,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .widthIn(max = 672.dp).fillMaxWidth()
                        .padding(start = gutter, end = gutter, bottom = bottomGap)
                        .heightIn(max = cardMax)
                )
            }
        } else {
            // No portrait: the core gets its own weighted band above the card, so long text never covers it.
            val cardCap = (stageHeight * 0.54f).coerceAtLeast(0.dp)
            val cardMax = (cardCap - bottomGap).coerceAtLeast(0.dp)
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val fit = minOf(maxWidth, maxHeight)
                    if (fit >= 48.dp) {
                        val target = minOf(maxWidth * 0.46f, maxHeight * 0.78f, 236.dp)
                        val diameter = minOf(maxOf(target, 48.dp), fit)
                        StageCore(
                            name, panel?.open, emotion, listening, replying, speaking, drafting, stream,
                            Modifier.size(diameter)
                        )
                    }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DialogueCard(
                        name = name,
                        period = scene,
                        latest = latest,
                        stream = stream,
                        replying = replying,
                        onMessageLongPress = onMessageLongPress,
                        shape = cardShape,
                        contentPadding = cardPadding,
                        modifier = Modifier.widthIn(max = 672.dp).fillMaxWidth()
                            .padding(start = gutter, end = gutter, bottom = bottomGap)
                            .heightIn(max = cardMax)
                    )
                }
            }
        }
    }
}

/** The core observes the real conversation flags and the live emotion state only while it is on stage. */
@Composable
private fun StageCore(
    name: String,
    onOpen: (() -> Unit)?,
    emotion: StateFlow<EmotionalState>,
    listening: Boolean,
    replying: Boolean,
    speaking: Boolean,
    drafting: Boolean,
    stream: ActiveStreamState?,
    modifier: Modifier
) {
    val feeling by emotion.collectAsStateWithLifecycle()
    val state = coreState(listening, replying, speaking || !stream?.text.isNullOrBlank(), drafting, feeling)
    GlassStarCore(name, onOpen, modifier, state, feeling.energy)
}

/** V9PM glass foreground shared by all three stage arrangements. */
@Composable
private fun DialogueCard(
    name: String,
    period: ScenePeriod,
    latest: Message?,
    stream: ActiveStreamState?,
    replying: Boolean,
    onMessageLongPress: (Message) -> Unit,
    shape: Shape,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    GlassSurface(
        modifier = modifier,
        shape = shape,
        contentPadding = contentPadding,
        useStrongFill = true,
        enableTouchFeedback = false,
        enableBackdropBlur = false
    ) {
        StageDialogue(
            name = name,
            period = period,
            latest = latest,
            stream = stream,
            replying = replying,
            onMessageLongPress = onMessageLongPress,
            modifier = Modifier.fillMaxWidth()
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
    val parsed = remember(raw, fromUser, stream != null) {
        when {
            fromUser || raw.isBlank() -> null
            stream != null -> MessageContentParser.parseStream(raw)
            else -> MessageContentParser.parse(raw)
        }
    }
    val action = if (stream != null || fromUser) null else latest?.action ?: parsed?.action
    val placeholder = latest == null && stream == null
    val dialogue = when {
        fromUser && !latest?.imageUrl.isNullOrBlank() && raw.isBlank() -> "已发送图片"
        fromUser -> raw.trim()
        parsed != null && parsed.dialogue.isNotBlank() -> parsed.dialogue
        !action.isNullOrBlank() -> "……"
        replying -> "正在等待回复…"
        else -> "在下方输入消息，开始对话"
    }
    val colors = MaterialTheme.colorScheme
    val tint = LocalVisualTheme.current.tokens.accent
    val body = MaterialTheme.typography.bodyLarge
    val stored = latest?.takeIf { stream == null }
    val actions = if (stored != null) Modifier.bubbleLongPress { onMessageLongPress(stored) } else Modifier
    BoxWithConstraints(modifier.then(actions)) {
        val line = with(LocalDensity.current) { body.lineHeight.toDp() }
        val compact = maxHeight < 48.dp + line * 2
        val showPeriod = maxWidth >= 260.dp && line <= 36.dp
        val short = stored != null && !replying && raw.isNotBlank() && dialogue.length <= 48
        val textStyle = if (!compact && short && line <= 36.dp) {
            body.copy(fontSize = body.fontSize * 1.2f, lineHeight = body.lineHeight * 1.3f)
        } else body
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
            if (!compact) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChatStar(Modifier.size(13.dp), tint)
                    Text(
                        if (fromUser) "我" else name,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (stored != null) {
                        val time = remember(stored.timestamp) {
                            stageClock.format(Instant.ofEpochMilli(stored.timestamp).atZone(ZoneId.systemDefault()))
                        }
                        Text("·  $time", style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant, maxLines = 1)
                    }
                    if (showPeriod) {
                        Text(period.label, style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
            key(stream?.assistantMessageId ?: latest?.id) {
                val scroll = rememberScrollState()
                val streaming = stream != null
                val followTail = remember { mutableStateOf(streaming) }
                // Keep up with newly wrapped lines, not each token. Never race two scroll animations.
                LaunchedEffect(scroll, streaming) {
                    if (streaming) followTail.value = true
                    snapshotFlow { scroll.maxValue }.collect { max ->
                        if (followTail.value && max > 0 && max != Int.MAX_VALUE) scroll.scrollTo(max)
                    }
                }
                Column(
                    Modifier.fillMaxWidth()
                        .verticalScroll(scroll)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                followTail.value = false
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.none { it.pressed }) break
                                }
                                if (!scroll.canScrollForward) followTail.value = true
                            }
                        }
                        .semantics { if (stream == null) liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (compact && fromUser) "我：$dialogue" else dialogue,
                        color = if (placeholder) colors.onSurfaceVariant else colors.onSurface,
                        style = textStyle
                    )
                    if (!action.isNullOrBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.padding(top = 6.dp).width(2.dp).height(12.dp)
                                .background(tint.copy(alpha = 0.55f), RoundedCornerShape(1.dp)))
                            Text(
                                action,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
