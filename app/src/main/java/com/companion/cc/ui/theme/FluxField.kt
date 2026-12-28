package com.companion.cc.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.companion.cc.R
import com.companion.cc.domain.inference.localInferenceWorkload
import com.companion.cc.ui.designsystem.selectionMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.max
import kotlin.math.min

// One field for the whole window. NavHost may keep two destinations alive during a transition.
internal class FluxScene {
    var immersiveLayers by mutableIntStateOf(0)
    var visibleCores by mutableIntStateOf(0)
    var coreNanos by mutableLongStateOf(0L)
    var elapsedNanos by mutableLongStateOf(0L)
    var offset by mutableStateOf(Offset.Zero)
    var velocity = Offset.Zero
    var target = Offset.Zero
}

internal val LocalFluxScene = staticCompositionLocalOf<FluxScene?> { null }

@Composable
internal fun FluxImmersiveBackdrop(modifier: Modifier = Modifier) {
    val scene = LocalFluxScene.current
    DisposableEffect(scene) {
        if (scene != null) scene.immersiveLayers++
        onDispose { if (scene != null) scene.immersiveLayers-- }
    }
    val shade = LocalVisualTheme.current.tokens.backdrop.baseStart
    Box(modifier.fillMaxSize().drawWithCache {
        val wash = Brush.verticalGradient(0f to shade.copy(alpha = .35f), .32f to Color.Transparent,
            .51f to Color.Transparent, .82f to shade.copy(alpha = .86f), 1f to shade.copy(alpha = .68f))
        onDrawBehind { drawRect(wash) }
    })
}

internal fun Modifier.fluxTouch(scene: FluxScene): Modifier = pointerInput(scene) {
    try {
        awaitEachGesture {
            var pointer = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            while (true) {
                scene.target = Offset((pointer.position.x / size.width - .5f).coerceIn(-.5f, .5f),
                    (pointer.position.y / size.height - .5f).coerceIn(-.5f, .5f))
                pointer = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed } ?: break
            }
            scene.target = Offset.Zero
        }
    } finally { scene.target = Offset.Zero }
}

/** Keep the expensive field frozen during inference; only the small core gets a slower tick. */
@Composable
internal fun RunFluxClock(scene: FluxScene, animate: Boolean) {
    val cores = scene.visibleCores > 0
    if (!animate && !cores) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, scene, animate, cores) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (isActive) {
                val busy = localInferenceWorkload.sessions.value > 0
                if (busy && !cores) {
                    localInferenceWorkload.sessions.first { it == 0 }
                    last = 0L
                    continue
                }
                val now = withFrameNanos { it }
                if (last != 0L) {
                    val elapsed = (now - last).coerceIn(0L, 120_000_000L)
                    if (cores) scene.coreNanos += elapsed
                    if (animate && !busy) {
                        val dt = elapsed * 1e-9f
                        // One shared critically damped response; release returns to center without a snap.
                        val delta = scene.target - scene.offset
                        val acceleration = delta * 34f - scene.velocity * 11f
                        scene.velocity += acceleration * dt
                        scene.offset += scene.velocity * dt
                        if (delta.getDistanceSquared() < 1e-5f && scene.velocity.getDistanceSquared() < 1e-5f) {
                            scene.offset = scene.target
                            scene.velocity = Offset.Zero
                        }
                        scene.elapsedNanos += elapsed
                    }
                }
                last = now
                delay(if (busy) 82L else 32L)
            }
        }
    }
}

internal fun fluxArtwork(mode: String, dark: Boolean, immersive: Boolean): Int = when {
    mode == "glacier" -> if (immersive) R.drawable.flux_glacier_orbit else R.drawable.flux_glacier_horizon
    mode == "dawn" -> if (immersive) R.drawable.flux_dawn_orbit else R.drawable.flux_dawn_horizon
    mode == "light" || (mode != "dark" && !dark) ->
        if (immersive) R.drawable.flux_moon_orbit else R.drawable.flux_moon_horizon
    else -> if (immersive) R.drawable.flux_orbit else R.drawable.flux_horizon
}

// Both layers share a 1:2 artboard. In landscape, bound the vertical crop around
// the subject instead of losing the entire upper third to center-crop.
private object FieldScale : ContentScale {
    fun width(w: Float, h: Float) = max(w, h * .5f)
    fun height(w: Float, h: Float) = min(width(w, h) * 2f, h * 1.22f)
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor = ScaleFactor(
        width(dstSize.width, dstSize.height) / srcSize.width,
        height(dstSize.width, dstSize.height) / srcSize.height
    )
}

@Composable
internal fun FluxField(scene: FluxScene, backdrop: BackdropSpec, route: VisualRoute, animate: Boolean, mainTab: Boolean) {
    val immersive = route == VisualRoute.CHAT && scene.immersiveLayers > 0
    val artwork = fluxArtwork(LocalVisualCustomization.current.fluxTheme, backdrop.isDark, immersive)
    val anchor = if (immersive) .35f else .28f
    val overscan = 1.018f
    val intensity = when {
        immersive -> 1f
        // Keep the same sky under all four tabs, including launch → home. Custom images are resolved separately.
        mainTab || route == VisualRoute.HOME -> if (backdrop.isDark) .54f else .46f
        route == VisualRoute.CHAT -> if (backdrop.isDark) .22f else .32f
        else -> if (backdrop.isDark) .16f else .22f
    }
    // Only interpolate the same artwork. Changing theme or entering orbit swaps the plate and ink together.
    val exposure = if (animate) key(artwork) { selectionMotion(intensity) } else null
    Box(Modifier.fillMaxSize().background(backdrop.baseStart)) {
        AsyncImage(
            model = artwork, contentDescription = null, alpha = if (animate) 1f else intensity, contentScale = FieldScale,
            alignment = BiasAlignment(0f, 2f * anchor - 1f),
            modifier = Modifier.fillMaxSize().then(if (animate) Modifier.graphicsLayer {
                // Keep the plate stationary between gestures. Only the optics tick.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = exposure?.value ?: intensity
                scaleX = overscan
                scaleY = scaleX
                translationX = size.width * .012f * scene.offset.x
                translationY = size.height * .009f * scene.offset.y
            } else Modifier)
        )
        if (animate) {
            val band = if (immersive) .63f else .48f
            Box(Modifier.fillMaxWidth().fillMaxHeight(band).graphicsLayer().drawWithCache {
                val w = size.width
                val h = size.height / band
                val width = FieldScale.width(w, h) * overscan
                val height = FieldScale.height(w, h) * overscan
                val left = (w - width) * .5f
                val top = (h - height) * anchor + h * (overscan - 1f) * (anchor - .5f)
                val motion = fieldMotion(artwork, immersive)
                onDrawBehind {
                    val shift = scene.offset
                    val canvas = drawContext.canvas.nativeCanvas
                    val save = canvas.save()
                    canvas.translate(left + w * .012f * shift.x, top + h * .009f * shift.y)
                    canvas.scale(width / 1000f, height / 2000f)
                    // Read the clock here, not in composition: ticking should only redraw the optics.
                    val elapsed = scene.elapsedNanos
                    val breathing = .955f + .045f * kotlin.math.sin(elapsed * 4.3e-10f + .4f)
                    val light = exposure?.value ?: intensity
                    motion.draw(canvas, elapsed, light * light * backdrop.motionScale * breathing, shift)
                    canvas.restoreToCount(save)
                }
            })
        }
    }
}
