package com.companion.cc.ui.exchange

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.exchange.ExchangeRepository
import com.companion.cc.data.exchange.PreparedExchange
import com.companion.cc.data.theme.PortraitImportException
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.exchange.ExchangeFailure
import com.companion.cc.domain.exchange.ExchangeKind
import com.companion.cc.domain.exchange.ExchangeScope
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
internal class ExchangeViewModel @Inject constructor(
    users: CurrentUserProvider,
    catalog: CharacterCatalog,
    val repository: ExchangeRepository
) : ViewModel() {
    val account = users.userId.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
    val characters = catalog.observeCharacters().stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
}

/** Embed in settings without an id, or in character details with a fixed target. */
@Composable
fun ContentExchangeEntry(characterId: String? = null, modifier: Modifier = Modifier) {
    var open by rememberSaveable(characterId) { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(Icons.Outlined.Share, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (characterId == null) "内容分享与导入" else "分享与世界书")
    }
    if (!open) return
    val vm: ExchangeViewModel = hiltViewModel()
    val user by vm.account.collectAsStateWithLifecycle()
    val catalog by vm.characters.collectAsStateWithLifecycle()
    val account = user
    val characters = catalog
    if (account == null || characters == null) {
        AlertDialog(onDismissRequest = { open = false }, text = { Text("正在读取本机角色…") },
            confirmButton = { TextButton(onClick = { open = false }) { Text("取消") } })
        return
    }
    key(account, characterId) {
        val available = characters.filter { it !is ChatCharacter.Custom || it.userId == account }
        var selected by rememberSaveable { mutableStateOf(characterId ?: available.firstOrNull()?.id) }
        val target = available.firstOrNull { it.id == selected }
        var kind by rememberSaveable { mutableStateOf(if (characterId == null) ExchangeKind.CARD else ExchangeKind.BOOK) }
        key(target?.id, kind) {
            ExchangeDialog(vm.repository, ExchangeScope(account, target?.id), target, kind,
                available.takeIf { characterId == null }, { selected = it }, { kind = it }, { open = false })
        }
    }
}

@Composable
private fun ExchangeDialog(
    repository: ExchangeRepository,
    owner: ExchangeScope,
    target: ChatCharacter?,
    kind: ExchangeKind,
    choices: List<ChatCharacter>?,
    select: (String) -> Unit,
    chooseKind: (ExchangeKind) -> Unit,
    close: () -> Unit
) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<PreparedExchange?>(null) }
    var editing by remember { mutableStateOf<List<CharacterBookEntry>?>(null) }
    // Picker results are valid only for this account, character, kind and preview instance.
    var requestingImport by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<PreparedExchange?>(null) }
    val item = preview
    DisposableEffect(item) { onDispose { item?.discard() } }

    fun runOperation(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        coroutine.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = when (error) {
                    is ExchangeFailure, is PortraitImportException -> error.message
                    is android.content.ActivityNotFoundException -> "没有可用的系统文件或分享应用"
                    is java.io.IOException, is SecurityException -> "文件不可用，请检查文件完整性、权限与剩余空间"
                    else -> "无法处理此内容，请检查文件格式、版本与目标角色"
                }
            } finally {
                busy = false
            }
        }
    }
    fun prepare(source: Uri?) = runOperation {
        preview = withContext(Dispatchers.IO) { repository.prepare(owner, kind, source) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (requestingImport && uri != null) prepare(uri)
        requestingImport = false
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(kind.mime)) { uri ->
        val current = saving
        saving = null
        if (uri != null && current != null && current === preview) runOperation {
            withContext(Dispatchers.IO) { repository.save(current, uri) }
            preview = null
            status = "已保存${kind.title}文件"
        }
    }
    fun back() {
        if (busy) return
        status = null
        if (preview != null) preview = null else if (editing != null) editing = null else close()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 520.dp).fillMaxWidth().imePadding(),
            shape = MaterialTheme.shapes.extraLarge, tonalElevation = 4.dp) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                val title = when {
                    item != null -> if (item.applyImport == null) "导出预览" else "导入预览"
                    editing != null -> "管理世界书"
                    else -> "内容分享"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = ::back, enabled = !busy) { Text(if (item == null && editing == null) "关闭" else "返回") }
                }
                if (busy || status != null) Text(if (busy) "正在处理…" else status.orEmpty(),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                val entries = editing
                if (entries != null) {
                    WorldBookEditor(entries, !busy) { updated ->
                        runOperation {
                            repository.books.save(owner, entries, updated)
                            editing = updated
                            status = "已保存 ${updated.size} 条词条"
                        }
                    }
                } else if (item != null) {
                    val importing = item.applyImport != null
                    val label = if (kind == ExchangeKind.THEME || (kind == ExchangeKind.CARD && importing)) kind.title
                        else "${kind.title} · ${target?.name}"
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Text(if (importing) "请核对来源和内容。角色设定、世界书会影响模型回复。" else
                            "仅分享有权公开的内容。请检查正文，移除个人信息与密钥。", style = MaterialTheme.typography.bodySmall)
                        Text(item.details, style = MaterialTheme.typography.bodyMedium)
                    }
                    item.conflict?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium) }
                    if (importing) {
                        Button(onClick = {
                            runOperation {
                                withContext(Dispatchers.IO) { repository.commit(item) }
                                preview = null
                                status = "已导入${kind.title}"
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(when {
                                kind == ExchangeKind.CARD -> "确认新建角色"
                                item.conflict != null -> "确认替换"
                                else -> "确认导入"
                            })
                        }
                    } else {
                        Button(onClick = { runOperation { saving = item; destination.launch(kind.fileName) } },
                            enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("保存到文件") }
                        OutlinedButton(onClick = {
                            runOperation {
                                val intent = withContext(Dispatchers.IO) { repository.shareIntent(item) }
                                context.startActivity(intent)
                                item.shared = true
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("系统分享") }
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Selector("内容类型：${kind.title}", ExchangeKind.entries, { it.title }, !busy, chooseKind)
                        if (kind != ExchangeKind.THEME) {
                            val name = target?.name ?: "未选择角色"
                            if (choices != null && choices.isNotEmpty()) {
                                Selector("目标角色：$name", choices, { it.name }, !busy) { select(it.id) }
                            } else Text("当前角色：$name", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(when (kind) {
                            ExchangeKind.CARD -> "导入弦曜或 V2/V3 JSON，始终新建角色。仅自建角色可导出，不含私聊和记忆。"
                            ExchangeKind.BOOK -> "为该角色保存背景知识。关键词命中或设为常驻时加入回复上下文。"
                            ExchangeKind.PORTRAITS -> "弦曜立绘 ZIP，含日常和表情图片。每张最多 12 MiB。"
                            ExchangeKind.AVATAR -> "可信、获授权的 Live2D ZIP。仅含模型配置、动作、贴图与 moc3。"
                            ExchangeKind.THEME -> "分享本机的主题、材质和强调色。保留个人背景图、字号与减弱动态设置。"
                        }, style = MaterialTheme.typography.bodyMedium)
                        Text(if (kind.archive) "ZIP · 最多 64 MiB" else "JSON · 最多 2 MiB",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (kind == ExchangeKind.BOOK && target != null) Button(onClick = {
                            runOperation { editing = repository.books.load(owner) }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("管理词条") }
                        val canExport = kind == ExchangeKind.THEME || (target != null && (kind != ExchangeKind.CARD || target is ChatCharacter.Custom))
                        OutlinedButton(onClick = {
                            runOperation {
                                requestingImport = true
                                picker.launch(if (kind.archive) arrayOf(kind.mime, "application/x-zip-compressed", "application/octet-stream")
                                    else arrayOf(kind.mime, "text/plain", "application/octet-stream"))
                            }
                        }, enabled = !busy && (target != null || kind == ExchangeKind.CARD || kind == ExchangeKind.THEME),
                            modifier = Modifier.fillMaxWidth()) { Text("从文件导入") }
                        OutlinedButton(onClick = { prepare(null) }, enabled = !busy && canExport,
                            modifier = Modifier.fillMaxWidth()) { Text("导出或分享") }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> Selector(label: String, options: List<T>, title: (T) -> String, enabled: Boolean, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option -> DropdownMenuItem(text = { Text(title(option)) }, onClick = {
                expanded = false
                select(option)
            }) }
        }
    }
}
