package com.companion.cc.ui.companion

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.theme.Outfit
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.ui.chat.ImmersivePortrait
import com.companion.cc.ui.chat.PortraitViewModel
import com.companion.cc.ui.chat.rememberPortraitPanel
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.theme.GlassAlertDialog
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

private object LocalOutfitPicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun WardrobeSection(
    userId: String,
    character: ChatCharacter,
    viewModel: WardrobeViewModel = hiltViewModel(),
    portraits: PortraitViewModel = hiltViewModel()
) {
    val panel = rememberPortraitPanel(character, portraits) ?: return
    val owner = panel.owner
    if (owner.userId != userId) return
    val album = panel.album
    val wardrobe = album.wardrobe
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerError by remember { mutableStateOf<String?>(null) }
    var add by remember { mutableStateOf<Outfit?>(null) }
    var remove by remember { mutableStateOf<Outfit?>(null) }
    var showModel by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(LocalOutfitPicker) { uri ->
        val slot = Outfit.entries.firstOrNull { pending == "${owner.directoryName}:${it.name}" }
        pending = null
        if (slot != null && uri != null) viewModel.replace(owner, slot, uri)
    }
    val enabled = pending == null && !viewModel.busy
    val model = wardrobe.selected == null && album.useAvatar
    val preview = wardrobe.selected ?: album.files[PortraitSlot.NEUTRAL]
    UtilitySection("形象与衣橱") {
        when {
            model -> V9PMActionButton("预览动态形象", { showModel = true })
            preview != null -> key(album.revision) {
                OutfitImage(preview, "形象预览 · ${wardrobe.active?.label ?: "日常立绘"}",
                    Modifier.fillMaxWidth().height(220.dp))
            }
            else -> Text("还没有立绘。可以添加一套服装，或为角色设置日常立绘和动态形象。")
        }
        if ((preview != null || model) && !album.visible) {
            TextButton(onClick = { portraits.setVisible(owner, true) }) { Text("已隐藏 · 在聊天中显示") }
        }
        TextButton(onClick = panel.open) { Text("管理立绘与动态形象") }
        Text("穿上后，聊天使用这张静态形象。恢复原形象即可继续使用表情和动态模型，不更改头像。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (wardrobe.selected != null) {
            TextButton(onClick = { viewModel.select(owner, null) }, enabled = enabled) { Text("恢复原形象") }
        }
        (pickerError ?: viewModel.error(owner))?.let { message ->
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
        if (viewModel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (slot in Outfit.entries) {
            val file = wardrobe.outfits[slot]
            val active = wardrobe.active == slot
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (file != null) key(album.revision, slot) {
                    OutfitImage(file, null, Modifier.size(40.dp, 52.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(slot.label, style = MaterialTheme.typography.titleSmall)
                    if (active) Text("当前形象", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    else if (file != null) TextButton(enabled = enabled, onClick = { viewModel.select(owner, slot) }) { Text("穿上") }
                }
                if (file == null) {
                    TextButton(enabled = enabled, onClick = { add = slot }) { Text("添加图片") }
                } else IconButton(enabled = enabled, onClick = { add = slot }) {
                    Icon(Icons.Outlined.Image, "替换${slot.label}")
                }
                if (file != null) IconButton(enabled = enabled, onClick = { remove = slot }) {
                    Icon(Icons.Outlined.DeleteOutline, "移除${slot.label}")
                }
            }
        }
    }
    if (showModel && model) {
        V9PMDialogSurface(onDismissRequest = { showModel = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                val previewPanel = remember(panel) { com.companion.cc.ui.chat.PortraitPanel(
                    owner, album.copy(visible = true), panel.open, { showModel = false }) }
                ImmersivePortrait(previewPanel, remember { MutableStateFlow(EmotionalState.default()) },
                    replying = false, modifier = Modifier.fillMaxWidth().height(320.dp), latest = null)
                V9PMActionButton("关闭预览", { showModel = false })
            }
        }
    }
    add?.let { slot ->
        GlassAlertDialog(
            onDismissRequest = { add = null },
            title = { Text(if (slot in wardrobe.outfits) "替换${slot.label}？" else "添加${slot.label}") },
            text = { Text("请只使用自己创作或已获授权的图片。图片只保存在本机，不随消息发送。支持 PNG、JPEG、WebP，最大 12 MiB。") },
            confirmButton = {
                TextButton(onClick = {
                    add = null
                    pickerError = null
                    pending = "${owner.directoryName}:${slot.name}"
                    try {
                        picker.launch(CharacterPortraitStore.MIME_TYPES.toTypedArray())
                    } catch (_: ActivityNotFoundException) {
                        pending = null
                        pickerError = "未找到本地文件选择器"
                    } catch (_: SecurityException) {
                        pending = null
                        pickerError = "没有权限打开文件选择器"
                    }
                }) { Text("有权使用，选择图片") }
            },
            dismissButton = { TextButton(onClick = { add = null }) { Text("取消") } }
        )
    }
    remove?.let { slot ->
        GlassAlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("移除${slot.label}？") },
            text = { Text("只移除本机副本，不会删除原图。移除正在穿的服装后会恢复原形象。") },
            confirmButton = { TextButton(onClick = { remove = null; viewModel.remove(owner, slot) }) {
                Text("移除", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun OutfitImage(file: File, description: String?, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(context, file) {
        ImageRequest.Builder(context).data(file).memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED).networkCachePolicy(CachePolicy.DISABLED).build()
    }
    AsyncImage(request, description, modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant),
        contentScale = ContentScale.Fit, error = rememberVectorPainter(Icons.Outlined.BrokenImage))
}
