package com.companion.cc.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.Mood
import com.companion.cc.ui.chat.components.label
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.designsystem.pressResponse
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalCoreMotion
import com.companion.cc.ui.theme.LocalFluxScene
import com.companion.cc.ui.theme.LocalSimpleMaterial
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction
import kotlin.math.cos
import kotlin.math.sin

/**
 * Home hero: one quiet glass stage that keeps the wanted character, real mood/life line,
 * latest message and chat CTA together. Text sits on the strong glass fill so it never lands
 * directly on the Flux highlight. Star-core and string-light marks use theme tokens only.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHero(
    item: HomeCharacterItem,
    localModel: Boolean?,
    summary: CompanionLifeSummary?,
    compact: Boolean,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onMute: () -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    val colors = MaterialTheme.colorScheme
    val message = item.lastMessage
    val action = if (message == null) "开始对话" else "继续对话"
    // Built-ins are always marked available. Don't infer live presence from that flag.
    val mood = message
        ?.takeIf { it.role == MessageRole.ASSISTANT && !item.hasUnreadMessage }
        ?.emotion
        ?.let { name -> Mood.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.label() }
    val status = when {
        summary?.resting == true -> "此刻 · 休息中"
        summary != null -> "此刻 · ${summary.mood}"
        mood != null -> "上次对话 · $mood"
        else -> null
    }
    val heroStyle = if (compact) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displaySmall
    val shape = RoundedCornerShape(if (compact) 24.dp else 28.dp)
    val innerShape = RoundedCornerShape(if (compact) 16.dp else 18.dp)
    val hairline = if (tokens.backdrop.isDark) Color.White.copy(alpha = .10f) else tokens.contentPrimary.copy(alpha = .08f)

    val previewLabel: String
    val previewBody: String
    when {
        message == null -> {
            previewLabel = "最近对话"
            previewBody = "还没有消息，打个招呼吧"
        }
        item.hasUnreadMessage -> {
            // Keep unread text out of the hero, matching the row and search privacy rule.
            previewLabel = "新消息"
            previewBody = "点开查看并回复"
        }
        else -> {
            previewLabel = "最近对话"
            val body = message.content.trim().ifBlank {
                if (!message.imageUrl.isNullOrBlank()) "一张图片" else "最近有一条消息"
            }
            previewBody = if (message.role == MessageRole.USER) "你：$body" else body
        }
    }

    var menu by remember(item.character.id) { mutableStateOf(false) }
    var expanded by remember(item.character.id) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val click = rememberTactileAction(action = onClick)
    val longPress = rememberTactileAction(gesture = TactileGesture.LONG_PRESS) { menu = true }

    GlassSurface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = shape,
        useStrongFill = true,
        enableBackdropBlur = false
    ) {
        Box(Modifier.fillMaxWidth()) {
            // Static brand wash: two string-light arcs and a soft ribbon on the star-core side.
            // It never reads a clock, so only the small core can animate.
            Box(Modifier.matchParentSize().drawWithCache {
                val accent = tokens.accent
                val night = tokens.backdrop.isDark
                val light = lerp(accent, Color.White, if (night) .55f else .42f)
                val ribbon = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        accent.copy(alpha = if (night) .18f else .12f),
                        Color.Transparent
                    ),
                    start = Offset(size.width * .48f, 0f),
                    end = Offset(size.width * 1.02f, size.height * .92f)
                )
                val stringA = Path().apply {
                    moveTo(size.width * .56f, -size.height * .05f)
                    cubicTo(size.width * .74f, size.height * .16f, size.width * .88f, size.height * .23f,
                        size.width * 1.03f, size.height * .29f)
                }
                val stringB = Path().apply {
                    moveTo(size.width * .68f, size.height * .74f)
                    cubicTo(size.width * .82f, size.height * .56f, size.width * .94f, size.height * .5f,
                        size.width * 1.03f, size.height * .45f)
                }
                val hair = .8.dp.toPx()
                onDrawBehind {
                    drawRect(ribbon)
                    drawPath(stringA, light.copy(alpha = if (night) .30f else .34f), style = Stroke(hair))
                    drawPath(stringB, accent.copy(alpha = if (night) .24f else .20f), style = Stroke(hair))
                }
            })
            Column(
                Modifier.fillMaxWidth().padding(
                    horizontal = if (compact) 16.dp else 22.dp,
                    vertical = if (compact) 12.dp else 18.dp
                )
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        if (message == null) "初次见面" else "上次聊到",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.2.sp,
                        color = tokens.contentSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (localModel != null) {
                        Text(
                            if (localModel) "本机对话" else "API 对话",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.contentSecondary,
                            maxLines = 1,
                            modifier = Modifier
                                .background(tokens.contentPrimary.copy(alpha = .06f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Box {
                        V9PMIconButton(
                            Icons.Outlined.MoreVert,
                            "${item.character.name}的会话选项",
                            { menu = true }
                        )
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (item.pinned) "取消置顶" else "置顶会话") },
                                onClick = { menu = false; onPin() }
                            )
                            DropdownMenuItem(
                                text = { Text(if (item.muted) "关闭免打扰" else "开启免打扰") },
                                onClick = { menu = false; onMute() }
                            )
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth()
                        .semantics {
                            role = Role.Button
                            contentDescription = "$action，${item.character.name}"
                        }
                        .combinedClickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClick = click,
                            onLongClickLabel = "会话操作",
                            onLongClick = longPress
                        )
                        .pressResponse(interaction, tokens.backdrop.isDark, innerShape)
                        .padding(vertical = 2.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                item.character.name,
                                color = tokens.contentPrimary,
                                style = heroStyle,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (status != null) Text(
                                    status,
                                    Modifier.weight(1f, fill = false),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.contentSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.pinned) {
                                    Icon(
                                        Icons.Outlined.PushPin,
                                        contentDescription = "已置顶",
                                        tint = tokens.contentSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                if (item.muted) {
                                    Icon(
                                        Icons.Outlined.NotificationsOff,
                                        contentDescription = "免打扰",
                                        tint = tokens.contentSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                        HomeStarCore(Modifier.size(if (compact) 58.dp else 74.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(
                        Modifier.fillMaxWidth()
                            .background(
                                tokens.contentPrimary.copy(alpha = if (tokens.backdrop.isDark) .06f else .045f),
                                RoundedCornerShape(14.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (item.hasUnreadMessage) {
                                Spacer(Modifier.size(6.dp).background(tokens.status.info, CircleShape))
                            }
                            Text(
                                previewLabel,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.hasUnreadMessage) tokens.contentPrimary else tokens.contentSecondary,
                                fontWeight = if (item.hasUnreadMessage) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                            message?.let {
                                Text(
                                    formatTimestamp(it.timestamp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.contentMuted,
                                    maxLines = 1
                                )
                            }
                        }
                        Text(
                            previewBody,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (message == null) tokens.contentSecondary else tokens.contentPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .background(colors.primaryContainer, CircleShape)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            action,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            Icons.Outlined.NorthEast,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (summary != null) {
                    Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                    Divider(color = hairline, thickness = .5.dp)
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                            .clickable(onClickLabel = "今日动态") { expanded = !expanded }
                            .padding(top = 8.dp, bottom = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HomeSpark(Modifier.size(10.dp), tint = tokens.accent)
                            Text(
                                "今日动态 · ${summary.activity}",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.contentPrimary,
                                maxLines = if (expanded) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = tokens.contentSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (expanded) {
                            Text(
                                "${summary.event}\n接下来想${summary.shortPlan}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.contentSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Star-core emblem with string-light orbits. When motion is allowed it borrows the single
 * shared Flux scene clock and reads it only inside draw, so only this small Canvas redraws.
 */
@Composable
internal fun HomeStarCore(modifier: Modifier = Modifier) {
    val tokens = LocalVisualTheme.current.tokens
    val night = tokens.backdrop.isDark
    val accent = tokens.accent
    val scene = if (LocalCoreMotion.current && !LocalSimpleMaterial.current) LocalFluxScene.current else null
    DisposableEffect(scene) {
        if (scene != null) scene.visibleCores++
        onDispose { if (scene != null) scene.visibleCores-- }
    }
    val light = lerp(accent, Color.White, if (night) .68f else .45f)
    val coreHi = lerp(accent, Color.White, if (night) .66f else .30f)
    val coreMid = lerp(accent, Color.White, if (night) .18f else .04f)
    val coreLo = lerp(accent, tokens.backdrop.baseEnd, if (night) .58f else .32f)
    val spark = if (night) Color.White else tokens.contentPrimary
    val quiet = if (night) Color.White.copy(alpha = .18f) else tokens.contentPrimary.copy(alpha = .12f)
    Spacer(modifier.drawWithCache {
        val r = size.minDimension * .5f
        val c = Offset(size.width * .52f, size.height * .5f)
        val halo = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = .30f), accent.copy(alpha = .09f), Color.Transparent),
            center = c,
            radius = r * 1.18f
        )
        val disc = Brush.radialGradient(
            colors = listOf(coreHi, coreMid, coreLo),
            center = Offset(c.x - r * .16f, c.y - r * .20f),
            radius = r * .92f
        )
        val orbitA = Size(r * 1.84f, r * .74f)
        val orbitATop = Offset(c.x - orbitA.width / 2f, c.y - orbitA.height / 2f)
        val orbitB = Size(r * 1.52f, r * 1.52f)
        val orbitBTop = Offset(c.x - orbitB.width / 2f, c.y - orbitB.height / 2f)
        val starR = r * .26f
        val neck = starR * .2f
        val star = Path().apply {
            moveTo(c.x, c.y - starR)
            cubicTo(c.x + neck, c.y - neck, c.x + neck, c.y - neck, c.x + starR, c.y)
            cubicTo(c.x + neck, c.y + neck, c.x + neck, c.y + neck, c.x, c.y + starR)
            cubicTo(c.x - neck, c.y + neck, c.x - neck, c.y + neck, c.x - starR, c.y)
            cubicTo(c.x - neck, c.y - neck, c.x - neck, c.y - neck, c.x, c.y - starR)
            close()
        }
        val thin = 1.05.dp.toPx()
        val hair = .7.dp.toPx()
        onDrawBehind {
            val tick = scene?.coreNanos ?: 0L
            val breath = if (scene != null) .5f - .5f * cos(tick * 1.5e-9f) else .4f
            val drift = if (scene != null) sin(tick * .55e-9f) else 0f
            drawCircle(brush = halo, radius = r * 1.18f, center = c)
            rotate(degrees = -24f + drift * 5f, pivot = c) {
                drawOval(
                    color = light.copy(alpha = .42f + .14f * breath),
                    topLeft = orbitATop,
                    size = orbitA,
                    style = Stroke(width = thin, cap = StrokeCap.Round)
                )
            }
            rotate(degrees = 32f - drift * 4f, pivot = c) {
                drawOval(
                    color = accent.copy(alpha = .26f),
                    topLeft = orbitBTop,
                    size = orbitB,
                    style = Stroke(width = hair)
                )
            }
            val coreRadius = r * (.40f + .015f * breath)
            drawCircle(brush = disc, radius = coreRadius, center = c)
            drawCircle(color = light.copy(alpha = .62f), radius = coreRadius, center = c, style = Stroke(width = thin))
            drawCircle(color = quiet, radius = r * .54f, center = c, style = Stroke(width = hair))
            scale(1f + .05f * breath, pivot = c) {
                drawPath(star, spark)
            }
            drawCircle(color = light, radius = r * .036f, center = Offset(c.x + r * .72f, c.y - r * .32f))
            drawCircle(color = accent, radius = r * .024f, center = Offset(c.x - r * .68f, c.y + r * .30f))
        }
    })
}

@Composable
internal fun HomeSpark(modifier: Modifier = Modifier, tint: Color = LocalVisualTheme.current.tokens.accent) {
    Spacer(modifier.drawWithCache {
        val r = size.minDimension * .5f
        val cx = size.width * .5f
        val cy = size.height * .5f
        val neck = r * .19f
        val star = Path().apply {
            moveTo(cx, cy - r)
            cubicTo(cx + neck, cy - neck, cx + neck, cy - neck, cx + r, cy)
            cubicTo(cx + neck, cy + neck, cx + neck, cy + neck, cx, cy + r)
            cubicTo(cx - neck, cy + neck, cx - neck, cy + neck, cx - r, cy)
            cubicTo(cx - neck, cy - neck, cx - neck, cy - neck, cx, cy - r)
            close()
        }
        onDrawBehind { drawPath(star, tint) }
    })
}

/** Quiet secondary entry for local models; visible below the hero/empty state, never a full-width CTA. */
@Composable
internal fun HomeModelEntry(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalVisualTheme.current.tokens
    GlassSurface(modifier = modifier, shape = CircleShape, enableBackdropBlur = false) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .pressableV5(onClick = onOpen, isNight = tokens.backdrop.isDark, outlineShape = CircleShape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Outlined.Download,
                contentDescription = null,
                tint = tokens.contentSecondary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                "本地模型推荐与下载",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.contentSecondary
            )
        }
    }
}

@Composable
internal fun HomeEmptyState(onNewChat: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalVisualTheme.current.tokens
    GlassSurface(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(28.dp),
        useStrongFill = true,
        enableBackdropBlur = false
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HomeStarCore(Modifier.size(44.dp))
                Text(
                    "和 TA 开始对话吧",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium,
                    color = tokens.contentPrimary
                )
            }
            Button(onClick = onNewChat, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("开始聊天")
            }
        }
    }
}
