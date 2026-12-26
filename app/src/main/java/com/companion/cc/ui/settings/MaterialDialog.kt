package com.companion.cc.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.companion.cc.ui.chat.GlassStarCore
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.companion.cc.ui.components.DialogEnterMotion
import com.companion.cc.ui.designsystem.*
import com.companion.cc.ui.theme.*
import kotlin.math.roundToInt

// Keep Slider's measured track stable across the platform dialog's wrap and minimum-width passes.
@Composable
internal fun AppearanceSliderDialog(close: () -> Unit, wide: Boolean = false, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogEnterMotion {
            GlassDialogSurface(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = if (wide) 660.dp else 460.dp).fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun MaterialDialog(initial: MaterialStyle, opacity: Float, close: () -> Unit, apply: (MaterialStyle, Float?) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(initial) }
    var density by rememberSaveable { mutableFloatStateOf(opacity) }
    val transparent = selected == MaterialStyle.GLASS || selected == MaterialStyle.LIQUID
    val simple = LocalSimpleMaterial.current
    val configuration = LocalConfiguration.current
    val wide = configuration.screenWidthDp >= 600 && configuration.screenHeightDp < 480
    AppearanceSliderDialog(close, wide) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                val preview: @Composable () -> Unit = {
                    Text("材质与星核", Modifier.semantics { heading() }.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                    val value = if (transparent) density else opacity
                    if (auroraMotionEnabled()) {
                        Crossfade(selected, animationSpec = tween(AuroraDuration.Select), label = "材质预览") {
                            MaterialSample(it, value)
                        }
                    } else MaterialSample(selected, value)
                }
                if (wide) Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { preview() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    if (!wide) preview()
                    if (simple) Text("应用后将退出精简材质。", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                    val tokens = LocalVisualTheme.current.tokens
                    val swatch = remember(tokens.accent, tokens.backdrop.baseStart) {
                        Brush.linearGradient(listOf(tokens.accent, tokens.backdrop.baseStart, tokens.accent))
                    }
                    Column(Modifier.selectableGroup().padding(top = 8.dp)) {
                        MaterialStyle.entries.forEach { style ->
                            val active = style == selected
                            val shape = MaterialTheme.shapes.medium
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape)
                                .selectable(active, role = Role.RadioButton, onClick = rememberTactileAction { selected = style })
                                .then(if (active) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(32.dp).background(swatch, MaterialTheme.shapes.small)
                                    .materialSurface(style, tokens.backdrop.isDark, MaterialTheme.shapes.small))
                                Text(style.label.substringBefore(' '), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                                if (active) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                    if (transparent) {
                        Text("玻璃浓度  ${(density * 100).roundToInt()}%", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
                        Slider(density, { density = it }, valueRange = .28f.. .88f,
                            modifier = Modifier.semantics { contentDescription = "玻璃浓度" })
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = close) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = rememberTactileAction { apply(selected, density.takeIf { transparent && it != opacity }) }) { Text("应用") }
            }
        }
    }
}

/** Preview only. Keep the draft scoped to the sample, including its surface tokens. */
@Composable
internal fun MaterialSample(style: MaterialStyle, opacity: Float) {
    val root = LocalVisualTheme.current
    val dark = root.tokens.backdrop.isDark
    val current = LocalVisualCustomization.current
    val preview = remember(current, opacity) { current.copy(glassOpacity = opacity) }
    val theme = remember(dark, preview, root.effectTier) {
        VisualThemeResolver.resolve(dark, VisualRoute.CHAT, null, preview, root.effectTier)
    }
    CompositionLocalProvider(LocalSurfaceMaterial provides style, LocalSimpleMaterial provides false,
        LocalVisualCustomization provides preview, LocalVisualTheme provides theme) {
        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(theme.tokens.backdrop.baseStart)) {
            AsyncImage(fluxArtwork(preview.fluxTheme, dark, immersive = true), null, Modifier.matchParentSize(),
                alignment = androidx.compose.ui.BiasAlignment(0f, -.52f), contentScale = ContentScale.Crop)
            Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val screen = LocalConfiguration.current
                val largeText = LocalDensity.current.fontScale * LocalFontScale.current > 1.4f
                val coreSize = when {
                    screen.screenHeightDp < 400 && largeText -> 80.dp
                    screen.screenHeightDp < 400 -> 100.dp
                    else -> 116.dp
                }
                GlassStarCore("预览", null, Modifier.size(coreSize), OrbState.Idle, .7f)
                Text(when (style) {
                    MaterialStyle.GLASS -> "透亮的边缘，柔和的折光"
                    MaterialStyle.MATTE -> "低反光，纯色底"
                    MaterialStyle.LIQUID -> "流动的光带与水波"
                    MaterialStyle.FABRIC -> "交错的细密织纹"
                    MaterialStyle.SANDBLASTED -> "细颗粒，柔和散射"
                }, Modifier.materialSurface(style, dark, MaterialTheme.shapes.medium).padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = theme.tokens.contentPrimary)
            }
        }
    }
}
