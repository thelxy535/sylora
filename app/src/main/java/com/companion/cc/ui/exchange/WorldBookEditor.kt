package com.companion.cc.ui.exchange

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.exchange.ExchangeFailure
import com.companion.cc.domain.exchange.validateBook
import com.companion.cc.domain.model.CharacterBookEntry

@Composable
internal fun WorldBookEditor(entries: List<CharacterBookEntry>, enabled: Boolean, save: (List<CharacterBookEntry>) -> Unit) {
    var index by remember(entries) { mutableStateOf<Int?>(null) }
    var deleting by remember(entries) { mutableStateOf<Int?>(null) }
    val selected = index
    if (selected != null) {
        val entry = entries.getOrNull(selected) ?: CharacterBookEntry(emptyList(), "", insertionOrder = entries.size)
        EntryForm(entry, enabled, { index = null }) { updated ->
            if (updated == entry) index = null
            else save(entries.toMutableList().apply { if (selected == size) add(updated) else set(selected, updated) })
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("${entries.size}/100 条 · 优先级高的词条先加入。只把可信内容写入世界书。",
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { index = entries.size }, enabled = enabled && entries.size < 100,
                modifier = Modifier.fillMaxWidth()) { Text("新增词条") }
        }
        itemsIndexed(entries) { i, entry ->
            Divider()
            Text(if (entry.constant) "常驻" else entry.keys.joinToString("、"),
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
            Text(entry.content, maxLines = 4, style = MaterialTheme.typography.bodyMedium)
            Text("优先级 ${entry.priority} · ${if (entry.enabled) "已启用" else "已停用"}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                TextButton(onClick = { index = i }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("编辑") }
                TextButton(onClick = { save(entries.toMutableList().apply { set(i, entry.copy(enabled = !entry.enabled)) }) },
                    enabled = enabled, modifier = Modifier.weight(1f)) { Text(if (entry.enabled) "停用" else "启用") }
                TextButton(onClick = { deleting = i }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    deleting?.let { i ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除这条词条？") },
            text = { Text(entries[i].content, Modifier.verticalScroll(rememberScrollState())) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
            confirmButton = { TextButton(onClick = {
                deleting = null
                save(entries.toMutableList().apply { removeAt(i) })
            }) { Text("确认删除", color = MaterialTheme.colorScheme.error) } })
    }
}

@Composable
private fun EntryForm(entry: CharacterBookEntry, enabled: Boolean, cancel: () -> Unit, submit: (CharacterBookEntry) -> Unit) {
    var keys by remember { mutableStateOf(entry.keys.joinToString("、")) }
    var text by remember { mutableStateOf(entry.content) }
    var priority by remember { mutableStateOf(entry.priority.toString()) }
    var constant by remember { mutableStateOf(entry.constant) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(constant, enabled = enabled, role = Role.Checkbox) { constant = it },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = constant, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            Text("常驻，不需要关键词")
        }
        OutlinedTextField(value = keys, onValueChange = { keys = it }, label = { Text("关键词，用顿号分隔") },
            modifier = Modifier.fillMaxWidth(), enabled = enabled && !constant)
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("正文（最多 1000 字）") },
            modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8, enabled = enabled)
        OutlinedTextField(value = priority, onValueChange = { priority = it }, label = { Text("优先级（整数）") },
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            val order = priority.trim().toIntOrNull()
            if (order == null) error = "优先级请输入整数"
            else {
                val updated = entry.copy(keys = keys.split('、', '，', ',', '\n').map(String::trim).filter(String::isNotEmpty).distinct(),
                    content = text.trim(), constant = constant, priority = order)
                try {
                    validateBook(listOf(updated))
                    submit(updated)
                } catch (invalid: ExchangeFailure) {
                    error = invalid.message
                }
            }
        }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("保存词条") }
        TextButton(onClick = cancel, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("取消编辑") }
    }
}
