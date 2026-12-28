package com.companion.cc.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.companion.cc.R
import com.companion.cc.ui.onboarding.OnboardingScreen
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.onboarding.finishFirstRunGuide
import com.companion.cc.ui.onboarding.needsFirstRunGuide
import com.companion.cc.ui.theme.LocalCoreMotion
import com.companion.cc.ui.theme.LocalVisualTheme
import kotlinx.coroutines.async
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun SplashScreen(hasDeepLink: Boolean, onFinish: (SetupAction?) -> Unit) {
    val context = LocalContext.current
    var guide by rememberSaveable { mutableStateOf(false) }
    if (guide) {
        OnboardingScreen(firstRun = true) { action ->
            finishFirstRunGuide(context)
            onFinish(action)
        }
        return
    }
    val duration = splashDurationMillis(LocalVisualTheme.current.effectTier, LocalCoreMotion.current)
    val finish by rememberUpdatedState(onFinish)
    val progress = remember { Animatable(0f) }
    LaunchedEffect(duration, hasDeepLink) {
        val firstRun = async { needsFirstRunGuide(context, hasDeepLink) }
        if (duration > 0L) progress.animateTo(1f, tween(duration.toInt(), easing = LinearEasing))
        if (firstRun.await()) guide = true else finish(null)
    }
    if (duration > 0L) SyloraBrandReveal(progress.asState())
}

@Composable
private fun SyloraBrandReveal(progress: State<Float>) {
    val context = LocalContext.current
    val background = colorResource(R.color.ic_launcher_background)
    val tokens = LocalVisualTheme.current.tokens
    val ice = Color(0xFF8DD9FF)
    val frost = Color(0xFFF2FBFF)
    Box(Modifier.fillMaxSize().drawWithCache {
        // Android's 288 dp splash slot has a 192 dp adaptive icon mask, not a 108 dp vector.
        val side = 192.dp.roundToPx()
        val seed = context.resources.getDrawable(R.mipmap.ic_launcher_sylora_new, context.theme)
            .toBitmap(side, side).asImageBitmap()
        val c = Offset(size.width / 2f, size.height / 2f)
        val origin = c - Offset(side / 2f, side / 2f)
        val radius = 124.dp.toPx().coerceAtMost(size.minDimension * .4f)
        val halo = Brush.radialGradient(listOf(Color(0xFFB5EEFF), Color(0x663C93FF), Color.Transparent), c, radius)
        val beam = Brush.horizontalGradient(listOf(Color.Transparent, ice, Color.White, ice, Color.Transparent))
        val hairline = Stroke(.8.dp.toPx(), cap = StrokeCap.Round)
        val arc = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round)
        val curtain = Path()
        val star = Path().apply {
            moveTo(0f, -1f)
            cubicTo(.15f, -.45f, .45f, -.15f, 1f, 0f)
            cubicTo(.45f, .15f, .15f, .45f, 0f, 1f)
            cubicTo(-.15f, .45f, -.45f, .15f, -1f, 0f)
            cubicTo(-.45f, -.15f, -.15f, -.45f, 0f, -1f)
            close()
        }
        onDrawBehind {
            val p = progress.value
            val gather = smooth((p - .04f) / .21f)
            val first = pulse((p - .16f) / .23f)
            val second = pulse((p - .36f) / .22f)
            val turn = smooth((p - .25f) / .37f)
            val flash = pulse((p - .54f) / .15f)
            val reveal = smooth((p - .615f) / .26f)
            val settle = smooth((p - .64f) / .24f)
            val light = lerp(ice, tokens.accent, settle)

            // The two halves peel away from the cut. Unpainted pixels are the live home Flux field.
            if (reveal == 0f) drawRect(background)
            else if (reveal < 1f) {
                val edge = c.y * (1f - reveal)
                val bow = c.y * .23f * pulse(reveal)
                curtain.reset()
                curtain.lineTo(size.width, 0f)
                curtain.lineTo(size.width, edge)
                curtain.quadraticBezierTo(c.x, edge - bow, 0f, edge)
                curtain.close()
                drawPath(curtain, background)
                rotate(180f) { drawPath(curtain, background) }
            }
            if (gather < 1f) {
                scale(1f - .72f * gather) { drawImage(seed, origin, alpha = 1f - gather) }
            }
            if (gather > 0f) {
                val energy = first * .42f + second * .62f
                val glow = gather * (.18f + energy * .5f + flash * .7f) * (1f - settle * .6f)
                scale(.86f + flash * .85f) { drawCircle(halo, radius, alpha = glow) }
                val ring = (90f - 53f * gather - 10f * energy + 9f * flash).dp.toPx()
                val ringSize = Size(2f * ring, 2f * ring)
                drawArc(light, 135f + turn * 300f, 324f - 76f * turn, false,
                    c - Offset(ring, ring), ringSize, alpha = gather * .85f, style = arc)
                if (energy > 0f) {
                    drawCircle(ice, ring + radius * energy, alpha = energy * .55f, style = hairline)
                }

                // A taut chord bends into an inclined orbit, then snaps level at the single peak.
                val bend = pulse(turn)
                val rx = c.x * (1f - settle) + 48.dp.toPx() * settle
                val ry = (1f + 58f * bend + 19f * settle).dp.toPx()
                val orbitAlpha = smooth((p - .22f) / .12f) * (.7f - settle * .24f)
                if (orbitAlpha > 0f) rotate(-24f * bend - 22f * settle) {
                    val bounds = c - Offset(rx, ry)
                    val orbit = Size(rx * 2f, ry * 2f)
                    val degrees = 180f + turn * 540f + 42f * settle
                    drawOval(light, bounds, orbit, alpha = orbitAlpha * .68f, style = hairline)
                    drawArc(light, degrees - 48f, 48f, false, bounds, orbit, alpha = orbitAlpha, style = arc)
                    val angle = Math.toRadians(degrees.toDouble())
                    val node = c + Offset(rx * cos(angle).toFloat(), ry * sin(angle).toFloat())
                    drawCircle(light, 7.dp.toPx(), node, alpha = orbitAlpha * .24f)
                    drawCircle(light, 3.dp.toPx(), node, alpha = orbitAlpha)
                }
                if (flash > 0f) {
                    drawLine(beam, Offset(0f, c.y), Offset(size.width, c.y), 14.dp.toPx(), alpha = .12f * flash)
                    drawLine(beam, Offset(0f, c.y), Offset(size.width, c.y), 2.dp.toPx(), alpha = flash)
                }
                val core = (53f - 33f * gather + energy * 9f + flash * 48f + settle * 4f).dp.toPx()
                translate(c.x, c.y) {
                    scale(core * (1f + .55f * flash), core, Offset.Zero) {
                        drawPath(star, lerp(frost, tokens.contentPrimary, settle), alpha = gather)
                    }
                }
                drawCircle(light, core * .3f, c, alpha = gather * (1f - flash))
            }
        }
    }, contentAlignment = Alignment.Center) {
        Text(
            "SYLORA", Modifier.offset(y = 78.dp).graphicsLayer {
                alpha = smooth((progress.value - .73f) / .16f)
                translationY = (1f - alpha) * 9.dp.toPx()
            },
            color = tokens.contentPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 5.sp
        )
    }
}

private fun smooth(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun pulse(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    return 4f * x * (1f - x)
}
