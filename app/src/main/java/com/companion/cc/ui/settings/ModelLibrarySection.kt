package com.companion.cc.ui.settings

import android.app.ActivityManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMChoiceRow
import com.companion.cc.ui.components.V9PMDialogSurface

@Composable
internal fun ModelLibrarySection(
    library: ModelLibrary?,
    task: LibraryTask?,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onSelect: (String?) -> Unit,
    onDelete: (String) -> Unit
) {
    val context = LocalContext.current
    val busy = task is LibraryTask.Copying || task is LibraryTask.Saving
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmCloud by rememberSaveable { mutableStateOf(false) }
    val memory = remember(context) {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        if (info.totalMem > 0) "设备内存 ${Formatter.formatShortFileSize(context, info.totalMem)}。" else ""
    }
    UtilitySection(title = "对话模型", icon = Icons.Default.Memory) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (library == null) {
                Text((task as? LibraryTask.Notice)?.message ?: "正在读取模型库…")
                return@Column
            }
            V9PMChoiceRow(
                title = "云端服务",
                subtitle = "需配置 API Key，对话会发送至所选服务。",
                onClick = { if (!library.cloud) confirmCloud = true },
                enabled = !busy,
                selected = library.cloud,
                trailing = { RadioButton(selected = library.cloud, onClick = null) }
            )
            Text("本地模型", style = MaterialTheme.typography.titleSmall)
            Text("在设备上生成文字，无需 API Key，不支持图片。加载失败时不会自动切换到云端。")
            Text(
                "${memory}建议先试 1–3B 的 Q4 量化对话模型。运行内存需大于文件大小，并为系统和 4096 词元上下文留出余量。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!library.cloud && library.active == null) {
                Text("当前本地模型不可用，请导入并选择其他模型。", color = MaterialTheme.colorScheme.error)
            }
            if (task is LibraryTask.Copying) {
                ImportProgress(task, onCancel)
            } else {
                V9PMActionButton(label = "导入 GGUF", onClick = onImport, icon = Icons.Default.FileOpen, enabled = !busy)
                Text(
                    "选择可信来源的单文件模型。导入会在应用内保存副本，不会更改对话模式。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (task is LibraryTask.Notice) {
                Text(
                    task.message,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (task.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
            } else if (task is LibraryTask.Saving) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            library.models.forEach { model ->
                key(model.id) {
                    val active = model.id == library.activeId
                    val size = remember(context, model.sizeBytes) { Formatter.formatShortFileSize(context, model.sizeBytes) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        V9PMChoiceRow(
                            title = model.displayName,
                            subtitle = "$size · ${model.contextSize} 词元 · ${model.sha256.take(8)}",
                            modifier = Modifier.weight(1f),
                            onClick = { if (!active) onSelect(model.id) },
                            selected = active,
                            enabled = !busy,
                            trailing = { RadioButton(selected = active, onClick = null) }
                        )
                        if (!active) {
                            IconButton(onClick = { deleteId = model.id }, enabled = !busy) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "删除 ${model.displayName}")
                            }
                        }
                    }
                }
            }
            if (library.active != null) {
                Text("如需删除当前模型，请先切换到其他模型或云端。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (library == null || busy) return
    val removing = library.models.find { it.id == deleteId && it.id != library.activeId }
    if (removing != null || confirmCloud && !library.cloud) {
        val dismiss = { confirmCloud = false; deleteId = null }
        V9PMDialogSurface(onDismissRequest = dismiss) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (removing != null) "删除本地模型？" else "切换到云端？", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (removing != null) "将删除「${removing.displayName}」的应用内副本，保留原文件。"
                    else "后续对话内容和相关历史会发送到配置的云端服务。需要有效的 API Key。"
                )
                V9PMActionButton(
                    label = if (removing != null) "删除副本" else "切换到云端",
                    destructive = removing != null,
                    onClick = {
                        dismiss()
                        if (removing != null) onDelete(removing.id) else onSelect(null)
                    }
                )
                V9PMActionButton(label = "取消", onClick = dismiss)
            }
        }
    }
}

@Composable
private fun ImportProgress(task: LibraryTask.Copying, onCancel: () -> Unit) {
    val context = LocalContext.current
    val copied = Formatter.formatShortFileSize(context, task.bytes)
    if (task.total != null) {
        val fraction = task.bytes.toFloat() / task.total
        Text("正在导入 ${(fraction * 100).toInt()}% · $copied / ${Formatter.formatShortFileSize(context, task.total)}")
        LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
    } else {
        Text("正在导入 · $copied")
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    V9PMActionButton(label = "取消导入", onClick = onCancel)
}
