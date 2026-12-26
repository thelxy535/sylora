package com.companion.cc.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.data.local.repository.ModelTransfer
import com.companion.cc.data.local.repository.TransferPhase
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.localContextSizes
import com.companion.cc.domain.model.localReplyLimit
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMChoiceRow
import com.companion.cc.ui.components.V9PMDialogSurface

@Composable
internal fun ModelLibrarySection(
    library: ModelLibrary?,
    task: LibraryTask?,
    transfer: ModelTransfer?,
    onDownload: (CatalogModel, String) -> Unit,
    onStopDownload: (Boolean) -> Unit,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onSelect: (String?) -> Unit,
    onDelete: (String) -> Unit,
    onContextSizeChange: (String, Int) -> Unit,
    setup: SetupAction? = null,
    onSetupHandled: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val busy = task is LibraryTask.Copying || task is LibraryTask.Saving
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmCloud by rememberSaveable { mutableStateOf(false) }
    var confirmModelId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDownloads by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val memory = remember(context, busy, editingId, refresh, showDownloads) { LocalModelMemory.read(context) }
    LaunchedEffect(setup, library, busy) {
        if (setup == null || library == null || busy) return@LaunchedEffect
        onSetupHandled?.invoke()
        if (!memory.is64Bit) return@LaunchedEffect
        when (setup) {
            SetupAction.DOWNLOAD -> showDownloads = true
            SetupAction.IMPORT -> if (transfer?.busy == true) showDownloads = true else onImport()
            SetupAction.CLOUD -> Unit // handled by the API section
        }
    }
    if (library == null) {
        UtilitySection(title = "对话模型", icon = Icons.Default.Memory) {
            Text((task as? LibraryTask.Notice)?.message ?: "正在读取模型库…")
        }
        return
    }
    UtilitySection(title = "对话模型", icon = Icons.Default.Memory) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            V9PMChoiceRow(
                title = "云端服务",
                subtitle = "需配置 API Key，对话会发送至所选服务。",
                onClick = { if (!library.cloud) confirmCloud = true },
                enabled = !busy,
                selected = library.cloud,
                trailing = { RadioButton(selected = library.cloud, onClick = null) }
            )
            Text("本地模型", style = MaterialTheme.typography.titleSmall)
            Text("仅在设备上生成文字，无需 API Key。加载失败时不会自动切换到云端。")
            MemorySummary(memory) { refresh++ }
            if (!library.cloud && library.active == null) {
                Text("当前本地模型不可用，请导入并选择其他模型。", color = MaterialTheme.colorScheme.error)
            }
            if (task is LibraryTask.Copying) {
                ImportProgress(task, onCancel)
            } else {
                V9PMActionButton(label = "导入 GGUF", onClick = onImport, icon = Icons.Default.FileOpen,
                    enabled = !busy && memory.is64Bit && transfer?.busy != true)
                if (memory.is64Bit) {
                    V9PMActionButton(
                        label = "推荐与下载",
                        onClick = { showDownloads = true },
                        icon = Icons.Default.Download,
                        enabled = !busy
                    )
                }
                Text(
                    "请选择可信的单文件对话模型，不支持分片。导入只保存副本，不改变对话模式。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (transfer != null && !showDownloads) {
                if (transfer.phase != TransferPhase.COMPLETE || library.models.any { it.sha256 == transfer.model.sha256 }) {
                    TransferStatus(transfer, onStopDownload, onResume = { showDownloads = true })
                }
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
                    val warning = memory.warning(model.sizeBytes, model.contextSize)
                    val enable = {
                        if (!active) {
                            if (warning == null) onSelect(model.id) else confirmModelId = model.id
                        }
                    }
                    Column {
                        V9PMChoiceRow(
                            title = model.displayName,
                            subtitle = "$size · SHA-256 ${model.sha256.take(8)}…",
                            onClick = enable,
                            selected = active,
                            enabled = !busy && memory.is64Bit,
                            trailing = { RadioButton(selected = active, onClick = null) }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { editingId = model.id },
                                enabled = !busy && memory.is64Bit,
                                modifier = Modifier.weight(1f).semantics { contentDescription = "调整 ${model.displayName} 的上下文" }
                            ) {
                                Text("上下文 · ${model.contextSize} 词元", Modifier.weight(1f, fill = false))
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                            }
                            if (!active) {
                                IconButton(onClick = { deleteId = model.id }, enabled = !busy) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除 ${model.displayName}")
                                }
                            }
                        }
                        if (!active) {
                            V9PMActionButton("启用本地模型", onClick = enable, enabled = !busy && memory.is64Bit,
                                modifier = Modifier.semantics { contentDescription = "启用 ${model.displayName}" })
                        }
                        warning?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (library.active != null) {
                Text("如需删除当前模型，请先切换到其他模型或云端。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (busy) return
    if (showDownloads && memory.is64Bit) {
        ModelDownloadsDialog(
            memory = memory,
            library = library,
            transfer = transfer,
            onDownload = onDownload,
            onStop = onStopDownload,
            onDismiss = { showDownloads = false },
            onImport = {
                showDownloads = false
                onImport()
            },
            onSelect = { id ->
                showDownloads = false
                onSelect(id)
            }
        )
        return
    }
    val confirming = library.models.find { it.id == confirmModelId && it.id != library.activeId }
    if (confirming != null && memory.is64Bit) {
        val dismiss = { confirmModelId = null }
        V9PMDialogSurface(onDismissRequest = dismiss) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("确认启用本地模型？", style = MaterialTheme.typography.titleLarge)
                ModelActivationConfirmation(confirming.displayName, memory.warning(confirming.sizeBytes, confirming.contextSize),
                    onConfirm = { dismiss(); onSelect(confirming.id) }, onBack = dismiss)
            }
        }
        return
    }
    val editing = library.models.find { it.id == editingId }
    if (editing != null && memory.is64Bit) {
        ContextSizeDialog(editing, memory, onDismiss = { editingId = null }) { size ->
            editingId = null
            if (size != editing.contextSize) onContextSizeChange(editing.id, size)
        }
        return
    }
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
private fun MemorySummary(memory: LocalModelMemory, onRefresh: () -> Unit) {
    val context = LocalContext.current
    Column {
        if (memory.is64Bit) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val summary = remember(context, memory) {
                    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
                    memory.budgetBytes?.let {
                        "可用 ${size(memory.availableBytes)} / 总内存 ${size(memory.totalBytes)}\n推理预算约 ${size(it)}（已预留系统空间）"
                    } ?: "未读取到设备内存"
                }
                Text(summary, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "刷新可用内存") }
            }
        }
        Text(
            memory.recommendation(),
            style = MaterialTheme.typography.bodySmall,
            color = if (!memory.is64Bit || memory.budgetBytes == 0L) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ContextSizeDialog(model: LocalModel, memory: LocalModelMemory, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    val context = LocalContext.current
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("上下文长度", style = MaterialTheme.typography.titleLarge)
            Text(model.displayName, style = MaterialTheme.typography.titleSmall)
            Text("角色设定、对话和回复共用上下文，实际长度受模型训练上限限制。越长越占内存。选择后下次请求生效。")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                localContextSizes.forEach { size ->
                    val budget = memory.fileBudget(size)
                    val reply = "回复至多 ${localReplyLimit(size)} 词元"
                    val detail = when {
                        budget == null -> reply
                        model.sizeBytes > budget -> "$reply · 预计超出内存预算"
                        else -> "$reply · 建议文件不超过 ${Formatter.formatShortFileSize(context, budget)}"
                    }
                    SettingsSelectionRow(
                        title = "$size 词元",
                        description = detail,
                        selected = model.contextSize == size,
                        onClick = { onChoose(size) }
                    )
                }
            }
            V9PMActionButton(label = "取消", onClick = onDismiss)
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
