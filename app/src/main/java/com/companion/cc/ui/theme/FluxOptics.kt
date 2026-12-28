package com.companion.cc.ui.theme

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.ui.geometry.Offset
import com.companion.cc.R
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Each plate and its optics use the same 1000 × 2000 coordinates. Only build the active set. */
internal fun fieldMotion(artwork: Int, immersive: Boolean): FieldMotion = when (artwork) {
    R.drawable.flux_moon_horizon, R.drawable.flux_moon_orbit -> PearlFilm(immersive)
    R.drawable.flux_glacier_horizon, R.drawable.flux_glacier_orbit -> Refraction(immersive)
    R.drawable.flux_dawn_horizon, R.drawable.flux_dawn_orbit -> Lift(immersive)
    else -> Strings(immersive)
}

private const val TURN = 6.2831853f

internal abstract class FieldMotion(periodSeconds: Int) {
    private val period = periodSeconds * 1_000_000_000L

    fun draw(canvas: Canvas, nanos: Long, strength: Float, touch: Offset) {
        val phase = (nanos % period).toFloat() / period
        // A smoothstep phase eases each optical pass at its turn without introducing another clock.
        val eased = phase * phase * (3f - 2f * phase)
        render(canvas, eased, strength, touch)
    }

    protected abstract fun render(c: Canvas, phase: Float, strength: Float, touch: Offset)
}

private fun Paint.opacity(value: Float) {
    alpha = (255f * value).toInt().coerceIn(0, 255)
}

private fun ribbon(radius: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    val fade = color and 0x00FFFFFF
    val soft = fade or 0x38000000
    shader = LinearGradient(-radius, 0f, radius, 0f,
        intArrayOf(fade, soft, color, soft, fade), null, Shader.TileMode.CLAMP)
}

/** The two wave modes meet and separate; dust describes small closed paths, never falling. */
private class Strings(immersive: Boolean) : FieldMotion(34) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC6E8FF.toInt() }
    private val beam = ribbon(280f, ink.color)
    private val dust = Random(16977).let { seed -> FloatArray(56 * 4) { seed.nextFloat() } }
    private val paths = Array(5) { Path() }
    private val contour = FloatArray(81) { i ->
        val x = i / 80f
        if (immersive) 560f + 180f * sin(5.3f * x - 1.5f) + 120f * x
        else 630f + 81f * sin(x * 5.4f + .3f) - 360f * x * x * x
    }

    override fun render(c: Canvas, phase: Float, strength: Float, touch: Offset) {
        val a = phase * TURN
        for (i in dust.indices step 4) {
            val k = dust[i + 2]
            val angle = a + TURN * dust[i + 3]
            val x = dust[i] * 1000 + k * (17 * sin(angle) + 22 * touch.x)
            val y = dust[i + 1] * 830 + k * (14 * cos(angle) + 20 * touch.y)
            val exposure = .36f + .64f * ((y - 360f) / 115f).coerceIn(0f, 1f)
            ink.opacity(strength * exposure * (.17f + .32f * k + .12f * cos(angle + a)))
            c.drawCircle(x, y, .8f + k * k * 1.6f, ink)
        }
        val focus = 460f + 440f * sin(a - .5f) + 82f * touch.x
        val save = c.save()
        c.translate(focus, 18f * touch.y)
        for (path in paths) path.rewind()
        for (i in contour.indices) {
            val u = i / 80f
            val ripple = 13f * sin(2f * a - 7f * u) + 9f * sin(4.1f * u + a)
            val separation = 12f + 10f * cos(10f * u + a)
            val x = u * 1000 - focus
            for (k in paths.indices) {
                val y = contour[i] + ripple + (k - 2) * separation
                if (i == 0) paths[k].moveTo(x, y) else paths[k].lineTo(x, y)
            }
        }
        for (k in paths.indices) {
            beam.opacity(strength * if (k == 2) .8f else .42f)
            beam.strokeWidth = if (k == 2) 2.3f else 1.25f
            c.drawPath(paths[k], beam)
        }
        c.restoreToCount(save)
    }
}

/** Rotate the interference pattern in local circular space, not the tilted glass itself. */
private class PearlFilm(private val orbit: Boolean) : FieldMotion(43) {
    private val film = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        shader = SweepGradient(0f, 0f, intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0xB0CCF1FF.toInt(),
            0xFFFFFFFF.toInt(), 0x99FFF4E2.toInt(), 0x00FFF4E2, 0x00586FA7, 0xAA586FA7.toInt(),
            0x00586FA7, 0x00FFFFFF), floatArrayOf(0f, .055f, .147f, .18f, .218f, .324f, .42f, .66f, .85f, 1f))
    }

    override fun render(c: Canvas, phase: Float, strength: Float, touch: Offset) {
        val angle = phase * 360f + 9f * touch.x
        if (orbit) {
            rim(c, 504f, 700f, 508f, 253f, -33.23f, angle, strength, touch.y)
            rim(c, 504f, 700f, 576f, 291f, -36.67f, 154f - angle, strength * .76f, touch.y)
        } else {
            rim(c, 720f, 350f, 598f, 253f, -24.92f, angle + 53f, strength, touch.y)
            rim(c, 761f, 331f, 676f, 329f, -28.13f, 49f - angle, strength * .76f, touch.y)
        }
    }

    private fun rim(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, tilt: Float, angle: Float,
                    strength: Float, offset: Float) {
        val save = c.save()
        c.translate(x, y)
        c.rotate(tilt)
        c.scale(rx / ry, 1f)
        c.rotate(angle)
        val radius = ry - 7f + 2f * sin(angle * .017453293f) + 4f * offset
        val start = if (orbit) 0f else 16f - angle
        val sweep = if (orbit) 360f else 176f
        for (layer in 0..2) {
            val r = radius - layer * 4f
            film.strokeWidth = when (layer) { 0 -> 18f; 1 -> 5f; else -> 1.6f }
            film.opacity(strength * when (layer) { 0 -> .23f; 1 -> .64f; else -> .96f })
            c.drawArc(-r, -r, r, r, start, sweep, false, film)
            if (!orbit) {
                val opacity = film.alpha
                for (tail in 0..5) {
                    film.alpha = opacity * (6 - tail) / 7
                    c.drawArc(-r, -r, r, r, start + sweep + tail * 4f, 4f, false, film)
                }
            }
        }
        c.restoreToCount(save)
    }
}

/** A broad refracted front travels continuously through the vertices, then splits at the joint. */
private class Refraction(private val orbit: Boolean) : FieldMotion(24) {
    private class Edge(val x: Float, val y: Float, x2: Float, y2: Float) {
        val length = hypot(x2 - x, y2 - y)
        val angle = atan2(y2 - y, x2 - x) * 57.29578f
    }
    private val path = if (orbit) arrayOf(
        Edge(-180f, 901f, 187f, 692f), Edge(187f, 692f, 495f, 365f), Edge(495f, 365f, 806f, 592f),
        Edge(806f, 592f, 678f, 867f), Edge(678f, 867f, 411f, 1087f)
    ) else arrayOf(Edge(-160f, 670f, 376f, 477f), Edge(376f, 477f, 680f, 538f), Edge(680f, 538f, 1180f, 1f))
    private val split = if (orbit) arrayOf(Edge(806f, 592f, 1160f, 191f), Edge(806f, 592f, 1210f, 526f))
        else arrayOf(Edge(680f, 538f, 510f, 648f), Edge(510f, 648f, 120f, 848f))
    private val glow = ribbon(265f, 0xFF53E1FF.toInt())
    private val light = ribbon(188f, 0xFFE8FCFF.toInt())
    private val length = path.sumOf { it.length.toDouble() }.toFloat()
    private val junction = if (orbit) 3 else 2

    override fun render(c: Canvas, phase: Float, strength: Float, touch: Offset) {
        // Two fronts at unequal intervals. Both start and end completely outside the glass.
        for (k in 0..1) {
            val t = (phase + .26f + k * .57f) % 1f
            val amount = strength * if (k == 0) 1f else .64f
            var s = t * (length + 780f) - 390f + touch.x * 58f
            for (i in path.indices) {
                if (i == junction) {
                    ray(c, split[0], s, amount * .68f)
                    ray(c, split[1], if (orbit) s * .8f else s - split[0].length, amount * .53f)
                }
                ray(c, path[i], s, amount)
                s -= path[i].length
            }
        }
    }

    private fun ray(c: Canvas, edge: Edge, distance: Float, strength: Float) {
        if (distance < -280f || distance > edge.length + 280f) return
        val save = c.save()
        c.translate(edge.x, edge.y)
        c.rotate(edge.angle)
        c.translate(distance, 0f)
        for (k in 0..3) {
            val paint = if (k < 2) glow else light
            val offset = if (k == 3) -6f else 0f
            paint.strokeWidth = when (k) { 0 -> 34f; 1 -> 11f; 2 -> 2.7f; else -> 1f }
            paint.opacity(strength * when (k) { 0 -> .12f; 1 -> .36f; 2 -> .94f; else -> .5f })
            c.drawLine(-distance, offset, edge.length - distance, offset, paint)
        }
        c.restoreToCount(save)
    }
}

/** Warm light lifts through the ceramic folds. The return happens at zero opacity. */
private class Lift(private val orbit: Boolean) : FieldMotion(31) {
    private val warm = pool(0xFFFFF9D8.toInt())
    private val rose = pool(0xFFDC8576.toInt())
    private val silk = ribbon(390f, 0xFFFFFEF2.toInt())
    private val fold = Path().apply {
        moveTo(-400f, -7f)
        cubicTo(-140f, -38f, 152f, 44f, 400f, -20f)
    }

    private fun pool(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(color, color and 0x55FFFFFF,
            color and 0x00FFFFFF), floatArrayOf(0f, .54f, 1f), Shader.TileMode.CLAMP)
    }

    override fun render(c: Canvas, phase: Float, strength: Float, touch: Offset) {
        for (i in 0..3) {
            val t = (phase + .13f + i * .25f) % 1f
            val side = if (i % 2 == 0) 1f else -1f
            val x = 500f + side * (232f - 360f * t) + touch.x * 28f
            val y = (if (orbit) 932f else 715f) - (if (orbit) 380f else 259f) * t + touch.y * 19f
            val amplitude = sin(t * 3.1415927f)
            val amount = strength * amplitude * amplitude
            val save = c.save()
            c.translate(x, y)
            c.rotate(side * (8f - t * 16f) - 2f)
            val local = c.save()
            c.scale(402f, 71f)
            rose.opacity(.22f * amount)
            c.drawCircle(0f, -.61f, 1f, rose)
            warm.opacity(.62f * amount)
            c.drawCircle(0f, .19f, 1f, warm)
            c.restoreToCount(local)
            silk.strokeWidth = 8f
            silk.opacity(.16f * amount)
            c.drawPath(fold, silk)
            silk.strokeWidth = 1.7f
            silk.opacity(.8f * amount)
            c.drawPath(fold, silk)
            c.restoreToCount(save)
        }
    }
}
