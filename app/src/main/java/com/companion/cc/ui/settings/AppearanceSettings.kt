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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.companion.cc.ui.components.SwitchTrack
import com.companion.cc.ui.designsystem.pressResponse
import com.companion.cc.ui.designsystem.selectionMotion
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.companion.cc.ui.components.ThemeModeV7
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.designsystem.MaterialStyle
import com.companion.cc.ui.onboarding.useSingleColumn
import com.companion.cc.ui.theme.LocalFontScale
import com.companion.cc.ui.theme.LocalCoreMotion
import com.companion.cc.ui.theme.LocalSimpleMaterial
import com.companion.cc.ui.theme.GlassEffectTier
import com.companion.cc.ui.theme.VisualThemeResolver
import com.companion.cc.ui.theme.VisualRoute
import com.companion.cc.ui.theme.LocalTactileIntensityPreference
import com.companion.cc.ui.theme.TactileFeedbackController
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
private val effects = listOf(VisualEffectsPreference.AUTO to "自动", VisualEffectsPreference.ENHANCED to "增强",
    VisualEffectsPreference.REDUCED to "减弱动态")
private val intensities = listOf(
    TactileIntensityPreference.SYSTEM to "跟随系统", TactileIntensityPreference.LIGHT to "轻",
    TactileIntensityPreference.MEDIUM to "中", TactileIntensityPreference.STRONG to "强",
    TactileIntensityPreference.OFF to "关闭"
)
private val accents = listOf(null to "随主题", "#2EA985" to "绿", "#C97BA8" to "粉", "#D69A4F" to "琥珀", "#8B7FD6" to "紫")
private enum class Panel { RESET, FONT, MATERIAL, EFFECTS, ACCENT, TACTILE }

@Composable
internal fun AppearanceSettings(
    viewModel: SettingsViewModel,
    materialStyle: MaterialStyle
) {
    val theme by viewModel.themeMode.collectAsStateWithLifecycle()
    val font by viewModel.fontSize.collectAsStateWithLifecycle()
    val tactile by viewModel.tactileIntensity.collectAsStateWithLifecycle()
    val visual by viewModel.visualCustomization.collectAsStateWithLifecycle()
    val tokens = LocalVisualTheme.current.tokens
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    val simple = LocalSimpleMaterial.current
    val tier = LocalVisualTheme.current.effectTier
    val defaultAccent = remember(theme, tokens.backdrop.isDark) {
        VisualThemeResolver.resolve(tokens.backdrop.isDark, VisualRoute.UTILITY, null,
            visual.copy(accentHex = null, fluxTheme = theme), tier).tokens.accent
    }
    val close = { panel = null }
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = { panel = Panel.RESET }, modifier = Modifier.align(Alignment.End)) {
            Text("恢复默认外观")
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
            val columns = if (stackedSettings()) 1 else 2
            for (row in palettes.indices step columns) {
                if (row > 0) Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (column in 0 until columns) {
                        val palette = palettes[row + column]
                        val mode = palette.name.lowercase()
                        PaletteCard(palette, mode, theme == mode, Modifier.weight(1f)) { viewModel.saveThemeMode(mode) }
                    }
                }
            }
        }
        SettingsHeading("材质与光影")
        AppearanceLink(Icons.Outlined.Layers, "材质与星核", if (simple) "精简" else materialStyle.label.substringBefore(' ')) {
            panel = Panel.MATERIAL
        }
        AppearanceSwitch(Icons.Outlined.Camera, "精简材质", simple, viewModel::setSimpleMaterial)
        if (simple) SettingHint("使用纯色表面与静态星核。关闭后恢复之前的材质。")
        AppearanceLink(Icons.Outlined.MotionPhotosOff, "动态效果", effects.first { it.first == visual.effectsPreference }.second) {
            panel = Panel.EFFECTS
        }
        AppearanceSwitch(Icons.Outlined.Waves, "动态背景", visual.dynamicBackground, viewModel::saveDynamicBackground)
        SettingHint(when {
            tier == GlassEffectTier.STEADY -> "已减弱动态，背景和星核保持静止。"
            !LocalCoreMotion.current -> "系统动画、节电或内存限制生效，已暂停动态效果。"
            tier == GlassEffectTier.BALANCED -> "此设备使用静态背景。星核动效不依赖背景。"
            !visual.dynamicBackground -> "仅关闭背景动画，不影响星核。"
            visual.backdrops.values.any { it.managedImageReference != null } -> "仅主题背景会流动，使用自选图片的页面保持静止。"
            visual.effectsPreference == VisualEffectsPreference.ENHANCED -> "增强光影流动与星核的呼吸幅度。"
            else -> "背景随触碰轻移，节电时自动暂停。"
        })
        SettingsHeading("阅读与交互")
        AppearanceLink(Icons.Outlined.Title, "正文字号", fonts.find { it.first == font }?.second ?: "标准") { panel = Panel.FONT }
        AppearanceLink(Icons.Outlined.Vibration, "触感强度", intensities.first { it.first == tactile }.second) { panel = Panel.TACTILE }
        AppearanceLink(Icons.Outlined.Palette, "强调色", accents.find { it.first == visual.accentHex }?.second ?: visual.accentHex) { panel = Panel.ACCENT }
    }
    when (panel) {
        Panel.RESET -> AlertDialog(
            onDismissRequest = close, title = { Text("恢复默认外观？") },
            text = { Text("恢复星夜、标准字号、玻璃材质、默认强调色、自动动效和动态背景，触感跟随系统。保留头像、角色图与自定义背景。",
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                viewModel.restoreAppearance()
                close()
            }) { Text("恢复") } },
            dismissButton = { TextButton(onClick = close) { Text("取消") } }
        )
        Panel.FONT -> ChoiceDialog("正文字号", fonts, font, close, viewModel::saveFontSize)
        Panel.MATERIAL -> MaterialDialog(materialStyle, visual.glassOpacity, close) { style, opacity ->
            viewModel.saveMaterialStyle(style.name, opacity)
            close()
        }
        Panel.EFFECTS -> ChoiceDialog("动态效果", effects, visual.effectsPreference, close, viewModel::saveVisualEffectsPreference)
        Panel.ACCENT -> ChoiceDialog("强调色", accents, visual.accentHex, close, viewModel::saveVisualAccent) { hex ->
            val color = if (hex == null) defaultAccent else Color(android.graphics.Color.parseColor(hex))
            Box(Modifier.size(20.dp).background(color, CircleShape))
        }
        Panel.TACTILE -> {
            val context = LocalContext.current
            val hint = remember(context, tactile, tier) { TactileFeedbackController(context).capabilityMessage(tactile, tier) }
            ChoiceDialog("触感强度", intensities, tactile, close, viewModel::saveTactileIntensity,
                hint = hint, previewIntensity = { it })
        }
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
private fun SettingHint(text: String) {
    Text(text, Modifier.padding(start = 42.dp, top = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall,
        color = LocalVisualTheme.current.tokens.contentSecondary)
}

@Composable
private fun stackedSettings() = useSingleColumn(LocalConfiguration.current.screenWidthDp,
    LocalDensity.current.fontScale * LocalFontScale.current)

@Composable
internal fun AppearanceLink(icon: ImageVector, title: String, value: String?, onClick: () -> Unit) {
    val stacked = stackedSettings()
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
    hint: String? = null, previewIntensity: ((T) -> TactileIntensityPreference)? = null,
    leading: (@Composable (T) -> Unit)? = null
) {
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text(title, Modifier.semantics { heading() }.padding(bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall,
                color = LocalVisualTheme.current.tokens.contentSecondary)
            Column(Modifier.selectableGroup()) {
                choices.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected == value, role = Role.RadioButton,
                        onClick = rememberTactileAction(
                            tactileIntensity = previewIntensity?.invoke(value) ?: LocalTactileIntensityPreference.current
                        ) { onSelect(value); onDismiss() }).padding(vertical = 8.dp),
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
