package com.companion.cc.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Portrait
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.theme.PortraitAlbum
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.smoothCorner
import java.io.File
import kotlinx.coroutines.flow.StateFlow

private val PortraitSlot.label: String
    get() = when (this) {
        PortraitSlot.NEUTRAL -> "日常"
        PortraitSlot.REPLYING -> "回复中"
        PortraitSlot.HAPPY -> "开心"
        PortraitSlot.SAD -> "难过"
        PortraitSlot.ANXIOUS -> "不安"
        PortraitSlot.TIRED -> "疲惫"
    }

private object LocalPortraitPicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal class PortraitPanel(
    val owner: PortraitOwner,
    val album: PortraitAlbum,
    val open: () -> Unit,
    val hide: () -> Unit
)

@Composable
internal fun rememberPortraitPanel(
    character: ChatCharacter?,
    viewModel: PortraitViewModel = hiltViewModel()
): PortraitPanel? {
    val userId by viewModel.userId.collectAsStateWithLifecycle()
    val user = userId ?: return null
    if (character == null || (character is ChatCharacter.Custom && character.userId != user)) return null
    val owner = remember(user, character.id) { PortraitOwner(user, character.id) }
    return key(owner) {
        val album by remember(owner) { viewModel.album(owner) }.collectAsStateWithLifecycle(initialValue = null)
        val current = album
        if (current == null) null else rememberLoadedPortraitPanel(owner, current, viewModel)
    }
}

@Composable
private fun rememberLoadedPortraitPanel(
    owner: PortraitOwner,
    current: PortraitAlbum,
    viewModel: PortraitViewModel
): PortraitPanel {
    var open by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerError by rememberSaveable { mutableStateOf<String?>(null) }
    // Separate launcher from chat attachments. Restore only the target slot, never the URI.
    val picker = rememberLauncherForActivityResult(LocalPortraitPicker) { uri ->
        val slot = PortraitSlot.entries.firstOrNull { pending == "${owner.directoryName}:${it.name}" }
        pending = null
        if (slot != null && uri != null) viewModel.replace(owner, slot, uri)
    }
    val edit by viewModel.edit.collectAsStateWithLifecycle()
    val status = edit?.takeIf { it.owner == owner }
    if (open || status?.error != null) {
        PortraitDialog(
            album = current,
            busy = edit?.saving == true || pending != null,
            error = pickerError ?: status?.error,
            onDismiss = {
                open = false
                pickerError = null
                viewModel.dismissError(owner)
            },
            onPick = { slot ->
                pickerError = null
                pending = "${owner.directoryName}:${slot.name}"
                try {
                    picker.launch(CharacterPortraitStore.MIME_TYPES.toTypedArray())
                } catch (_: ActivityNotFoundException) {
                    pending = null
                    pickerError = "未找到可用的本地文件选择器"
                } catch (_: SecurityException) {
                    pending = null
                    pickerError = "无法打开本地文件选择器"
                }
            },
            onVisible = { viewModel.setVisible(owner, it) },
            onRemove = { viewModel.remove(owner, it) },
            onClear = { viewModel.clear(owner) }
        )
    }
    return remember(owner, current) {
        PortraitPanel(owner, current, open = { open = true }, hide = { viewModel.setVisible(owner, false) })
    }
}

/** A separate, bounded viewport above the reverse list. Yield it to messages when the IME is tall. */
@Composable
internal fun PortraitStage(panel: PortraitPanel, emotion: StateFlow<EmotionalState>, replying: Boolean) {
    if (!panel.album.visible) return
    key(panel.owner, panel.album.revision) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxHeight < 288.dp) return@BoxWithConstraints
            val state by emotion.collectAsStateWithLifecycle()
            val files = panel.album.files
            val expression = selectPortrait(state.mood, replying, files.keys) ?: return@BoxWithConstraints
            var failed by remember(expression) { mutableStateOf(false) }
            val shown = if (failed) PortraitSlot.NEUTRAL else expression
            val tint = MaterialTheme.colorScheme.primary
            val glow = remember(tint) { Brush.radialGradient(listOf(tint.copy(alpha = 0.16f), Color.Transparent)) }
            Box(
                Modifier.fillMaxWidth().height(minOf(maxHeight * 0.34f, 260.dp)).background(glow),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(
                    targetState = shown,
                    modifier = Modifier.fillMaxHeight().fillMaxWidth(0.68f)
                        .clickable(role = Role.Button, onClickLabel = "管理角色立绘", onClick = panel.open),
                    animationSpec = tween(AuroraDuration.BubbleIn),
                    label = "portraitExpression"
                ) { slot ->
                    PortraitImage(
                        file = files.getValue(slot),
                        description = "角色立绘 · ${slot.label}",
                        modifier = Modifier.fillMaxSize(),
                        onError = { if (slot == expression) failed = true }
                    )
                }
                V9PMIconButton(
                    icon = Icons.Default.VisibilityOff,
                    contentDescription = "隐藏角色立绘",
                    onClick = panel.hide,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun PortraitImage(file: File, description: String?, modifier: Modifier, onError: () -> Unit = {}) {
    val context = LocalContext.current
    val request = remember(context, file) {
        ImageRequest.Builder(context).data(file)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .networkCachePolicy(CachePolicy.DISABLED)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = description,
        contentScale = ContentScale.Fit,
        modifier = modifier,
        error = rememberVectorPainter(Icons.Default.BrokenImage),
        onError = { onError() }
    )
}

@Composable
private fun PortraitDialog(
    album: PortraitAlbum,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPick: (PortraitSlot) -> Unit,
    onVisible: (Boolean) -> Unit,
    onRemove: (PortraitSlot) -> Unit,
    onClear: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val hasNeutral = PortraitSlot.NEUTRAL in album.files
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("角色立绘", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                V9PMIconButton(Icons.Default.Close, "关闭立绘设置", onDismiss)
            }
            Text(
                "选择本机 PNG、WebP 或 JPEG，每张不超过 12 MiB。仅保存在本机，不随消息发送。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
            )
            if (error != null || busy) {
                Text(
                    error ?: "正在保存…",
                    modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (error == null) colors.primary else colors.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (hasNeutral) {
                Row(
                    Modifier.fillMaxWidth().toggleable(album.visible, enabled = !busy, role = Role.Switch,
                        onValueChange = onVisible),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("聊天时显示立绘", modifier = Modifier.weight(1f))
                    Switch(checked = album.visible, onCheckedChange = null, enabled = !busy)
                }
            }
            Text(
                if (hasNeutral) "表情会随心情和回复状态切换，未设置时沿用日常。空间不足时会自动收起。"
                else "先添加日常立绘，再按需添加不同表情。推荐透明背景的竖图。",
                modifier = Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
            )
            for (slot in PortraitSlot.entries) {
                val file = album.files[slot]
                if (!hasNeutral && file == null && slot != PortraitSlot.NEUTRAL) continue
                val action = if (file == null) "添加" else "替换"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).clip(smoothCorner(14.dp))
                            .clickable(enabled = !busy, role = Role.Button, onClickLabel = "$action${slot.label}立绘") { onPick(slot) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(Modifier.size(44.dp, 52.dp).clip(smoothCorner(12.dp))
                            .background(colors.primary.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                            if (file == null) Icon(Icons.Default.Portrait, null, tint = colors.onSurfaceVariant)
                            else key(album.revision) { PortraitImage(file, null, Modifier.fillMaxSize()) }
                        }
                        Text(slot.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(action, color = colors.primary, style = MaterialTheme.typography.labelLarge)
                    }
                    if (file != null && slot != PortraitSlot.NEUTRAL) {
                        IconButton(enabled = !busy, onClick = { onRemove(slot) }) {
                            Icon(Icons.Default.DeleteOutline, "移除${slot.label}立绘")
                        }
                    } else Spacer(Modifier.width(48.dp))
                }
            }
            if (album.files.isNotEmpty()) {
                TextButton(enabled = !busy, onClick = { confirmClear = true }) {
                    Text("清除全部立绘", color = colors.error)
                }
            }
        }
    }
    if (confirmClear) {
        com.companion.cc.ui.theme.GlassAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除该角色的全部立绘？", style = MaterialTheme.typography.titleMedium) },
            text = { Text("只删除应用内的副本，不影响相册里的原图。") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) { Text("清除", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
}
