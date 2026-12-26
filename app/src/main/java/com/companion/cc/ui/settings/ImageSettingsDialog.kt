package com.companion.cc.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Portrait
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.domain.model.BackdropKind
import com.companion.cc.domain.model.BackdropTarget
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.VisualBackdrop
import com.companion.cc.ui.chat.LocalPortraitPicker
import com.companion.cc.ui.chat.PortraitViewModel
import com.companion.cc.ui.chat.rememberPortraitPanel
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import kotlin.math.roundToInt

private val BackdropTarget.label get() = when (this) {
    BackdropTarget.HOME -> "消息"
    BackdropTarget.CHAT -> "对话"
    BackdropTarget.UTILITY -> "其他页面"
}

@Composable
internal fun ImageSettingsDialog(
    viewModel: SettingsViewModel,
    portraits: PortraitViewModel,
    characters: List<ChatCharacter>,
    selected: ChatCharacter?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    avatars: @Composable () -> Unit
) {
    val visual by viewModel.visualCustomization.collectAsStateWithLifecycle()
    val busy by viewModel.backdropBusy.collectAsStateWithLifecycle()
    val message by viewModel.visualCustomizationMessage.collectAsStateWithLifecycle()
    var choosingCharacter by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<BackdropTarget?>(null) }
    val picker = rememberLauncherForActivityResult(LocalPortraitPicker) { uri ->
        val target = pending
        pending = null
        if (uri != null && target != null) viewModel.selectVisualBackdrop(target, uri)
    }
    fun pick(target: BackdropTarget) {
        pending = target
        try {
            picker.launch(CharacterPortraitStore.MIME_TYPES.toTypedArray())
        } catch (_: ActivityNotFoundException) {
            pending = null
            viewModel.reportBackdropPickerUnavailable()
        } catch (_: SecurityException) {
            pending = null
            viewModel.reportBackdropPickerUnavailable()
        }
    }

    AppearanceSliderDialog(onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("角色图与背景", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭") }
            }
            val panel = rememberPortraitPanel(selected, portraits)
            if (selected != null) {
                if (characters.size > 1) {
                    AppearanceLink(Icons.Outlined.Group, "角色", selected.name) { choosingCharacter = true }
                } else {
                    Text(selected.name, style = MaterialTheme.typography.bodyMedium)
                }
                if (panel != null) {
                    AppearanceLink(Icons.Outlined.Portrait, "立绘与动态形象", when {
                        panel.album.wardrobe.selected != null -> if (panel.album.visible) "衣橱服装" else "隐藏"
                        panel.album.avatar == null && panel.album.files.isEmpty() -> "未设置"
                        panel.album.visible -> "显示"
                        else -> "隐藏"
                    }, panel.open)
                }
            }
            SettingsHeading("自定义背景")
            Text("仅保存在本机。支持 JPEG、PNG、WebP，每张不超过 12 MiB。",
                style = MaterialTheme.typography.bodySmall, color = LocalVisualTheme.current.tokens.contentSecondary)
            val notice = if (busy) "正在保存背景…" else message
            if (notice != null) Text(notice, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium)
            for (target in BackdropTarget.entries) {
                BackdropControl(target, visual.backdropFor(target), enabled = !busy && pending == null,
                    onPick = { pick(target) }, onClear = { viewModel.clearVisualBackdrop(target) },
                    onAdjust = { image, scrim -> viewModel.saveBackdropAppearance(target, image, scrim) })
            }
            SettingsHeading("头像")
            avatars()
        }
    }
    if (choosingCharacter && selected != null) {
        ChoiceDialog("选择角色", characters.map { it.id to it.name }, selected.id, { choosingCharacter = false }, onSelect)
    }
}

@Composable
private fun BackdropControl(
    target: BackdropTarget, backdrop: VisualBackdrop, enabled: Boolean, onPick: () -> Unit,
    onClear: () -> Unit, onAdjust: (Float, Float) -> Unit
) {
    val hasImage = backdrop.kind == BackdropKind.IMAGE
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).tactileClickable(enabled, Role.Button, onPick)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasImage) AsyncImage(model = backdrop.managedImageReference, contentDescription = null,
            modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
        Text(target.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(if (hasImage) "更换" else "选择图片", style = MaterialTheme.typography.bodyMedium,
            color = LocalVisualTheme.current.tokens.contentSecondary)
    }
    if (hasImage) {
        // A completed save from the other slider must not overwrite the current drag.
        var image by remember(backdrop.managedImageReference, backdrop.imageOpacity) { mutableFloatStateOf(backdrop.imageOpacity) }
        var scrim by remember(backdrop.managedImageReference, backdrop.scrimOpacity) { mutableFloatStateOf(backdrop.scrimOpacity) }
        val commit = { onAdjust(image, scrim) }
        Text("图片不透明度  ${(image * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
        Slider(image, { image = it }, enabled = enabled, onValueChangeFinished = commit,
            modifier = Modifier.semantics { contentDescription = "${target.label}背景图片不透明度" })
        Text("遮罩强度  ${(scrim * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
        Slider(scrim, { scrim = it }, enabled = enabled, onValueChangeFinished = commit,
            modifier = Modifier.semantics { contentDescription = "${target.label}背景遮罩强度" })
        TextButton(onClick = onClear, enabled = enabled) { Text("恢复${target.label}默认背景") }
    }
    Divider(color = LocalVisualTheme.current.tokens.contentPrimary.copy(alpha = .1f), thickness = .5.dp)
}
