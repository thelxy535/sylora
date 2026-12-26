package com.companion.cc.ui.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Mood
import com.companion.cc.ui.designsystem.*
import com.companion.cc.ui.theme.*
import kotlin.math.cos
import kotlin.math.sin

internal fun coreState(listening: Boolean, replying: Boolean, streaming: Boolean, drafting: Boolean, feeling: EmotionalState) = when {
    listening -> OrbState.Listening
    streaming -> OrbState.Speaking
    replying -> OrbState.Thinking
    drafting -> OrbState.Predictive
    feeling.mood == Mood.TIRED || feeling.energy < .25f -> OrbState.Dormant
    feeling.mood == Mood.SAD || feeling.mood == Mood.ANXIOUS -> OrbState.Empathize
    else -> OrbState.Idle
}

private val listeningBreath = BreathSpec(2100, 1f..1.055f, .37f.. .62f)
private val thinkingBreath = BreathSpec(3100, .96f..1.02f, .26f.. .48f)
private val speakingBreath = BreathSpec(1650, 1f..1.085f, .36f.. .70f)

/** Integrate the pulse rather than restarting a loop when a token arrives or the tempo changes. */
private class Pulse {
    var target = Offset.Zero
    var offset = Offset.Zero
    var phase = 0f
    var scale = 1f
    var glow = .35f
    var focus = 0f
    var voice = 0f
    var listen = 0f
    private var last = -1L

    fun advance(nanos: Long, state: OrbState, energy: Float, enhanced: Boolean) {
        val breath = when (state) {
            OrbState.Listening -> listeningBreath
            OrbState.Thinking -> thinkingBreath
            OrbState.Speaking -> speakingBreath
            OrbState.Predictive -> OrbSpecs.Predictive
            OrbState.Empathize -> OrbSpecs.Empathize
            OrbState.Dormant -> OrbSpecs.Dormant
            else -> OrbSpecs.Idle
        }
        val dt = if (last < 0L) 0f else (nanos - last).coerceIn(0, 120_000_000) * 1e-9f
        val ease = if (last < 0L) 1f else (dt * 5.5f).coerceAtMost(1f)
        last = nanos
        phase = (phase + dt * 6283.1853f / breath.cycleMs * (.84f + .3f * energy)) % 12.566371f
        offset += (target - offset) * (dt * 8f).coerceAtMost(1f)
        focus += ((if (state == OrbState.Thinking) 1f else 0f) - focus) * ease
        voice += ((if (state == OrbState.Speaking) 1f else 0f) - voice) * ease
        listen += ((if (state == OrbState.Listening) 1f else 0f) - listen) * ease
        val wave = .5f - .5f * cos(phase + voice * .28f * sin(phase * 3f))
        val depth = if (enhanced) 1.28f else .88f
        val range = breath.scaleRange
        scale += (range.start + (range.endInclusive - range.start) * wave * depth - scale) * ease
        val halo = breath.haloAlpha
        glow += (halo.start + (halo.endInclusive - halo.start) * wave * depth - glow) * ease
    }
}

@Composable
internal fun GlassStarCore(name: String, onOpen: (() -> Unit)?, modifier: Modifier,
    state: OrbState, energy: Float) {
    val tokens = LocalVisualTheme.current.tokens
    val night = tokens.backdrop.isDark
    val material = LocalSurfaceMaterial.current
    val simple = LocalSimpleMaterial.current
    val custom = LocalVisualCustomization.current
    val enhanced = custom.effectsPreference == VisualEffectsPreference.ENHANCED
    val scene = if (LocalCoreMotion.current && !simple) LocalFluxScene.current else null
    val pulse = remember(scene) { Pulse() }
    DisposableEffect(scene) {
        if (scene != null) scene.visibleCores++
        onDispose { if (scene != null) scene.visibleCores-- }
    }
    val tint = when (custom.fluxTheme) {
        "glacier" -> Color(0xFF15CDDF)
        "dawn" -> Color(0xFFFF9D63)
        else -> if (night) Color(0xFF5774FF) else Color(0xFFA7A5EA)
    }
    val light = lerp(tokens.accent, Color.White, if (night) .64f else .9f)
    val pool = lerp(tokens.accent, tint, .72f)
    val shade = tokens.backdrop.baseEnd
    val highlight = if (night) light else tokens.accent
    val action = if (onOpen == null) Modifier else Modifier.semantics { role = Role.Button }
        .pressableV5(onOpen, isNight = night, outlineShape = CircleShape, onClickLabel = "角色形象")
    val touch = if (scene == null) Modifier else Modifier.pointerInput(pulse) {
        try {
            awaitEachGesture {
                var p = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                while (true) {
                    pulse.target = Offset(p.position.x / size.width - .5f, p.position.y / size.height - .5f)
                        .let { if (it.getDistanceSquared() > .25f) it / (2f * it.getDistance()) else it }
                    p = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed } ?: break
                }
                pulse.target = Offset.Zero
            }
        } finally { pulse.target = Offset.Zero }
    }
    val glossy = material == MaterialStyle.GLASS || material == MaterialStyle.LIQUID
    val liquid = material == MaterialStyle.LIQUID
    val mist = material == MaterialStyle.SANDBLASTED
    Box(modifier.semantics {
        contentDescription = "$name 的星核"
        stateDescription = when (state) {
            OrbState.Thinking -> "思考中"
            OrbState.Listening -> "正在听"
            OrbState.Speaking -> "回复中"
            OrbState.Predictive -> "等待发送"
            else -> "静候"
        }
    }.then(touch).drawWithCache {
        val r = (size.minDimension * .43f).coerceAtLeast(1f)
        val c = size.center
        val frosted = lerp(shade, pool, if (mist) .5f else .31f)
        val surface = if (glossy) pool.copy(alpha = .08f + custom.glassOpacity * .28f) else frosted
        val softEdge = lerp(frosted, tokens.contentPrimary, if (night) .18f else .34f)
        val halo = Brush.radialGradient(listOf(pool, Color.Transparent), c, r * 1.48f)
        val lens = if (glossy) Brush.radialGradient(0f to surface, .67f to surface.copy(alpha = surface.alpha * .56f),
            .88f to shade.copy(alpha = .52f), .98f to light.copy(alpha = .34f), 1f to highlight.copy(alpha = .52f), center = c, radius = r)
        else Brush.radialGradient(listOf(lerp(surface, light, .38f), surface, lerp(surface, shade, .54f)),
            c - Offset(r * .35f, r * .55f), r * 1.75f)
        val caustic = Brush.radialGradient(listOf(light.copy(alpha = .85f), pool.copy(alpha = .65f), Color.Transparent), c, r * .82f)
        val glint = Brush.radialGradient(listOf(Color.White.copy(alpha = .75f), Color.Transparent), c, r * .64f)
        val refraction = if (night) pool else lerp(pool, tokens.contentPrimary, .4f)
        val rim = Brush.sweepGradient(listOf(highlight.copy(alpha = .2f), light,
            refraction.copy(alpha = if (night) .32f else .62f), Color.White, highlight.copy(alpha = .2f)), c)
        val film = Brush.linearGradient(listOf(refraction.copy(alpha = .8f), light.copy(alpha = if (night) .33f else .72f),
            refraction.copy(alpha = .56f)), c - Offset(r, 0f), c + Offset(r, 0f))
        val mask = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
        val wave = Path()
        val edge = Stroke(r * .023f)
        val fine = Stroke(r * .009f)
        val texture = materialTexture(material, onCore = true)
        onDrawBehind {
            if (scene != null) pulse.advance(scene.coreNanos, state, energy, enhanced)
            val a = pulse.phase
            val drift = (if (enhanced) .32f else .21f) * (if (liquid) 1.35f else 1f)
            val x = drift * sin(a * .5f) + pulse.offset.x
            val y = drift * cos(a) + pulse.offset.y
            val angle = 28f * sin(a * .5f) + pulse.focus * 180f * sin(a)
            val echo = .5f - .5f * cos(a * 2f)
            if (!simple) {
                drawCircle(halo, r * 1.48f, alpha = pulse.glow)
                val signal = pulse.listen + pulse.voice
                if (signal > .01f) drawCircle(highlight, r * (1.02f + .13f * echo),
                    alpha = signal * (.45f - .32f * echo), style = fine)
            }
            scale(pulse.scale) {
                drawCircle(lens, r)
                if (!simple) clipPath(mask) {
                    translate(r * (.19f + x), r * (.38f + y)) {
                        drawCircle(caustic, r * .82f, alpha = if (glossy) .94f else .38f)
                    }
                    if (glossy || mist) {
                        rotate(if (liquid) angle * .46f else -21f + angle * .28f) {
                            val h = c.y + r * (.16f + y * .38f)
                            val bend = r * (if (liquid) .78f else .28f) * (1f + .54f * sin(a))
                            wave.rewind()
                            wave.moveTo(c.x - r, h)
                            wave.cubicTo(c.x - r * .35f, h - bend, c.x + .4f * r, h + bend, c.x + r, h)
                            if (liquid) drawPath(wave, Color.White, style = fine, alpha = .84f)
                            wave.cubicTo(c.x + r * .44f, h + bend + r * .26f, c.x - r * .34f, h - bend + r * .54f, c.x - r, h)
                            drawPath(wave, film, alpha = if (liquid) .95f else .34f)
                        }
                    }
                    if (texture != null) drawContext.canvas.nativeCanvas.drawCircle(c.x, c.y, r, texture)
                    translate(r * (-.49f - x * .54f), r * (-.74f - y * .54f)) {
                        drawCircle(glint, r * .64f, alpha = if (glossy) .85f else .28f)
                    }
                }
                rotate(angle) {
                    if (!glossy) drawCircle(softEdge, r * .995f, style = fine)
                    drawCircle(rim, r * .986f, alpha = if (glossy) 1f else .46f, style = edge)
                    if (glossy) drawCircle(rim, r * .915f, alpha = .48f, style = fine)
                    if (pulse.focus > .01f) drawCircle(rim, r * (.62f + .15f * sin(a)), alpha = pulse.focus, style = fine)
                }
            }
        }
    }.then(action), contentAlignment = Alignment.Center) {
        ChatStar(Modifier.fillMaxSize(.23f).then(if (scene == null) Modifier else Modifier.graphicsLayer {
            val tick = scene.coreNanos
            val wave = sin((tick % 800_000_000L) / 800_000_000f * 6.2831853f)
            scaleX = pulse.scale - pulse.focus * .16f + pulse.voice * wave * .12f
            scaleY = scaleX + pulse.listen * wave * .12f
            translationX = size.width * pulse.offset.x * .28f
            translationY = size.height * pulse.offset.y * .28f
        }), if (night) Color.White else tokens.contentPrimary)
    }
}
