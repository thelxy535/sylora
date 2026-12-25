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
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.theme.LocalVisualTheme

enum class MaterialStyle(val label: String) {
    GLASS("玻璃 Glass"),
    MATTE("雾面 Matte"),
    LIQUID("液态 Liquid"),
    FABRIC("织物 Fabric"),
    SANDBLASTED("磨砂 Sandblasted"),
}

/** The material never transforms its children or draws over text. Only a touch moves the light. */
@Composable
fun Modifier.materialSurface(style: MaterialStyle, isNight: Boolean, shape: Shape): Modifier {
    val tokens = LocalVisualTheme.current.tokens
    val colors = MaterialTheme.colorScheme
    val glass = tokens.glass
    val matte = style == MaterialStyle.MATTE
    val motion = !matte && auroraMotionEnabled()
    val density = LocalDensity.current
    val texture = remember(style, density, tokens.contentPrimary) {
        when (style) {
            MaterialStyle.FABRIC -> AndroidPaint().apply {
                shader = createFabricShader(tokens.contentPrimary.copy(alpha = .045f), density)
            }
            MaterialStyle.SANDBLASTED -> AndroidPaint().apply {
                shader = createNoiseShader(64, 0.9f, 2, seed = 0x53414E44)
                alpha = 24
            }
            else -> null
        }
    }
    var pressed by remember { mutableStateOf(false) }
    val response = if (motion) animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(if (pressed) AuroraDuration.Press else glass.releaseDurationMillis),
        label = "surfaceLight"
    ) else null
    val contact = if (motion) Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            pressed = true
            try { waitForUpOrCancellation() } finally { pressed = false }
        }
    } else Modifier
    return this.then(contact).clip(shape).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val edge = Stroke(2.dp.toPx())
        val base = when (style) {
            MaterialStyle.MATTE -> colors.surface
            MaterialStyle.FABRIC -> colors.surfaceVariant
            MaterialStyle.SANDBLASTED -> glass.strongFill
            MaterialStyle.LIQUID -> glass.fill
            MaterialStyle.GLASS -> glass.compactFill
        }
        val rim = if (matte) SolidColor(glass.border) else Brush.linearGradient(
            listOf(Color.White.copy(alpha = if (isNight) .38f else .76f), glass.border, glass.border.copy(alpha = .10f), glass.border)
        )
        val sheen = if (matte) null else Brush.linearGradient(listOf(glass.highlight, Color.Transparent, glass.shadow.copy(alpha = .035f)))
        val liquid = style == MaterialStyle.LIQUID
        val pool = if (liquid) Brush.radialGradient(
            listOf(tokens.accent.copy(alpha = if (isNight) .14f else .10f), Color.Transparent),
            center = Offset(size.width * 0.18f, 0f), radius = size.width.coerceAtLeast(1f) * 0.75f
        ) else null
        val light = if (response != null) Brush.linearGradient(
            listOf(Color.Transparent, tokens.accent.copy(alpha = if (liquid) 0.2f else 0.09f), Color.Transparent)
        ) else null
        onDrawBehind {
            drawRect(base)
            if (pool != null) drawRect(pool)
            if (texture != null) drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, texture)
            }
            if (sheen != null) drawRect(sheen)
            val amount = response?.value ?: 0f
            if (light != null && amount > 0f) {
                drawRect(light, topLeft = Offset(if (liquid) size.width * (amount - 1f) else 0f, 0f), alpha = amount)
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

/** Create the 64×64 cross-weave texture once; runtime drawing only tiles its shader. */
private fun createFabricShader(lineColor: Color, density: Density): BitmapShader {
    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val step = with(density) { 6.dp.toPx() }
    val strokeWidth = with(density) { 1.dp.toPx() }
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(
            (lineColor.alpha * 255f).toInt(),
            (lineColor.red * 255f).toInt(),
            (lineColor.green * 255f).toInt(),
            (lineColor.blue * 255f).toInt(),
        )
        this.strokeWidth = strokeWidth
        style = AndroidPaint.Style.STROKE
    }
    var offset = -64f
    while (offset < 128f) {
        canvas.drawLine(offset, 0f, offset + 64f, 64f, paint)
        offset += step
    }
    offset = 0f
    while (offset < 128f) {
        canvas.drawLine(offset, 0f, offset - 64f, 64f, paint)
        offset += step
    }
    return BitmapShader(bitmap, AndroidShader.TileMode.REPEAT, AndroidShader.TileMode.REPEAT)
}
