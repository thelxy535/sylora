package com.companion.cc.ui.theme

import androidx.compose.ui.draw.drawWithCache
import com.companion.cc.ui.designsystem.MaterialStyle
import com.companion.cc.ui.designsystem.materialBacking
import com.companion.cc.ui.designsystem.materialFill
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt

/** Scene geometry shared by glass surfaces so their backdrop replicas align. */
@Stable
private class GlassSceneState {
    var size by mutableStateOf(IntSize.Zero)
    var coordinates: LayoutCoordinates? by mutableStateOf(null)

    fun update(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        size = coordinates.size
    }

    fun offsetOf(surfaceCoordinates: LayoutCoordinates): Offset {
        val sceneCoordinates = coordinates
        return if (sceneCoordinates != null && sceneCoordinates.isAttached) {
            // Dialogs and popups are rendered in a separate Compose hierarchy.
            // Compose throws when localPositionOf crosses that boundary; those
            // surfaces should use the local fallback recipe instead of crashing.
            runCatching {
                sceneCoordinates.localPositionOf(surfaceCoordinates, Offset.Zero)
            }.getOrDefault(Offset.Zero)
        } else {
            Offset.Zero
        }
    }
}

private val LocalGlassScene = staticCompositionLocalOf<GlassSceneState?> { null }

internal object GlassTouchOptics {
    fun replicaOffset(sceneOffset: Offset): IntOffset = IntOffset(
        x = -sceneOffset.x.roundToInt(),
        y = -sceneOffset.y.roundToInt()
    )

    fun clampPoint(x: Float, y: Float, width: Float, height: Float): Offset = Offset(
        x.coerceIn(0f, width),
        y.coerceIn(0f, height)
    )

    fun opposingPoint(x: Float, y: Float, width: Float, height: Float): Offset = Offset(
        (width - x).coerceIn(0f, width),
        (height - y).coerceIn(0f, height)
    )

    fun edgeProximity(x: Float, y: Float, width: Float, height: Float, band: Float): Float {
        val distance = minOf(x, y, width - x, height - y)
        return ((band - distance) / band).coerceIn(0f, 1f)
    }
}

/**
 * Single application-owned backdrop. Route scenes provide theme metadata only;
 * this host keeps the full-screen layer alive while content transitions.
 */
@Composable
fun AppBackdropHost(
    route: VisualRoute,
    companionId: String? = null,
    modifier: Modifier = Modifier,
    mainTab: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val rootTheme = LocalVisualTheme.current
    val customization = LocalVisualCustomization.current
    val effectTier = rootTheme.effectTier
    val backdrop = remember(
        rootTheme.tokens.backdrop.isDark,
        route,
        companionId,
        customization,
        effectTier
    ) {
        VisualThemeResolver.resolve(
            isDark = rootTheme.tokens.backdrop.isDark,
            route = route,
            companionId = companionId,
            customization = customization,
            effectTier = effectTier
        ).tokens.backdrop
    }

    val scene = remember { FluxScene() }
    val custom = backdrop.userBackdrop.managedImageReference != null
    val animate = backdrop.motionScale > 0f
    RunFluxClock(scene, animate)
    CompositionLocalProvider(LocalFluxScene provides scene) {
        Box(modifier = modifier.fillMaxSize().then(if (animate) Modifier.fluxTouch(scene) else Modifier)) {
            if (custom) {
                AdaptiveBackdropLayer(backdrop, Modifier.matchParentSize())
            } else {
                FluxField(scene, backdrop, route, animate, mainTab)
            }
            content()
        }
    }
}

/**
 * Route-scoped visual root. It provides a companion-aware theme to child glass
 * surfaces while the application shell owns the full-screen backdrop.
 */
@Composable
fun VisualScene(
    route: VisualRoute,
    companionId: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val rootTheme = LocalVisualTheme.current
    val customization = LocalVisualCustomization.current
    val routeTheme = remember(
        rootTheme.tokens.backdrop.isDark,
        rootTheme.effectTier,
        route,
        companionId,
        customization
    ) {
        VisualThemeResolver.resolve(
            isDark = rootTheme.tokens.backdrop.isDark,
            route = route,
            companionId = companionId,
            customization = customization,
            effectTier = rootTheme.effectTier
        )
    }
    val sceneState = remember { GlassSceneState() }
    val typography = MaterialTheme.typography
    val shapes = MaterialTheme.shapes

    CompositionLocalProvider(
        LocalVisualTheme provides routeTheme,
        LocalGlassScene provides sceneState
    ) {
        MaterialTheme(
            colorScheme = routeTheme.materialColors,
            typography = typography,
            shapes = shapes
        ) {
            // 场景级默认文字色：未显式给色的 Text 跟随路由主题（V9PM）。
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides routeTheme.tokens.contentPrimary
            ) {
                Box(
                    modifier = modifier
                        .fillMaxSize()
                        .onGloballyPositioned(sceneState::update)
                ) {
                    content()
                }
            }
        }
    }
}

/** Draws the controlled route backdrop once; glass surfaces can reproduce it safely. */
@Composable
fun AdaptiveBackdropLayer(
    backdrop: BackdropSpec,
    modifier: Modifier = Modifier
) {
    // Switch ink and canvas together. Cache the two pools of light, not a screen-sized bitmap.
    Box(modifier = modifier.drawWithCache {
        val wash = Brush.linearGradient(listOf(backdrop.baseStart, backdrop.baseEnd))
        val radius = size.minDimension.coerceAtLeast(1f)
        val primary = Brush.radialGradient(
            listOf(backdrop.primaryBloom, Color.Transparent),
            center = Offset(size.width * 0.08f, size.height * 0.06f), radius = radius * 0.92f
        )
        val secondary = Brush.radialGradient(
            listOf(backdrop.secondaryBloom, Color.Transparent),
            center = Offset(size.width * 0.95f, size.height * 0.66f), radius = radius * 0.82f
        )
        onDrawBehind {
            drawRect(wash)
            drawRect(primary)
            drawRect(secondary)
        }
    }) {
        val userBackdrop = backdrop.userBackdrop
        if (userBackdrop.managedImageReference != null) {
            AsyncImage(
                model = userBackdrop.managedImageReference,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = userBackdrop.imageOpacity,
                modifier = Modifier.fillMaxSize()
            )
            val scrim = if (backdrop.isDark) Color.Black else Color.White
            Box(Modifier.matchParentSize().background(scrim.copy(alpha = userBackdrop.scrimOpacity)))
        }
    }
}

/**
 * A reusable structural glass surface. On the full tier it blurs an aligned,
 * owned replica of the scene backdrop; compact list items should use the
 * default static recipe rather than instantiate this for every row.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    useStrongFill: Boolean = false,
    fillOverride: androidx.compose.ui.graphics.Color? = null,
    borderOverride: androidx.compose.ui.graphics.Color? = null,
    enableTouchFeedback: Boolean = false,
    enableBackdropBlur: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val visualTheme = LocalVisualTheme.current
    val scene = LocalGlassScene.current
    val effectProfile = LocalGlassEffectProfile.current
    var surfaceOffset by remember { mutableStateOf(Offset.Zero) }
    val glass = visualTheme.tokens.glass
    // The live field is drawn once. Never create another frame clock for a glass replica.
    val material = LocalSurfaceMaterial.current
    val matte = material == MaterialStyle.MATTE
    val shouldBlur = material == MaterialStyle.GLASS && enableBackdropBlur && !useStrongFill && glass.usesBackdropBlur &&
        visualTheme.tokens.backdrop.userBackdrop.managedImageReference != null &&
        effectProfile.backdropBackend != GlassBackdropBackend.NONE &&
        scene != null && scene.size != IntSize.Zero
    val fill = when {
        material != MaterialStyle.GLASS -> materialFill(strong = useStrongFill)
        useStrongFill -> glass.strongFill
        shouldBlur -> glass.fill
        visualTheme.tokens.backdrop.userBackdrop.managedImageReference == null &&
            visualTheme.effectTier == GlassEffectTier.IMMERSIVE -> glass.fill.copy(alpha = glass.fill.alpha * .73f)
        else -> glass.compactFill
    }
    val resolvedFill = fillOverride ?: fill
    val edge = borderOverride ?: glass.border
    val optical = (material == MaterialStyle.GLASS || material == MaterialStyle.LIQUID) &&
        visualTheme.effectTier != GlassEffectTier.STEADY && !useStrongFill
    val rim = remember(edge, optical) {
        if (optical) Brush.linearGradient(listOf(Color.White.copy(alpha = .56f), edge, edge.copy(alpha = .08f), edge))
        else androidx.compose.ui.graphics.SolidColor(edge)
    }
    var pressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var touchPosition by remember { mutableStateOf(Offset.Unspecified) }
    val motion = enableTouchFeedback && optical && visualTheme.effectTier == GlassEffectTier.IMMERSIVE
    val transform = if (motion) {
        val pressScale by animateFloatAsState(
            targetValue = if (pressed) glass.pressScale else 1f,
            animationSpec = tween(durationMillis = if (pressed) 90 else effectProfile.releaseDurationMillis),
            label = "glassPressScale"
        )
        Modifier.graphicsLayer { scaleX = pressScale; scaleY = pressScale }
    } else Modifier

    Box(
        modifier = modifier
            .then(transform)
            .then(if (!matte && visualTheme.effectTier == GlassEffectTier.IMMERSIVE) {
                Modifier.shadow(3.dp, shape, clip = false, ambientColor = glass.shadow, spotColor = glass.shadow)
            } else Modifier)
            .clip(shape)
            .materialBacking(resolvedFill)
            .border(1.dp, rim, shape)
            .then(if (optical) Modifier.drawWithCache {
                val sheen = Brush.linearGradient(listOf(glass.highlight, Color.Transparent, glass.highlight.copy(alpha = .04f)))
                val edgeLight = Brush.horizontalGradient(listOf(Color.Transparent, glass.highlight.copy(alpha = .72f), Color.Transparent))
                onDrawBehind {
                    drawRect(sheen)
                    // A quiet upper bevel gives still surfaces depth without adding another layer or clock.
                    drawLine(edgeLight, Offset(size.width * .14f, 1.dp.toPx()),
                        Offset(size.width * .86f, 1.dp.toPx()), 0.65.dp.toPx())
                }
            } else Modifier)
            .then(if (enableTouchFeedback && optical) Modifier.pointerInput(effectProfile.followsPointer) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    dragging = false
                    touchPosition = down.position
                    try {
                        if (effectProfile.followsPointer) {
                            do {
                                val event = awaitPointerEvent()
                                event.changes.firstOrNull()?.let {
                                    if (it.pressed) {
                                        dragging = true
                                        touchPosition = it.position
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } else {
                            waitForUpOrCancellation()
                        }
                    } finally {
                        pressed = false
                        dragging = false
                        touchPosition = Offset.Unspecified
                    }
                }
            } else Modifier)
            .drawWithContent {
                drawContent()
                if (enableTouchFeedback && (pressed || dragging) && touchPosition != Offset.Unspecified) {
                    val contact = GlassTouchOptics.clampPoint(
                        touchPosition.x, touchPosition.y, size.width, size.height
                    )
                    val opposing = GlassTouchOptics.opposingPoint(
                        contact.x, contact.y, size.width, size.height
                    )
                    val edgeAlpha = glass.edgeResponseAlpha * GlassTouchOptics.edgeProximity(
                        contact.x, contact.y, size.width, size.height, 28f
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glass.highlight.copy(alpha = glass.contactHighlightAlpha),
                                glass.contactTint.copy(alpha = edgeAlpha),
                                androidx.compose.ui.graphics.Color.Transparent
                            ),
                            center = contact,
                            radius = glass.contactRadiusDp.dp.toPx()
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glass.shadow.copy(alpha = glass.contactShadeAlpha),
                                androidx.compose.ui.graphics.Color.Transparent
                            ),
                            center = opposing,
                            radius = glass.contactRadiusDp.dp.toPx() * 0.9f
                        )
                    )
                }
            }
            .then(if (shouldBlur) Modifier.onGloballyPositioned { coordinates ->
                surfaceOffset = scene?.offsetOf(coordinates) ?: Offset.Zero
            } else Modifier)
    ) {
        if (shouldBlur) {
            AlignedBackdropReplica(
                modifier = Modifier.matchParentSize(),
                sceneSize = scene?.size ?: IntSize.Zero,
                sceneOffset = surfaceOffset,
                backdrop = visualTheme.tokens.backdrop,
                blurRadius = glass.blurRadiusDp.dp,
                backdropDetail = glass.backdropDetail * (1f - resolvedFill.alpha),
                shape = shape
            )
        }

        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface
        ) {
            Box(
                modifier = Modifier.padding(contentPadding),
                content = content
            )
        }
    }
}

/** Readable, non-blurred glass recipe for repeated cards and list rows. */
@Composable
fun CompactGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    fillOverride: androidx.compose.ui.graphics.Color? = null,
    color: androidx.compose.ui.graphics.Color? = null,
    borderOverride: androidx.compose.ui.graphics.Color? = null,
    @Suppress("UNUSED_PARAMETER") tonalElevation: Dp = 0.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val visualTheme = LocalVisualTheme.current
    val fill = fillOverride ?: color ?: materialFill()
    val border = borderOverride ?: visualTheme.tokens.glass.border

    Box(
        modifier = modifier
            .clip(shape)
            .materialBacking(fill)
            .border(0.5.dp, border, shape)
            .then(
                if (onClick != null) {
                    Modifier.tactileClickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
    ) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface
        ) {
            content()
        }
    }
}

@Composable
private fun AlignedBackdropReplica(
    modifier: Modifier,
    sceneSize: IntSize,
    sceneOffset: Offset,
    backdrop: BackdropSpec,
    blurRadius: Dp,
    backdropDetail: Float,
    shape: Shape
) {
    val density = LocalDensity.current
    val width = with(density) { sceneSize.width.toDp() }
    val height = with(density) { sceneSize.height.toDp() }

    Box(
        modifier = modifier.clip(shape)
    ) {
        Box(
            modifier = Modifier
                .requiredSize(width, height)
                .offset {
                    GlassTouchOptics.replicaOffset(sceneOffset)
                }
                .graphicsLayer { alpha = backdropDetail.coerceIn(0f, 1f) }
                .blur(blurRadius)
        ) {
            AdaptiveBackdropLayer(
                backdrop = backdrop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun GlassDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    content: @Composable () -> Unit
) {
    GlassSurface(
        modifier = modifier,
        shape = shape,
        useStrongFill = true,
        content = { content() }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null
) {
    Dialog(onDismissRequest = onDismissRequest) {
        GlassDialogSurface(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(24.dp)) {
                icon?.let {
                    it()
                    Spacer(modifier = Modifier.padding(top = 12.dp))
                }
                if (title != null) ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                if (title != null && text != null) {
                    Spacer(modifier = Modifier.padding(top = 12.dp))
                }
                if (text != null) ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                Spacer(modifier = Modifier.padding(top = 20.dp))
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
fun AppPanel(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable BoxScope.() -> Unit
) = GlassSurface(
    modifier = modifier,
    shape = MaterialTheme.shapes.large,
    contentPadding = contentPadding,
    content = content
)

@Composable
fun GlassBottomDock(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(8.dp),
    content: @Composable BoxScope.() -> Unit
) = GlassSurface(
    modifier = modifier,
    // V9PM：Dock 四角统一连续大 R（原来只有顶部两角 26dp，底部边缘不一致）
    shape = com.companion.cc.ui.designsystem.smoothCorner(34.dp),
    contentPadding = contentPadding,
    useStrongFill = true,
    content = content
)
