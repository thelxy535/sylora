package com.companion.cc.ui.settings

import android.content.ActivityNotFoundException
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
    onImport: () -> Unit,
    onSelect: (String) -> Unit
) {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val suggested = memory.suggestedModel()
    val pending = transfer?.takeUnless { it.phase == TransferPhase.COMPLETE }
    // A restored partial may arrive after opening. Completion keeps that file in view until the user changes it.
    var chosen by rememberSaveable(transfer?.model?.sha256) { mutableStateOf((transfer?.model ?: suggested).sha256) }
    val model = pending?.model ?: modelCatalog.firstOrNull { it.sha256 == chosen } ?: suggested
    val installed = library.models.firstOrNull { it.sha256 == model.sha256 }
    val length = installed?.contextSize ?: memory.initialContext(model.bytes)
    val warning = memory.warning(installed?.sizeBytes ?: model.bytes, length)
    val busy = pending?.busy == true
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    var page by rememberSaveable(model.sha256, pending != null) { mutableStateOf(DownloadPage.Overview) }
    var source by rememberSaveable(model.sha256, transfer?.source) { mutableStateOf(transfer?.takeIf { it.model.sha256 == model.sha256 }?.source ?: model.sources.keys.first()) }
    var browserError by rememberSaveable(model.sha256, source) { mutableStateOf(false) }
    val url = model.sources.getValue(source)
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun open(target: String) {
        browserError = false
        try {
            browser.openUri(target)
        } catch (_: IllegalArgumentException) { // AndroidUriHandler wraps ActivityNotFoundException.
            browserError = true
        } catch (_: ActivityNotFoundException) {
            browserError = true
        }
        if (browserError) page = DownloadPage.Overview
    }
    val back = { if (page != DownloadPage.Overview) page = DownloadPage.Overview else onDismiss() }
    V9PMDialogSurface(onDismissRequest = back) {
        Column(Modifier.background(colors.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(page.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = back) {
                    Icon(Icons.Default.Close, contentDescription = if (page == DownloadPage.Overview) "关闭推荐" else "返回推荐")
                }
            }
            key(page, model.sha256) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (page) {
                        DownloadPage.Models -> Column(Modifier.selectableGroup()) {
                            modelCatalog.forEach { entry ->
                                val status = when {
                                    library.models.any { it.sha256 == entry.sha256 } -> " · 已导入"
                                    memory.warning(entry.bytes, 1024) != null -> " · 内存紧张"
                                    entry == suggested && memory.budgetBytes != null -> " · 本机推荐"
                                    else -> ""
                                }
                                SettingsSelectionRow(entry.name, "${entry.use} · ${size(entry.bytes)}$status", entry == model,
                                    onClick = { chosen = entry.sha256; page = DownloadPage.Overview })
                            }
                        }
                        DownloadPage.Sources -> Column(Modifier.selectableGroup()) {
                            model.sources.forEach { (name, address) ->
                                SettingsSelectionRow(name, android.net.Uri.parse(address).host.orEmpty(), source == name,
                                    onClick = { source = name; page = DownloadPage.Overview })
                            }
                        }
                        DownloadPage.Details -> {
                            Text(model.name, style = MaterialTheme.typography.titleMedium)
                            Text(model.reason)
                            Text("来源：${model.repo} · ${model.license}", style = small)
                            Text(model.fileName, style = small)
                            Text("建议 $length 词元 · 预计需 ${size(memory.requiredBudget(model.bytes, length))} 推理内存", style = small)
                            Text("应用内下载完成后校验并导入，不会切换当前模型。", style = small)
                            TextButton(onClick = { open(model.page) }) { Text("查看模型卡与许可") }
                        }
                        DownloadPage.Confirm -> if (installed != null && installed.id != library.activeId) {
                            ModelActivationConfirmation(installed.displayName, warning,
                                onConfirm = { page = DownloadPage.Overview; onSelect(installed.id) }, onBack = back)
                        }
                        DownloadPage.Overview -> {
                            Text("${model.name} · ${size(model.bytes)}", style = MaterialTheme.typography.titleMedium, color = colors.primary)
                            Text("来源：$source · 许可：${model.license}", style = small)
                            if (warning != null) Text(warning, style = small, color = colors.error)
                            when {
                                installed != null && installed.id == library.activeId -> Text("当前正在使用此模型", color = colors.primary)
                                installed != null -> V9PMActionButton("启用本地模型", onClick = {
                                    if (warning == null) onSelect(installed.id) else page = DownloadPage.Confirm
                                })
                                !busy -> V9PMActionButton(when (pending?.phase) {
                                    TransferPhase.PAUSED -> "继续下载"
                                    TransferPhase.FAILED -> "重试下载"
                                    else -> "应用内下载"
                                }, onClick = { onDownload(model, source) })
                            }
                            if (pending != null) TransferStatus(pending, onStop, onResume = null)
                            if (browserError) Text("无法打开浏览器。可复制链接手动下载，再导入 GGUF。", style = small, color = colors.error)
                            Row(Modifier.fillMaxWidth()) {
                                TextButton(onClick = { open(url) }, modifier = Modifier.weight(1f)) { Text("浏览器下载") }
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(url))
                                    Toast.makeText(context, "已复制 $source 下载链接", Toast.LENGTH_SHORT).show()
                                }, modifier = Modifier.weight(1f)) { Text("复制链接") }
                            }
                            V9PMActionButton("导入 GGUF", onClick = onImport, enabled = !busy)
                            Row(Modifier.fillMaxWidth()) {
                                TextButton(onClick = { page = DownloadPage.Sources }, enabled = !busy && model.sources.size > 1,
                                    modifier = Modifier.weight(1f)) { Text("更换来源") }
                                TextButton(onClick = { page = DownloadPage.Models }, enabled = pending == null,
                                    modifier = Modifier.weight(1f)) { Text("更换模型") }
                            }
                            TextButton(onClick = { page = DownloadPage.Details }) { Text("推荐理由与模型详情") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ModelActivationConfirmation(name: String, warning: String?, onConfirm: () -> Unit, onBack: () -> Unit) {
    Text(name, style = MaterialTheme.typography.titleMedium)
    warning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    V9PMActionButton("仍然启用", onClick = onConfirm)
    TextButton(onClick = onBack) { Text("暂不启用") }
}
private enum class DownloadPage(val title: String) {
    Overview("本地模型推荐"), Models("选择模型"), Sources("选择下载来源"), Details("模型详情"), Confirm("确认启用本地模型？")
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
