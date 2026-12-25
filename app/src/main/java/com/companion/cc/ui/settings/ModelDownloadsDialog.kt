package com.companion.cc.ui.settings

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.data.local.repository.ModelTransfer
import com.companion.cc.data.local.repository.TransferPhase
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.domain.model.modelCatalog
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface

@Composable
internal fun ModelDownloadsDialog(
    memory: LocalModelMemory,
    library: ModelLibrary,
    transfer: ModelTransfer?,
    onDownload: (CatalogModel, String) -> Unit,
    onStop: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onImport: () -> Unit
) {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val suggested = memory.suggestedModel()
    val pending = transfer?.takeUnless { it.phase == TransferPhase.COMPLETE }
    var chosen by rememberSaveable { mutableStateOf((pending?.model ?: suggested).sha256) }
    val model = pending?.model ?: modelCatalog.find { it.sha256 == chosen } ?: suggested
    var choosing by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable(model.sha256) { mutableStateOf(pending?.source ?: model.sources.keys.first()) }
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun open(url: String) {
        try {
            browser.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, "无法打开浏览器，请检查默认浏览器设置。", Toast.LENGTH_LONG).show()
        }
    }
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.background(colors.surface).padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (choosing) "选择模型" else "本地模型推荐", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                IconButton(onClick = { if (choosing) choosing = false else onDismiss() }) {
                    Icon(Icons.Default.Close, contentDescription = if (choosing) "返回推荐" else "关闭推荐")
                }
            }
            key(choosing, model.sha256) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (choosing) {
                        Text("均为单文件 Q4_K_M · 点击查看推荐理由和许可", style = small)
                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            modelCatalog.forEach { entry ->
                                val status = when {
                                    library.models.any { it.sha256 == entry.sha256 } -> " · 已导入"
                                    memory.warning(entry.bytes, 1024) != null -> " · 内存紧张"
                                    entry == suggested && memory.budgetBytes != null -> " · 本机推荐"
                                    else -> ""
                                }
                                SettingsSelectionRow(entry.name, "${entry.use} · ${size(entry.bytes)}$status", entry == model,
                                    onClick = { chosen = entry.sha256; choosing = false })
                            }
                        }
                    } else {
                        Text(model.name, style = MaterialTheme.typography.titleMedium, color = colors.primary)
                        if (pending == null) TextButton(onClick = { choosing = true }) { Text("更换模型") }
                        Text("${model.use} · ${size(model.bytes)} · Q4_K_M", style = MaterialTheme.typography.titleSmall)
                        Text(model.reason, style = MaterialTheme.typography.bodyMedium)
                        val length = memory.initialContext(model.bytes)
                        val warning = memory.warning(model.bytes, length)
                        Text("建议 $length 词元 · 预计需 ${size(memory.requiredBudget(model.bytes, length))} 推理内存", style = small)
                        Text(warning ?: if (memory.budgetBytes == null) "无法估算本机可用内存。" else "在当前内存预算内，实际占用因模型而异。",
                            style = small, color = if (warning == null) colors.onSurfaceVariant else colors.error)
                        Text("来源：${model.repo}\n许可：${model.license}", style = small)
                        Text(model.fileName, style = small, color = colors.onSurfaceVariant)
                        TextButton(onClick = { open(model.page) }) { Text("查看模型卡与许可") }
                        val installed = library.models.any { it.sha256 == model.sha256 }
                        if (pending != null) TransferStatus(pending, onStop, onResume = null)
                        if (transfer?.phase == TransferPhase.COMPLETE && transfer.model == model && installed) {
                            Text(transfer.message.orEmpty(), style = small, color = colors.primary)
                        }
                        if (installed && pending == null) {
                            Text("已在模型库中，返回后点选即可启用。", color = colors.primary)
                            V9PMActionButton("返回模型库", onClick = onDismiss)
                        } else if (pending?.busy != true) {
                            Text("选择下载源 · 文件 ${size(model.bytes)}。浏览器下载会跳转到所选站点。", style = small)
                            Column(Modifier.selectableGroup()) {
                                model.sources.forEach { (name, url) ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(Modifier.fillMaxWidth().selectable(source == name, role = Role.RadioButton, onClick = { source = name })
                                            .padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(source == name, onClick = null)
                                            Text(name, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(modifier = Modifier.weight(1f), onClick = { open(url) }) {
                                                Icon(Icons.Default.OpenInNew, contentDescription = "浏览器打开${name}下载")
                                                Text("同意浏览器下载 · ${size(model.bytes)}")
                                            }
                                            IconButton(onClick = {
                                                clipboard.setText(AnnotatedString(url))
                                                Toast.makeText(context, "已复制 $name 下载地址", Toast.LENGTH_SHORT).show()
                                            }) { Icon(Icons.Default.ContentCopy, contentDescription = "复制 $name 下载地址") }
                                        }
                                    }
                                }
                            }
                            Text("建议使用 Wi-Fi。完成后自动校验并导入，不自动切换模型。", style = small)
                            val action = when (pending?.phase) {
                                TransferPhase.PAUSED -> "继续下载"
                                TransferPhase.FAILED -> "重试下载"
                                else -> "应用内下载"
                            }
                            V9PMActionButton("同意$action · ${size(model.bytes)}", onClick = { onDownload(model, source) })
                            TextButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("导入下载的 GGUF") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TransferStatus(transfer: ModelTransfer, onStop: (Boolean) -> Unit, onResume: (() -> Unit)?) {
    val context = LocalContext.current
    val phase = transfer.phase
    val fraction = transfer.bytes.toFloat() / transfer.model.bytes
    val state = when (phase) {
        TransferPhase.DOWNLOADING -> "下载中"
        TransferPhase.STOPPING -> "正在停止"
        TransferPhase.PAUSED -> "已暂停"
        TransferPhase.FAILED -> "下载未完成"
        TransferPhase.VERIFYING -> "校验 SHA-256 并导入中"
        TransferPhase.COMPLETE -> "已导入"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        transfer.message?.let { Text(it, color = if (phase == TransferPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        if (phase != TransferPhase.COMPLETE) {
            Text("${transfer.model.name} · $state", style = MaterialTheme.typography.titleSmall)
            if (phase == TransferPhase.VERIFYING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
                Text("${transfer.source} · ${(fraction * 100).toInt()}% · ${Formatter.formatShortFileSize(context, transfer.bytes)} / ${Formatter.formatShortFileSize(context, transfer.model.bytes)}",
                    style = MaterialTheme.typography.bodySmall)
                if (phase != TransferPhase.STOPPING) {
                    Column {
                        if (phase == TransferPhase.DOWNLOADING) TextButton(onClick = { onStop(false) }) { Text("暂停") }
                        else if (onResume != null) TextButton(onClick = onResume) { Text("继续或换源") }
                        TextButton(onClick = { onStop(true) }) { Text("取消并清除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
