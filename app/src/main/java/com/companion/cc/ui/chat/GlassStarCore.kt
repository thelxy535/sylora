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
import androidx.compose.ui.geometry.Size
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
    var settle = 0f
    private var lastState: OrbState? = null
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
        val stateTempo = when (state) {
            OrbState.Listening -> 1.08f
            OrbState.Thinking -> .72f
            OrbState.Speaking -> 1.24f
            OrbState.Predictive -> .88f
            OrbState.Dormant -> .48f
            else -> 1f
        }
        phase = (phase + dt * 6283.1853f / breath.cycleMs * stateTempo * (.84f + .3f * energy)) % 12.566371f
        offset += (target - offset) * (dt * 8f).coerceAtMost(1f)
        focus += ((if (state == OrbState.Thinking) 1f else 0f) - focus) * ease
        voice += ((if (state == OrbState.Speaking) 1f else 0f) - voice) * ease
        listen += ((if (state == OrbState.Listening) 1f else 0f) - listen) * ease
        // A reply that leaves an active state releases one soft ring, driven only by the shared Flux tick.
        val active = state == OrbState.Listening || state == OrbState.Thinking || state == OrbState.Speaking
        val wasActive = lastState == OrbState.Listening || lastState == OrbState.Thinking || lastState == OrbState.Speaking
        if (lastState != null && lastState != state && wasActive && !active) settle = 1f
        lastState = state
        if (settle > 0f) settle = (settle - dt * 1.8f).coerceAtLeast(0f)
        val wave = .5f - .5f * cos(phase + voice * .28f * sin(phase * 3f))
        val depth = if (enhanced) 1.28f else .88f
        val range = breath.scaleRange
        scale += (range.start + (range.endInclusive - range.start) * wave * depth - scale) * ease
        val halo = breath.haloAlpha
        val stateHalo = when (state) {
            OrbState.Listening -> 1.12f
            OrbState.Thinking -> .78f
            OrbState.Speaking -> 1.2f
            OrbState.Predictive -> .9f
            OrbState.Dormant -> .62f
            else -> 1f
        }
        glow += ((halo.start + (halo.endInclusive - halo.start) * wave * depth) * stateHalo - glow) * ease
    }
}

private fun orbStateLabel(state: OrbState) = when (state) {
    OrbState.Thinking -> "正在等待回复"
    OrbState.Listening -> "正在听"
    OrbState.Speaking -> "回复中"
    OrbState.Predictive -> "等待发送"
    OrbState.Dormant -> "正在休息"
    OrbState.Empathize -> "安静陪伴"
    OrbState.Celebrate -> "完成了"
    OrbState.Idle -> "静候"
}

/** Motion-free equivalents keep state legible when the Flux clock is paused. */
private fun stillScale(state: OrbState) = when (state) {
    OrbState.Listening -> 1.02f
    OrbState.Speaking -> 1.035f
    OrbState.Thinking -> 1.005f
    OrbState.Predictive -> 1.02f
    OrbState.Dormant -> 0.965f
    OrbState.Empathize -> 1.015f
    OrbState.Celebrate -> 1.05f
    OrbState.Idle -> 1f
}

private fun stillGlow(state: OrbState) = when (state) {
    OrbState.Listening -> 0.50f
    OrbState.Speaking -> 0.56f
    OrbState.Thinking -> 0.40f
    OrbState.Predictive -> 0.46f
    OrbState.Dormant -> 0.22f
    OrbState.Empathize -> 0.44f
    OrbState.Celebrate -> 0.58f
    OrbState.Idle -> 0.36f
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
    val still = scene == null
    val restScale = stillScale(state)
    val restGlow = stillGlow(state)
    val restFocus = if (state == OrbState.Thinking) 1f else 0f
    val restListen = if (state == OrbState.Listening) 1f else 0f
    val restVoice = if (state == OrbState.Speaking) 1f else 0f
    val starInk = (if (night) Color.White else tokens.contentPrimary).let {
        if (state == OrbState.Dormant) it.copy(alpha = 0.68f) else it
    }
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
        stateDescription = orbStateLabel(state)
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
            val a = if (still) 0f else pulse.phase
            val drift = if (still) 0f else (if (enhanced) .32f else .21f) * (if (liquid) 1.35f else 1f)
            val x = drift * sin(a * .5f) + (if (still) 0f else pulse.offset.x)
            val y = drift * cos(a) + (if (still) 0f else pulse.offset.y)
            val scaleNow = if (still) restScale else pulse.scale
            val glowNow = if (still) restGlow else pulse.glow
            val focusNow = if (still) restFocus else pulse.focus
            val voiceNow = if (still) restVoice else pulse.voice
            val listenNow = if (still) restListen else pulse.listen
            val settleNow = if (still) 0f else pulse.settle
            val angle = if (still) 0f else 28f * sin(a * .5f) + focusNow * 180f * sin(a)
            val echo = .5f - .5f * cos(a * 2f)
            if (!simple) {
                drawCircle(halo, r * 1.48f, alpha = glowNow)
                val signal = listenNow + voiceNow
                if (signal > .01f) {
                    // Listening draws inward; speaking expands outward. Both follow real state only.
                    val ring = if (voiceNow > listenNow) 1.03f + .14f * echo else 1.17f - .14f * echo
                    drawCircle(highlight, r * ring, alpha = signal.coerceAtMost(1f) * (.18f + .28f * (1f - echo)),
                        style = fine)
                }
                if (settleNow > .01f) drawCircle(highlight, r * (1.06f + .18f * (1f - settleNow)),
                    alpha = settleNow * .38f, style = fine)
            } else {
                val cue = (listenNow + voiceNow + focusNow).coerceIn(0f, 1f)
                if (cue > .01f) drawCircle(highlight, r * 1.045f, alpha = cue * .34f, style = fine)
                if (settleNow > .01f) drawCircle(highlight, r * (1.06f + .18f * (1f - settleNow)),
                    alpha = settleNow * .30f, style = fine)
            }
            scale(scaleNow) {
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
                }
                if (!simple && focusNow > .01f) {
                    // Two orbiting arcs read as thinking without inventing a percentage or a second clock.
                    val arc = Stroke(r * .04f)
                    val focusBox = Offset(c.x - r * .72f, c.y - r * .72f)
                    val focusSize = Size(r * 1.44f, r * 1.44f)
                    drawArc(rim, -90f + angle * 1.6f, 78f, false, focusBox, focusSize, style = arc,
                        alpha = focusNow * .92f)
                    drawArc(rim, 90f + angle * 1.6f, 78f, false, focusBox, focusSize, style = arc,
                        alpha = focusNow * .55f)
                }
            }
        }
    }.then(action), contentAlignment = Alignment.Center) {
        ChatStar(Modifier.fillMaxSize(.23f).then(if (scene == null) Modifier.graphicsLayer {
            scaleX = restScale
            scaleY = restScale
        } else Modifier.graphicsLayer {
            val tick = scene.coreNanos
            val wave = sin((tick % 800_000_000L) / 800_000_000f * 6.2831853f)
            scaleX = pulse.scale - pulse.focus * .16f + pulse.voice * wave * .12f + pulse.settle * .05f
            scaleY = scaleX + pulse.listen * wave * .12f
            translationX = size.width * pulse.offset.x * .28f
            translationY = size.height * pulse.offset.y * .28f
        }), starInk)
    }
}
