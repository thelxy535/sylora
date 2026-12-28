package com.companion.cc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.IntOffset
import com.companion.cc.ui.designsystem.selectionMotion
import com.companion.cc.ui.designsystem.materialBacking
import com.companion.cc.ui.designsystem.materialFill
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.designsystem.smoothCorner

@Composable
fun V9PMIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    shape: Shape = CircleShape,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalVisualTheme.current.tokens.glass
    val fill = when {
        selected -> colors.primaryContainer
        enabled -> materialFill()
        else -> colors.surface.copy(alpha = 0.28f)
    }
    Box(
        modifier = modifier
            .size(maxOf(48.dp, size))
            .then(if (enabled) Modifier.pressableV5(onClick, isNight = LocalVisualTheme.current.tokens.backdrop.isDark,
                outlineShape = shape) else Modifier)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                if (selected) stateDescription = "已选中"
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        val ink = if (selected || tint == colors.primary) colors.onPrimaryContainer else tint
        Box(Modifier.size(size).background(fill, shape).border(.5.dp, glass.border, shape),
            contentAlignment = Alignment.Center) {
            SyloraSymbol(icon, contentDescription, Modifier.size(iconSize).clearAndSetSemantics { },
                ink.copy(alpha = if (enabled) 1f else .42f))
        }
    }
}

/** Shared SYLORA line grammar: rounded 1.7dp strokes, orbit cuts, and one optical star node. */
@Composable
fun SyloraSymbol(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    // Accessibility labels can contain character names. Only the actual vector identifies the action.
    val glyph = icon.name.substringAfterLast('.')
    when (glyph) {
        "Search", "Groups", "Group", "Add", "Send", "ArrowUpward", "ArrowBack", "ChevronLeft",
        "Close", "BubbleChart", "Tune", "ChatBubbleOutline", "AccountCircle" -> Unit
        else -> {
            Icon(icon, description, modifier, tint)
            return
        }
    }
    Canvas(modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension
        val s = unit / 24f
        val stroke = Stroke(width = 1.7f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(points: List<Pair<Float, Float>>) {
            val p = Path().apply { moveTo(points.first().first*s, points.first().second*s); points.drop(1).forEach { lineTo(it.first*s,it.second*s) } }
            drawPath(p, tint, style = stroke)
        }
        fun circle(x: Float, y: Float, r: Float, width: Float = 1.7f) = drawCircle(tint, r*s, androidx.compose.ui.geometry.Offset(x*s,y*s), style = Stroke(width*s))
        fun star(x: Float, y: Float, r: Float) {
            drawLine(tint, androidx.compose.ui.geometry.Offset((x-r)*s,y*s), androidx.compose.ui.geometry.Offset((x+r)*s,y*s), 1.7f*s, StrokeCap.Round)
            drawLine(tint, androidx.compose.ui.geometry.Offset(x*s,(y-r)*s), androidx.compose.ui.geometry.Offset(x*s,(y+r)*s), 1.7f*s, StrokeCap.Round)
            drawCircle(tint, 1.25f*s, androidx.compose.ui.geometry.Offset(x*s,y*s))
        }
        when (glyph) {
            "Search" -> { circle(10.5f,10.5f,6.3f); line(listOf(15f to 15f,21f to 21f)); star(10f,10f,2f) }
            "Groups", "Group" -> { circle(9f,8f,3f); circle(17f,9f,2.5f); line(listOf(3f to 19f,3.5f to 16f,6f to 14f,12f to 14f,15f to 17f,15f to 20f)); line(listOf(15f to 15f,19f to 15f,21f to 17f,21f to 20f)); star(9f,8f,1f) }
            "Add" -> { line(listOf(12f to 4f,12f to 20f)); line(listOf(4f to 12f,20f to 12f)); star(19f,5f,2f) }
            "Send", "ArrowUpward" -> { line(listOf(4f to 12f,20f to 4f,16f to 20f,11f to 14f,4f to 12f)); line(listOf(11f to 14f,20f to 4f)) }
            "ArrowBack", "ChevronLeft" -> line(listOf(14f to 5f,7f to 12f,14f to 19f))
            "Close" -> { line(listOf(6f to 6f,18f to 18f)); line(listOf(18f to 6f,6f to 18f)) }
            "BubbleChart" -> { circle(12f,12f,8f); circle(12f,12f,4f); star(12f,12f,1.5f); drawCircle(tint,1.4f*s,androidx.compose.ui.geometry.Offset(19f*s,6f*s)) }
            "Tune" -> { circle(12f,12f,3f); line(listOf(12f to 2.5f,12f to 5f)); line(listOf(12f to 19f,12f to 21.5f)); line(listOf(2.5f to 12f,5f to 12f)); line(listOf(19f to 12f,21.5f to 12f)); line(listOf(5.3f to 5.3f,7.1f to 7.1f)); line(listOf(16.9f to 16.9f,18.7f to 18.7f)); line(listOf(18.7f to 5.3f,16.9f to 7.1f)); line(listOf(7.1f to 16.9f,5.3f to 18.7f)) }
            "ChatBubbleOutline" -> { circle(11f,11f,7f); line(listOf(6f to 17f,5f to 21f,10f to 18f)); star(11f,11f,2f) }
            "AccountCircle" -> { circle(12f,8f,3.5f); val p=Path().apply { moveTo(4f*s,21f*s); cubicTo(4f*s,16f*s,20f*s,16f*s,20f*s,21f*s) }; drawPath(p,tint,style=stroke); star(17.5f,6f,1.4f) }
        }
    }
}

@Composable
fun V9PMActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    destructive: Boolean = false,
    height: Dp = 48.dp,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val foreground = when {
        destructive -> colors.onErrorContainer
        selected -> colors.onPrimary
        else -> colors.onPrimaryContainer
    }
    val fill = when {
        !enabled && !selected -> colors.onSurface.copy(alpha = .06f)
        destructive -> colors.errorContainer
        selected -> colors.primary
        else -> colors.primaryContainer
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = maxOf(48.dp, height))
            .then(if (enabled) Modifier.pressableV5(onClick, isNight = LocalVisualTheme.current.tokens.backdrop.isDark,
                outlineShape = shape) else Modifier)
            .background(fill, shape)
            .semantics {
                contentDescription = label
                role = Role.Button
                if (selected) stateDescription = "已选中"
                if (!enabled) disabled()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon?.let {
            Icon(it, contentDescription = null, tint = foreground.copy(alpha = if (enabled) 1f else 0.42f), modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = foreground.copy(alpha = if (enabled || selected) 1f else 0.48f), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun V9PMTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    onTrailingIconClick: (() -> Unit)? = null,
    trailingIconDescription: String? = null,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 5,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val ink = when {
        isError -> colors.error
        focused -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    val outline = if (focused || isError) ink else colors.outlineVariant
    Column(modifier = modifier) {
        label?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = ink, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (focused) colors.surface else colors.surfaceVariant.copy(alpha = if (enabled) .78f else .38f))
                .border(if (focused) 1.5.dp else 1.dp, outline, shape)
                .padding(start = 14.dp, end = if (trailingIcon == null) 14.dp else 2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                leadingIcon?.let { Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp)) }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = singleLine,
                    maxLines = maxLines,
                    visualTransformation = visualTransformation,
                    textStyle = textStyle.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(ink),
                    modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty() && placeholder.isNotEmpty()) {
                                Text(placeholder, style = textStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                        }
                    }
                )
                trailingIcon?.let {
                    Box(
                        modifier = Modifier.size(48.dp).clip(CircleShape).then(if (onTrailingIconClick != null)
                            Modifier.tactileClickable(enabled, Role.Button, onTrailingIconClick) else Modifier),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(it, contentDescription = trailingIconDescription, tint = ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        supportingText?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (isError) colors.error else colors.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 5.dp))
        }
    }
}

@Composable
fun V9PMTopBar(
    title: @Composable () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    navigationContentDescription: String = "返回",
    actions: List<SceneTopBarAction> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth().materialBacking()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onNavigateBack != null) {
                V9PMIconButton(Icons.Default.ArrowBack, navigationContentDescription, onNavigateBack, tint = colors.onSurface)
            } else {
                Spacer(Modifier.size(48.dp))
            }
            Row(
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
            }
            actions.forEach { action ->
                V9PMIconButton(
                    icon = action.icon,
                    contentDescription = action.contentDescription,
                    onClick = action.onClick,
                    enabled = action.enabled,
                    tint = colors.onSurface
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(.5.dp).background(LocalVisualTheme.current.tokens.glass.border))
    }
}

@Composable
fun V9PMSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .size(width = 56.dp, height = 48.dp)
            .clip(smoothCorner(16.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            ),
        contentAlignment = Alignment.Center
    ) {
        SwitchTrack(checked, enabled)
    }
}

/** Non-interactive so an enclosing toggleable row remains the single accessible target. */
@Composable
internal fun SwitchTrack(checked: Boolean, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val target = if (checked) 1f else 0f
    val position = selectionMotion(target)
    val track = if (checked) colors.primary else colors.surfaceVariant
    val thumb = if (checked) colors.onPrimary else colors.onSurfaceVariant
    Box(Modifier.size(46.dp, 28.dp).background(track.copy(alpha = if (enabled) 1f else .38f), CircleShape)
        .border(1.dp, colors.outline.copy(alpha = .65f), CircleShape).padding(4.dp)) {
        Box(Modifier.offset { IntOffset((18.dp * (position?.value ?: target)).roundToPx(), 0) }.size(20.dp)
            .background(thumb.copy(alpha = if (enabled) 1f else .45f), CircleShape))
    }
}

@Composable
fun V9PMDialogSurface(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest) {
        DialogEnterMotion {
            com.companion.cc.ui.theme.GlassDialogSurface(modifier = modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun V9PMChoiceRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable BoxScope.() -> Unit = {},
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val fill = when {
        !enabled -> colors.onSurface.copy(alpha = 0.04f)
        selected -> colors.primaryContainer
        else -> colors.surface.copy(alpha = 0.32f)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(fill, shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            )
            .semantics {
                if (selected) stateDescription = "已选中"
                if (!enabled) disabled()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface.copy(alpha = if (enabled) 1f else 0.42f), fontWeight = FontWeight.Medium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.42f)) }
        }
        Box(content = trailing)
    }
}
