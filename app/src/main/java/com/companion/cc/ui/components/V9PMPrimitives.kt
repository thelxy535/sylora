package com.companion.cc.ui.components

import androidx.compose.foundation.background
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
import com.companion.cc.ui.theme.LocalMatteSurfaces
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
    size: Dp = 48.dp,
    iconSize: Dp = 20.dp,
    shape: Shape = CircleShape,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    val colors = MaterialTheme.colorScheme
    val fill = when {
        selected -> colors.primaryContainer
        enabled -> if (LocalMatteSurfaces.current) colors.surface else LocalVisualTheme.current.tokens.glass.compactFill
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
        Box(Modifier.size(size).background(fill, shape).border(.5.dp, LocalVisualTheme.current.tokens.glass.border, shape),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = ink.copy(alpha = if (enabled) 1f else .42f), modifier = Modifier.size(iconSize))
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
    val fill = if (LocalMatteSurfaces.current) colors.surface else LocalVisualTheme.current.tokens.glass.compactFill
    Column(modifier = modifier.fillMaxWidth().background(fill)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onNavigateBack != null) {
                V9PMIconButton(Icons.Default.ArrowBack, navigationContentDescription, onNavigateBack, size = 48.dp, tint = colors.onSurface)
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
                    size = 48.dp,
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
