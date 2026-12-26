package com.companion.cc.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Shader as AndroidShader
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.companion.cc.ui.theme.LocalSurfaceMaterial
import com.companion.cc.ui.theme.LocalSimpleMaterial
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.theme.LocalVisualTheme

enum class MaterialStyle(val label: String) {
    GLASS("玻璃 Glass"),
    MATTE("雾面 Matte"),
    LIQUID("液态 Liquid"),
    FABRIC("织物 Fabric"),
    SANDBLASTED("磨砂 Sandblasted"),
}

@Composable
internal fun materialFill(style: MaterialStyle = LocalSurfaceMaterial.current, strong: Boolean = false): Color {
    val colors = MaterialTheme.colorScheme
    val tokens = LocalVisualTheme.current.tokens
    val glass = tokens.glass
    return when (style) {
        MaterialStyle.GLASS -> if (strong) glass.strongFill else glass.compactFill
        MaterialStyle.MATTE -> colors.surface
        MaterialStyle.FABRIC -> lerp(colors.surface, colors.surfaceVariant, .58f)
        MaterialStyle.SANDBLASTED -> lerp(colors.surface, tokens.accent, .065f)
        MaterialStyle.LIQUID -> if (strong) glass.strongFill else glass.fill
    }
}

// Tiles are independent of the surface size and theme. Never allocate a bitmap per bubble.
private val grain by lazy { createNoiseShader(64, .9f, 2, seed = 0x53414E44) }
private val weave by lazy { createFabricShader() }

internal fun materialTexture(style: MaterialStyle, onCore: Boolean): AndroidPaint? {
    if (style != MaterialStyle.FABRIC && style != MaterialStyle.SANDBLASTED) return null
    return AndroidPaint().apply {
        shader = if (style == MaterialStyle.FABRIC) weave else grain
        alpha = when {
            !onCore -> 30
            style == MaterialStyle.FABRIC -> 86
            else -> 52
        }
    }
}

/** Already clipped by the caller. Texture never covers foreground text. */
@Composable
internal fun Modifier.materialBacking(fill: Color = materialFill(), style: MaterialStyle = LocalSurfaceMaterial.current): Modifier {
    if (style == MaterialStyle.GLASS || style == MaterialStyle.MATTE) return background(fill)
    val tokens = LocalVisualTheme.current.tokens
    return drawWithCache {
        val texture = materialTexture(style, onCore = false)
        val pool = if (style == MaterialStyle.LIQUID) Brush.radialGradient(
            listOf(tokens.accent.copy(alpha = if (tokens.backdrop.isDark) .16f else .12f), Color.Transparent),
            center = Offset(size.width * .12f, 0f), radius = (size.width * .83f).coerceAtLeast(1f)
        ) else null
        val gleam = if (pool == null) null else Brush.linearGradient(
            .35f to Color.Transparent, .58f to Color.White.copy(alpha = .095f), .8f to Color.Transparent,
            start = Offset(size.width * .28f, 0f), end = Offset(size.width, size.height.coerceAtMost(size.width)))
        onDrawBehind {
            drawRect(fill)
            if (pool != null && gleam != null) { drawRect(pool); drawRect(gleam) }
            if (texture != null) drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, texture)
            }
        }
    }
}

@Composable
fun Modifier.materialSurface(style: MaterialStyle, isNight: Boolean, shape: Shape): Modifier {
    val tokens = LocalVisualTheme.current.tokens
    val glass = tokens.glass
    val glossy = style == MaterialStyle.GLASS || style == MaterialStyle.LIQUID
    val motion = !LocalSimpleMaterial.current && auroraMotionEnabled()
    var pressed by remember { mutableStateOf(false) }
    var point by remember { mutableStateOf(Offset.Zero) }
    val response = if (motion) animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(if (pressed) AuroraDuration.Press else glass.releaseDurationMillis),
        label = "surfaceLight"
    ) else null
    val contact = if (motion) Modifier.pointerInput(Unit) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                point = down.position
                pressed = true
                while (true) {
                    val touch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed } ?: break
                    point = touch.position
                }
                pressed = false
            }
        } finally { pressed = false }
    } else Modifier
    return then(contact).clip(shape).materialBacking(materialFill(style), style).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val edge = Stroke(1.5.dp.toPx())
        val rim = if (!glossy) SolidColor(glass.border) else Brush.linearGradient(
            listOf(Color.White.copy(alpha = if (isNight) .38f else .76f), glass.border, glass.border.copy(alpha = .10f), glass.border)
        )
        val sheen = if (glossy) Brush.verticalGradient(listOf(glass.highlight, Color.Transparent), endY = 96.dp.toPx()) else null
        val radius = (if (glossy) 116.dp else 74.dp).toPx()
        val light = if (response != null) Brush.radialGradient(
            listOf(tokens.accent.copy(alpha = if (glossy) .16f else .08f), Color.Transparent), Offset.Zero, radius
        ) else null
        onDrawBehind {
            if (sheen != null) drawRect(sheen)
            val amount = response?.value ?: 0f
            if (light != null && amount > 0f) translate(point.x, point.y) {
                drawCircle(light, radius, Offset.Zero, alpha = amount)
            }
            drawOutline(outline, rim, style = edge)
        }
    }
}

/** Create a deterministic, cached grayscale noise texture as a repeatable shader. */
private fun createNoiseShader(
    size: Int,
    baseFrequency: Float,
    octaves: Int,
    seed: Int,
): BitmapShader {
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        for (x in 0 until size) {
            var total = 0f
            var amplitude = 1f
            var frequency = baseFrequency
            var amplitudeTotal = 0f
            repeat(octaves) { octave ->
                val sampleX = kotlin.math.floor(x * frequency).toInt()
                val sampleY = kotlin.math.floor(y * frequency).toInt()
                val hash = ((sampleX * 374761393) xor (sampleY * 668265263) xor (octave * 1442695041) xor seed)
                val value = ((hash xor (hash ushr 13)) * 1274126177) ushr 24
                total += (value / 255f) * amplitude
                amplitudeTotal += amplitude
                amplitude *= 0.5f
                frequency *= 2f
            }
            val gray = ((total / amplitudeTotal).coerceIn(0f, 1f) * 255f).toInt()
            pixels[y * size + x] = android.graphics.Color.argb(255, gray, gray, gray)
        }
    }
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    return BitmapShader(bitmap, AndroidShader.TileMode.REPEAT, AndroidShader.TileMode.REPEAT)
}

/** Alternating over/under threads, seamless on both edges. */
private fun createFabricShader(): BitmapShader {
    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val paint = AndroidPaint()
    for (y in 0..12 step 4) for (x in 0..12 step 4) {
        canvas.save()
        canvas.translate(x + 2f, y + 2f)
        if ((x + y) % 8 == 0) canvas.rotate(90f)
        paint.color = 0xBBFFFFFF.toInt()
        canvas.drawRect(-2f, -1f, 2f, 0f, paint)
        paint.color = 0x99000000.toInt()
        canvas.drawRect(-2f, 1f, 2f, 2f, paint)
        canvas.restore()
    }
    return BitmapShader(bitmap, AndroidShader.TileMode.REPEAT, AndroidShader.TileMode.REPEAT)
}
