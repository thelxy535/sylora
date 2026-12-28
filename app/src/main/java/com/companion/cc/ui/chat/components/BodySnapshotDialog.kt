package com.companion.cc.ui.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.character.BodyMetric
import com.companion.cc.domain.character.BodySnapshot
import com.companion.cc.domain.character.EndocrineMode
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.theme.GlassAlertDialog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

private data class BodyPanelState(val snapshot: BodySnapshot?, val loading: Boolean = false)

internal data class EndocrinePanelState(
    val mode: EndocrineMode,
    val metrics: List<BodyMetric>,
    val hasRecoveryRecord: Boolean = false
)

@Composable
internal fun BodySnapshotDialog(
    name: String,
    snapshots: Flow<BodySnapshot?>,
    privatePanel: Flow<EndocrinePanelState>,
    onMode: (EndocrineMode) -> Unit,
    onRecoveryRecord: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val state by remember(snapshots) {
        snapshots.map { BodyPanelState(it) }
            .onStart { emit(BodyPanelState(null, loading = true)) }
            .catch { emit(BodyPanelState(null)) }
    }.collectAsStateWithLifecycle(
        initialValue = BodyPanelState(null, loading = true),
        minActiveState = Lifecycle.State.RESUMED
    )
    val snapshot = state.snapshot
    val groups = remember(snapshot) { snapshot?.metrics.orEmpty().groupBy { it.group } }
    val listState = rememberLazyListState()
    var expanded by remember(privatePanel) { mutableStateOf(false) }
    val panel = if (expanded) {
        remember(privatePanel) {
            privatePanel.map { Result.success(it) }.catch { emit(Result.failure(it)) }
        }.collectAsStateWithLifecycle(initialValue = null, minActiveState = Lifecycle.State.RESUMED).value
    } else null
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    V9PMDialogSurface(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 480.dp)) {
        Column(Modifier.heightIn(max = 640.dp).padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("生理状态", Modifier.semantics { heading() }, style = type.titleLarge, color = colors.onSurface)
                    Text("角色模拟 · $name", style = type.labelLarge, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                V9PMIconButton(Icons.Default.Close, "关闭生理状态", onDismiss)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                contentPadding = PaddingValues(top = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (snapshot == null) {
                    item {
                        Text(if (state.loading) "正在读取生理状态…" else "暂时没有可用的生理状态",
                            style = type.bodyMedium, color = colors.onSurfaceVariant)
                    }
                } else {
                    item {
                        Column(Modifier.fillMaxWidth().background(colors.primaryContainer, MaterialTheme.shapes.medium)
                            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("当前决策", style = type.labelLarge, color = colors.onPrimaryContainer)
                            Text(snapshot.decision.ifBlank { "未知" }, style = type.bodyMedium, color = colors.onPrimaryContainer)
                        }
                    }
                    item {
                        Text("0–100 表示模拟强弱，不是化验浓度。角色完成动作后会更新；停留在此页时，作息和恢复进度每分钟刷新。",
                            style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (groups.isEmpty()) {
                        item { Text("暂无生理指标", style = type.bodyMedium, color = colors.onSurfaceVariant) }
                    }
                    groups.forEach { (group, metrics) ->
                        item {
                            Text(group, Modifier.padding(top = 8.dp).semantics { heading() },
                                style = type.titleMedium, color = colors.primary)
                        }
                        items(metrics) { BodyMetricRow(it) }
                    }
                }
                if (expanded) {
                    item(key = "endocrine") { EndocrineSection(panel, onMode, onRecoveryRecord) }
                }
            }
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            ) {
                Text(if (expanded) "收起私密生殖内分泌" else "展开私密生殖内分泌")
            }
            // Let the list lay out the new last item. Do not jump back on metric refreshes.
            if (expanded) LaunchedEffect(panel != null) {
                withFrameNanos { }
                listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
            }
        }
    }
}

@Composable
private fun EndocrineSection(
    panel: Result<EndocrinePanelState>?,
    onMode: (EndocrineMode) -> Unit,
    onRecoveryRecord: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("生殖内分泌 · 私密", Modifier.semantics { heading() }, style = type.titleMedium, color = colors.primary)
        val state = panel?.getOrNull()
        // Compose compiler 1.5.4 emits an extra endReplaceableGroup for return@Column here.
        if (state == null) {
            Text(if (panel == null) "正在读取私密设置…" else "读取失败，请收起后重新展开。",
                style = type.bodyMedium, color = colors.onSurfaceVariant)
        } else {
            Text("模式、起始日期和恢复记录仅保存在本机，只用于当前账号下的这个角色。收起会保留这些数据，选择「关闭」会一并清除。",
                style = type.bodyMedium, color = colors.onSurface)
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                EndocrineMode.entries.forEach { mode ->
                    val selected = mode == state.mode
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) {
                        if (!selected) onMode(mode)
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(selected = selected, onClick = null)
                        Text(when (mode) {
                            EndocrineMode.OFF -> "关闭"
                            EndocrineMode.CYCLIC -> "周期模式（雌二醇、孕酮、LH、FSH）"
                            EndocrineMode.DIURNAL -> "昼夜节律模式（睾酮）"
                        }, style = type.bodyLarge, color = colors.onSurface)
                    }
                }
            }
            Text("0–100 仅表示角色模拟强度，不用于医学诊断，也不能据此推断意愿或生育状态。",
                style = type.bodySmall, color = colors.onSurfaceVariant)
            if (state.mode != EndocrineMode.OFF) {
                RecoveryActions(state, onRecoveryRecord)
                if (state.metrics.isEmpty()) Text("暂无模拟指标", style = type.bodyMedium, color = colors.onSurfaceVariant)
                state.metrics.forEach { BodyMetricRow(it) }
            }
        }
    }
}

@Composable
private fun RecoveryActions(state: EndocrinePanelState, onRecoveryRecord: (Boolean) -> Unit) {
    var pendingRecord by remember(state.mode, state.hasRecoveryRecord) { mutableStateOf<Boolean?>(null) }
    val colors = MaterialTheme.colorScheme
    val button = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Column(Modifier.fillMaxWidth()) {
        Text("高潮后恢复", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        Text("手动记录后，恢复指标在一个模拟窗口（60 分钟）内逐渐回落，随后不再显示。只保留最近一次起点，可随时清除。",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        TextButton(onClick = { pendingRecord = true }, modifier = button) {
            Text(if (state.hasRecoveryRecord) "将恢复起点更新为此刻" else "手动记录此刻为恢复起点")
        }
        if (state.hasRecoveryRecord) {
            TextButton(onClick = { pendingRecord = false }, modifier = button) {
                Text("清除这条记录", color = colors.error)
            }
        }
    }
    pendingRecord?.let { record ->
        GlassAlertDialog(
            onDismissRequest = { pendingRecord = null },
            title = { Text(if (record) "从此刻模拟高潮后恢复？" else "清除这条恢复记录？") },
            text = {
                Text(when {
                    !record -> "只清除这个角色的恢复记录，保留当前模式和起始日期。"
                    state.hasRecoveryRecord -> "当前时间会替换这个角色上次记录的恢复起点。不会读取聊天记录。"
                    else -> "只记录当前时间，作为这个角色的恢复起点。不会读取聊天记录。"
                })
            },
            confirmButton = {
                TextButton(onClick = { pendingRecord = null; onRecoveryRecord(record) }) {
                    if (record) Text("确认记录") else Text("确认清除", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingRecord = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun BodyMetricRow(metric: BodyMetric) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val level = metric.level
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(metric.label, Modifier.weight(1f), style = type.titleSmall, color = colors.onSurface)
            Text(if (level == null) "未知" else "$level / 100", style = type.labelLarge, color = colors.onSurfaceVariant)
        }
        if (level != null) {
            LinearProgressIndicator(progress = level / 100f,
                modifier = Modifier.fillMaxWidth().clip(CircleShape).clearAndSetSemantics {})
        }
        Text("原因：${metric.cause.ifBlank { "未知" }}", style = type.bodyMedium, color = colors.onSurfaceVariant)
    }
}
