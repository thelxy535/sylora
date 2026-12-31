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
import com.companion.cc.domain.model.Message
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.auroraMotionEnabled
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

internal object LocalPortraitPicker : ActivityResultContracts.OpenDocument() {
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
        val avatar = pending == "${owner.directoryName}:zip"
        pending = null
        if (uri != null) {
            if (avatar) viewModel.importAvatar(owner, uri)
            else if (slot != null) viewModel.replace(owner, slot, uri)
        }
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
                pending = "${owner.directoryName}:${slot?.name ?: "zip"}"
                try {
                    picker.launch(if (slot == null) arrayOf("application/zip", "application/x-zip-compressed")
                        else CharacterPortraitStore.MIME_TYPES.toTypedArray())
                } catch (_: ActivityNotFoundException) {
                    pending = null
                    pickerError = "未找到可用的本地文件选择器"
                } catch (_: SecurityException) {
                    pending = null
                    pickerError = "无法打开本地文件选择器"
                }
            },
            onVisible = { viewModel.setVisible(owner, it) },
            onUseAvatar = { viewModel.useAvatar(owner, it) },
            onRemoveAvatar = { viewModel.removeAvatar(owner) },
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
internal fun PortraitStage(panel: PortraitPanel, emotion: StateFlow<EmotionalState>, replying: Boolean, latest: Message?) {
    if (!panel.album.visible) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxHeight >= 288.dp) {
            val tint = MaterialTheme.colorScheme.primary
            val glow = remember(tint) { Brush.radialGradient(listOf(tint.copy(alpha = 0.16f), Color.Transparent)) }
            ImmersivePortrait(panel, emotion, replying,
                Modifier.fillMaxWidth().height(minOf(maxHeight * 0.34f, 260.dp)).background(glow), latest)
        }
    }
}

private val avatarExpressions = PortraitSlot.entries.toSet()

internal val PortraitAlbum.stageFiles: Map<PortraitSlot, File>
    get() = wardrobe.selected?.let { mapOf(PortraitSlot.NEUTRAL to it) } ?: files

internal val PortraitAlbum.stageAvatar: File?
    get() = avatar.takeIf { useAvatar && wardrobe.selected == null }

@Composable
internal fun ImmersivePortrait(panel: PortraitPanel, emotion: StateFlow<EmotionalState>, replying: Boolean, modifier: Modifier, latest: Message?) {
    if (!panel.album.visible) return
    val state by emotion.collectAsStateWithLifecycle()
    val selected = panel.album.wardrobe.selected
    val files = remember(panel.album) { panel.album.stageFiles }
    val avatar = panel.album.stageAvatar
    val cue = remember(latest, replying) {
        if (!replying) latest?.let { portraitCue(it, System.currentTimeMillis()) } else null
    }
    var reaction by remember(latest, cue) { mutableStateOf(cue) }
    LaunchedEffect(latest, cue) {
        if (cue != null) {
            kotlinx.coroutines.delay(3_000)
            reaction = null
        }
    }
    val available = if (avatar != null) avatarExpressions else files.keys
    val baseline = selectPortrait(state.mood, replying, available) ?: return
    val expression = reaction?.takeIf { it in available } ?: baseline
    key(panel.owner, panel.album.revision, selected) {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (avatar != null) {
                AnimatedPortrait(avatar, panel.owner, expression, panel.open)
            } else {
                var failed by remember(expression) { mutableStateOf(false) }
                Crossfade(
                    targetState = if (failed) PortraitSlot.NEUTRAL else expression,
                    modifier = Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = "管理角色形象", onClick = panel.open),
                    animationSpec = tween(if (auroraMotionEnabled()) AuroraDuration.BubbleIn else 0),
                    label = "portraitExpression"
                ) { slot ->
                    PortraitImage(files.getValue(slot), "角色立绘 · ${slot.label}", Modifier.fillMaxSize(),
                        onError = { if (slot == expression) failed = true })
                }
            }
            V9PMIconButton(
                icon = Icons.Default.VisibilityOff,
                contentDescription = if (avatar == null) "隐藏角色立绘" else "隐藏动态形象",
                onClick = panel.hide,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp)
            )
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
    onPick: (PortraitSlot?) -> Unit,
    onUseAvatar: (Boolean) -> Unit,
    onRemoveAvatar: () -> Unit,
    onVisible: (Boolean) -> Unit,
    onRemove: (PortraitSlot) -> Unit,
    onClear: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val hasNeutral = PortraitSlot.NEUTRAL in album.files
    val wearingOutfit = album.wardrobe.selected != null
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmRemoveAvatar by rememberSaveable { mutableStateOf(false) }
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("角色形象", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                V9PMIconButton(Icons.Default.Close, "关闭形象设置", onDismiss)
            }
            Text(
                "形象按角色保存在本机，不随消息发送。请使用可信、有权使用的素材。",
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
            if (hasNeutral || album.avatar != null || wearingOutfit) {
                Row(
                    Modifier.fillMaxWidth().toggleable(album.visible, enabled = !busy, role = Role.Switch,
                        onValueChange = onVisible),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("聊天时显示形象", modifier = Modifier.weight(1f))
                    Switch(checked = album.visible, onCheckedChange = null, enabled = !busy)
                }
            }
            if (wearingOutfit) {
                Text("当前穿戴了衣橱服装。取消穿戴后，聊天中才会使用这里的立绘或动态形象。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Text("Live2D 动态形象", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            val supported = android.os.Process.is64Bit()
            Text(if (supported) "导入含一个 .model3.json、.moc3 和 PNG 贴图的 ZIP，最大 64 MiB。轻触头部或身体，长按管理形象。视线、表情与朗读口型取决于模型、语音服务和动效设置。"
                else "动态形象需要 64 位应用环境，当前可使用静态立绘。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (album.avatar != null && hasNeutral) {
                Row(Modifier.fillMaxWidth().toggleable(album.useAvatar, enabled = !busy && supported,
                    role = Role.Switch, onValueChange = onUseAvatar), verticalAlignment = Alignment.CenterVertically) {
                    Text("使用动态形象代替立绘", Modifier.weight(1f))
                    Switch(album.useAvatar, onCheckedChange = null, enabled = !busy && supported)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (supported) OutlinedButton(onClick = { onPick(null) }, enabled = !busy) {
                    Text(if (album.avatar == null) "导入 Live2D ZIP" else "替换动态形象")
                }
                if (album.avatar != null) TextButton(onClick = { confirmRemoveAvatar = true }, enabled = !busy) {
                    Text("移除", color = colors.error)
                }
            }
            com.companion.cc.ui.voice.CharacterResourceLinks("Live2D 资源", listOf(
                "Live2D 官方 · 示例模型" to "https://www.live2d.com/zh-CHS/learn/sample/",
                "Live2D 官方 · 示例使用条款" to "https://www.live2d.com/en/learn/sample/model-terms/",
                "nizima · 模型与委托" to "https://nizima.com/",
                "BOOTH · Live2D 商品" to "https://booth.pm/en/search/live2d"
            ), "先确认授权和运行时文件。仅有 .cmo3 工程、PSD 或立绘不能直接导入，打包时保留相对路径。", enabled = !busy)
            Text("静态立绘", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            Text(
                "PNG、WebP 或 JPEG，每张最多 12 MiB。" + if (hasNeutral) "表情随心情和回复状态切换，未设置时沿用日常。"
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
    if (confirmRemoveAvatar) {
        com.companion.cc.ui.theme.GlassAlertDialog(
            onDismissRequest = { confirmRemoveAvatar = false },
            title = { Text("移除动态形象？", style = MaterialTheme.typography.titleMedium) },
            text = { Text("只移除本机的模型副本，保留静态立绘和原始 ZIP。") },
            confirmButton = {
                TextButton(onClick = { confirmRemoveAvatar = false; onRemoveAvatar() }) { Text("移除", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveAvatar = false }) { Text("取消") } }
        )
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
