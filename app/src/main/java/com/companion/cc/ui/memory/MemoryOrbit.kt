package com.companion.cc.ui.memory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun MemoryOrbit(
    stars: List<MemoryNodeEntity>, focused: MemoryNodeEntity?, count: Int?,
    openSummary: () -> Unit, openLibrary: () -> Unit, openReview: () -> Unit, openFavorites: () -> Unit,
    onSelect: (String) -> Unit
) {
    val ink = LocalVisualTheme.current.tokens.contentPrimary
    BoxWithConstraints(Modifier.widthIn(max = 600.dp).fillMaxWidth().height(252.dp).clipToBounds()) {
        val middle = OrbitPoint(0.49f, 0.49f)
        val left = OrbitPoint(0.20f, 0.27f)
        val right = OrbitPoint(0.78f, 0.35f)
        Canvas(Modifier.matchParentSize()) {
            val dotted = PathEffect.dashPathEffect(floatArrayOf(0.8.dp.toPx(), 4.dp.toPx()))
            val line = Stroke(0.65.dp.toPx())
            fun orbit(tilt: Float, width: Float, height: Float, dashed: Boolean, vararg points: Float) {
                val radius = Offset(size.width * width, size.height * height)
                rotate(tilt) {
                    drawOval(ink.copy(alpha = if (dashed) 0.22f else 0.32f), center - radius,
                        Size(radius.x * 2f, radius.y * 2f),
                        style = if (dashed) Stroke(0.8.dp.toPx(), pathEffect = dotted) else line)
                    for (angle in points) {
                        drawCircle(ink.copy(alpha = 0.72f), 2.dp.toPx(),
                            center + Offset(radius.x * cos(angle), radius.y * sin(angle)))
                    }
                }
            }
            orbit(-18f, 0.55f, 0.25f, false, 1.98f, 5.15f)
            orbit(27f, 0.32f, 0.24f, false, 0.17f)
            orbit(-10f, 0.65f, 0.36f, true)
            orbit(14f, 0.21f, 0.30f, true, 2.60f)
            if (stars.isEmpty() || stars.size > 1) {
                val link = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx()))
                fun connect(to: OrbitPoint) = drawLine(ink.copy(alpha = 0.42f), middle.position(size),
                    to.position(size), strokeWidth = 0.7.dp.toPx(), pathEffect = link)
                connect(left)
                if (stars.isEmpty() || stars.size == 3) connect(right)
            }
        }
        val labelWidth = maxWidth * 0.28f
        fun anchor(point: OrbitPoint) = Modifier.absoluteOffset(
            x = maxWidth * point.x - labelWidth / 2, y = maxHeight * point.y - 32.dp
        ).width(labelWidth)
        if (stars.isNotEmpty()) {
            stars.forEachIndexed { index, node ->
                val point = when (index) { 0 -> middle; 1 -> left; else -> right }
                val active = node.id == focused?.id
                OrbitStar(anchor(point), node.title.ifBlank { node.content }, active) {
                    if (active) openSummary() else onSelect(node.id)
                }
            }
        } else if (count != null) {
            // With nothing safe to preview, the constellation is navigation, not invented memories.
            val empty = count == 0
            OrbitStar(anchor(middle), if (empty) "收件箱" else "记忆库", true, openSummary)
            OrbitStar(anchor(left), if (empty) "记忆库" else "收件箱", false, if (empty) openLibrary else openReview)
            OrbitStar(anchor(right), "收藏", false, openFavorites)
        }
    }
}

private data class OrbitPoint(val x: Float, val y: Float) {
    fun position(size: Size) = Offset(size.width * x, size.height * y)
}

@Composable
private fun OrbitStar(modifier: Modifier, label: String, active: Boolean, onClick: () -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val ink = tokens.contentPrimary
    val light = lerp(ink, tokens.accent, if (tokens.backdrop.isDark) 0.42f else 0.66f)
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).semantics { selected = active }
            .tactileClickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(64.dp)) {
            if (active) {
                drawCircle(Brush.radialGradient(listOf(light.copy(alpha = 0.34f), light.copy(alpha = 0f)),
                    radius = 32.dp.toPx()), radius = 32.dp.toPx())
                drawCircle(ink.copy(alpha = 0.30f), 29.dp.toPx(), style = Stroke(0.75.dp.toPx()))
            }
            drawPath(spark(if (active) 18.dp.toPx() else 11.dp.toPx()), if (active) light else ink)
        }
        Text(label, Modifier.offset(y = (-12).dp), style = MaterialTheme.typography.bodySmall, color = ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

private fun DrawScope.spark(radius: Float) = Path().apply {
    val x = center.x
    val y = center.y
    moveTo(x, y - radius)
    quadraticBezierTo(x, y, x + radius, y)
    quadraticBezierTo(x, y, x, y + radius)
    quadraticBezierTo(x, y, x - radius, y)
    quadraticBezierTo(x, y, x, y - radius)
    close()
}
