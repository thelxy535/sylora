package com.companion.cc.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.companion.cc.ui.components.SwitchTrack
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.designsystem.pressResponse
import com.companion.cc.ui.designsystem.selectionMotion
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.companion.cc.ui.components.ThemeModeV7
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.designsystem.MaterialStyle
import com.companion.cc.ui.theme.LocalFontScale
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.TactileIntensityPreference
import com.companion.cc.ui.theme.VisualEffectsPreference
import com.companion.cc.ui.theme.fluxArtwork
import com.companion.cc.ui.theme.rememberTactileAction
import com.companion.cc.ui.theme.tactileClickable

private val palettes = ThemeModeV7.entries.filterNot { it == ThemeModeV7.SYSTEM }
// The luminous part of the portrait artwork sits near 29% of the screen height.
private val previewFocus = androidx.compose.ui.BiasAlignment(0f, -.59f)

private val fonts = listOf("small" to "小", "medium" to "标准", "large" to "大", "xlarge" to "超大")
private val textures = MaterialStyle.entries.map { it.name to it.label.substringBefore(' ') }
private val intensities = listOf(
    TactileIntensityPreference.SYSTEM to "跟随系统", TactileIntensityPreference.LIGHT to "轻",
    TactileIntensityPreference.MEDIUM to "中", TactileIntensityPreference.STRONG to "强",
    TactileIntensityPreference.OFF to "关闭"
)
private val accents = listOf(null to "随主题", "#2EA985" to "绿", "#C97BA8" to "粉", "#D69A4F" to "琥珀", "#8B7FD6" to "紫")
private enum class Panel { RESET, FONT, MATERIAL, ACCENT, TACTILE }

@Composable
internal fun AppearanceSettings(
    viewModel: SettingsViewModel,
    materialStyle: String,
    characterName: String?,
    onImages: () -> Unit
) {
    val theme by viewModel.themeMode.collectAsStateWithLifecycle()
    val font by viewModel.fontSize.collectAsStateWithLifecycle()
    val tactile by viewModel.tactileIntensity.collectAsStateWithLifecycle()
    val visual by viewModel.visualCustomization.collectAsStateWithLifecycle()
    val tokens = LocalVisualTheme.current.tokens
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var previousEffects by rememberSaveable { mutableStateOf(VisualEffectsPreference.AUTO) }
    val close = { panel = null }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("设置", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Normal, color = tokens.contentPrimary)
            V9PMIconButton(Icons.Outlined.Restore, "恢复默认外观", { panel = Panel.RESET }, size = 40.dp)
        }
        Column(Modifier.selectableGroup()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("外观", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall,
                    color = tokens.contentPrimary)
                val system = theme == "system"
                Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .selectable(system, role = Role.RadioButton, onClick = rememberTactileAction { viewModel.saveThemeMode("system") }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (system) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp))
                    Text("跟随系统", style = MaterialTheme.typography.bodySmall,
                        color = if (system) tokens.contentPrimary else tokens.contentSecondary)
                }
            }
            for (row in 0..1) {
                if (row == 1) Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (column in 0..1) {
                        val palette = palettes[row * 2 + column]
                        val mode = palette.name.lowercase()
                        PaletteCard(palette, mode, theme == mode, Modifier.weight(1f)) { viewModel.saveThemeMode(mode) }
                    }
                }
            }
        }
        SettingsHeading("自定义")
        AppearanceLink(Icons.Outlined.Image, "角色图与背景", characterName, onImages)
        SettingsHeading("阅读与交互")
        AppearanceLink(Icons.Outlined.Title, "正文字号", fonts.find { it.first == font }?.second ?: "标准") { panel = Panel.FONT }
        AppearanceSwitch(Icons.Outlined.Camera, "精简材质", materialStyle == "MATTE", viewModel::setSimpleMaterial)
        AppearanceSwitch(Icons.Outlined.MotionPhotosOff, "减弱动态", visual.effectsPreference == VisualEffectsPreference.REDUCED) { reduced ->
            if (reduced) previousEffects = visual.effectsPreference
            viewModel.saveVisualEffectsPreference(if (reduced) VisualEffectsPreference.REDUCED else previousEffects)
        }
        AppearanceLink(Icons.Outlined.Vibration, "触感强度", intensities.first { it.first == tactile }.second) { panel = Panel.TACTILE }
        AppearanceLink(Icons.Outlined.Layers, "材质风格", textures.find { it.first == materialStyle }?.second) { panel = Panel.MATERIAL }
        AppearanceLink(Icons.Outlined.Palette, "强调色", accents.find { it.first == visual.accentHex }?.second ?: visual.accentHex) { panel = Panel.ACCENT }
    }
    when (panel) {
        Panel.RESET -> AlertDialog(
            onDismissRequest = close, title = { Text("恢复默认外观？") },
            text = { Text("恢复星夜、标准字号、玻璃材质、默认强调色和动态效果。保留头像、角色图、自定义背景及其他设置。",
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                previousEffects = VisualEffectsPreference.AUTO
                viewModel.restoreAppearance()
                close()
            }) { Text("恢复") } },
            dismissButton = { TextButton(onClick = close) { Text("取消") } }
        )
        Panel.FONT -> ChoiceDialog("正文字号", fonts, font, close, viewModel::saveFontSize)
        Panel.MATERIAL -> ChoiceDialog("材质风格", textures, materialStyle, close, viewModel::saveMaterialStyle)
        Panel.ACCENT -> ChoiceDialog("强调色", accents, visual.accentHex, close, viewModel::saveVisualAccent) { hex ->
            val color = if (hex == null) tokens.accent else Color(android.graphics.Color.parseColor(hex))
            Box(Modifier.size(20.dp).background(color, CircleShape))
        }
        Panel.TACTILE -> ChoiceDialog("触感强度", intensities, tactile, close, viewModel::saveTactileIntensity)
        null -> Unit
    }
}

@Composable
private fun PaletteCard(palette: ThemeModeV7, mode: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val interaction = remember { MutableInteractionSource() }
    val target = if (selected) 1f else 0f
    val focus = selectionMotion(target)
    Column(modifier.selectable(selected, interactionSource = interaction, indication = null,
        role = Role.RadioButton, onClick = rememberTactileAction(action = onSelect))
        .pressResponse(interaction, LocalVisualTheme.current.tokens.backdrop.isDark, shape)
        .background(if (selected) colors.primaryContainer else LocalVisualTheme.current.tokens.glass.compactFill, shape)
        .border(if (selected) 1.5.dp else .5.dp, if (selected) colors.onPrimaryContainer else colors.outlineVariant, shape)) {
        val tile = MaterialTheme.shapes.small
        AsyncImage(
            model = fluxArtwork(mode, dark = palette == ThemeModeV7.DARK || palette == ThemeModeV7.GLACIER, immersive = false),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = previewFocus,
            modifier = Modifier.fillMaxWidth().height(90.dp).padding(5.dp).clip(tile)
        )
        Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 2.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(palette.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
            Icon(Icons.Outlined.Check, null, Modifier.size(20.dp).graphicsLayer {
                alpha = focus?.value ?: target
                scaleX = .65f + .35f * alpha
                scaleY = scaleX
            }.background(colors.onPrimaryContainer, CircleShape).padding(3.dp), tint = colors.primaryContainer)
        }
    }
}

@Composable
internal fun SettingsHeading(title: String) {
    Text(title, Modifier.padding(top = 24.dp, bottom = 6.dp).semantics { heading() },
        color = LocalVisualTheme.current.tokens.contentPrimary, style = MaterialTheme.typography.titleSmall)
}

@Composable
internal fun AppearanceLink(icon: ImageVector, title: String, value: String?, onClick: () -> Unit) {
    val stacked = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale * LocalFontScale.current > 1.3f
    AppearanceRow(icon, title, Modifier.tactileClickable(role = Role.Button, onClick = onClick), if (stacked) value else null) {
        if (!stacked && !value.isNullOrBlank()) Text(value, Modifier.widthIn(max = 100.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            color = LocalVisualTheme.current.tokens.contentSecondary)
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = LocalVisualTheme.current.tokens.contentSecondary)
    }
}

@Composable
private fun AppearanceSwitch(icon: ImageVector, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val click = rememberTactileAction { onChange(!checked) }
    AppearanceRow(icon, title, Modifier.toggleable(checked, role = Role.Switch, onValueChange = { click() })) {
        SwitchTrack(checked)
    }
}

@Composable
private fun AppearanceRow(
    icon: ImageVector, title: String, modifier: Modifier, subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit
) {
    val ink = LocalVisualTheme.current.tokens.contentPrimary
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).then(modifier).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.shapes.small).padding(6.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = LocalVisualTheme.current.tokens.contentSecondary)
        }
        trailing()
    }
    Divider(Modifier.padding(start = 42.dp), color = ink.copy(alpha = .1f), thickness = .5.dp)
}

@Composable
internal fun <T> ChoiceDialog(
    title: String, choices: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onSelect: (T) -> Unit,
    leading: (@Composable (T) -> Unit)? = null
) {
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text(title, Modifier.semantics { heading() }.padding(bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup()) {
                choices.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected == value, role = Role.RadioButton,
                        onClick = rememberTactileAction { onSelect(value); onDismiss() }).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        leading?.invoke(value)
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (selected == value) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp))
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("取消") }
        }
    }
}
