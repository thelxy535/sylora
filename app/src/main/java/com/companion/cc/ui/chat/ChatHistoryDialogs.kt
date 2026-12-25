package com.companion.cc.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.ui.components.V9PMDialogSurface
import kotlinx.coroutines.CancellationException

@Composable
internal fun ComposerStatus(
    reply: Message?, failed: FailedDraft?, loading: Boolean, canAppend: Boolean,
    onCancelReply: () -> Unit, onStop: () -> Unit, onRetry: () -> Unit, onDiscard: () -> Unit
) {
    if (reply == null && failed == null && !loading) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val label = when {
            failed != null -> {
                val action = if (failed.isRevision) "原对话已保留" else "尚未收到回复"
                "$action · ${if (failed.image != null) "图片 " else ""}${failed.text}"
            }
            reply != null -> "引用 · ${reply.content.ifBlank { "图片" }}"
            canAppend -> "可以继续补充"
            else -> "正在处理回复"
        }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (failed != null) {
            TextButton(onClick = onRetry) { Text("重试") }
            TextButton(onClick = onDiscard) { Text("放弃") }
        } else {
            if (reply != null) IconButton(onClick = onCancelReply) { Icon(Icons.Default.Close, "取消引用") }
            if (loading) TextButton(onClick = onStop) { Text("停止") }
        }
    }
}

@Composable
internal fun EditMessageDialog(row: Message, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember(row.id) { mutableStateOf(row.content) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("编辑并重新发送") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("收到新回复后，原消息和后续对话会保留在另一个分支中。")
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("消息内容") }, maxLines = 6)
        }
    }, confirmButton = {
        TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank() && text != row.content) { Text("重新发送") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun HistoryRow(row: Message, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val author = if (row.role == MessageRole.USER) "我" else "对方"
        Text("$author · ${formatTime(row.timestamp)}", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(row.content.ifBlank { "图片" }, maxLines = 3, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun BranchDialog(row: Message, viewModel: ChatViewModel, onDismiss: () -> Unit, onSelect: (Message) -> Unit) {
    var alternatives by remember(row) { mutableStateOf<List<Message>?>(null) }
    var error by remember(row) { mutableStateOf(false) }
    LaunchedEffect(row) {
        try {
            alternatives = viewModel.alternatives(row)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("切换分支") }, text = {
        val rows = alternatives
        when {
            error -> Text("暂时无法读取分支")
            rows == null -> Text("正在读取分支…")
            rows.isEmpty() -> Text("还没有其他分支。编辑消息或重新生成回复后，可在这里切换。")
            else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                item { Text("选择后会恢复该分支的后续对话。当前分支不会丢失。") }
                items(rows, key = { it.id }) { alternate -> HistoryRow(alternate) { onSelect(alternate) } }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
internal fun HistorySearchDialog(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val rows by viewModel.searchResults.collectAsStateWithLifecycle()
    val loading by viewModel.isSearching.collectAsStateWithLifecycle()
    val more by viewModel.hasMoreResults.collectAsStateWithLifecycle()
    V9PMDialogSurface(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 480.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("搜索聊天记录", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭搜索") }
            }
            OutlinedTextField(value = query, onValueChange = { viewModel.searchMessages(it) },
                singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("当前对话中的关键词") })
            if (loading) Text("正在查找…", style = MaterialTheme.typography.bodySmall)
            else if (query.isNotBlank() && rows.isEmpty()) Text("没有找到相关消息")
            key(query) {
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 440.dp)) {
                    items(rows, key = { it.id }) { row ->
                        HistoryRow(row) {
                            onDismiss()
                            viewModel.locate(row.id)
                        }
                    }
                    if (more && !loading) item {
                        TextButton(onClick = { viewModel.searchMessages(query, more = true) },
                            modifier = Modifier.fillMaxWidth()) { Text("查看更多") }
                    }
                }
            }
        }
    }
}
