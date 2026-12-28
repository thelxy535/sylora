package com.companion.cc.ui.character

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.designsystem.pressResponse
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.character.CharacterExportFormat
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction
import com.companion.cc.ui.theme.tactileClickable

@Composable
fun CharacterListScreen(
    onNavigateBack: () -> Unit,
    onCreateCharacter: () -> Unit,
    onEditCharacter: (String) -> Unit,
    onDeleteCharacter: (String) -> Unit,
    onStartChat: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    viewModel: CharacterCustomizationViewModel = hiltViewModel()
) {
    val characters by viewModel.characters.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val avatarOverrides by viewModel.avatarOverrides.collectAsStateWithLifecycle()
    val pendingImported by viewModel.pendingImportedCharacter.collectAsStateWithLifecycle()
    val importError by viewModel.importError.collectAsStateWithLifecycle()
    val pendingCardExport by viewModel.pendingCardExport.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val export = pendingCardExport ?: return@rememberLauncherForActivityResult
        viewModel.clearPendingCardExport()
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(export.second.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入角色卡文件")
            }.onFailure { error -> viewModel.setImportError(error.message ?: "角色卡导出失败") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        viewModel.importCharacterCard { resolver.openInputStream(uri) }
    }
    val createCharacter = {
        viewModel.startNewCharacter()
        onCreateCharacter()
    }
    LaunchedEffect(pendingCardExport) {
        pendingCardExport?.let { exportLauncher.launch(it.first) }
    }
    val imported = pendingImported
    val error = importError
    if (imported != null) {
        CharacterDialog("导入角色卡", viewModel::clearPendingImport) {
            Text(imported.name, style = MaterialTheme.typography.titleMedium)
            Text(imported.description.ifBlank { "未提供角色描述" }, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text("备用问候 ${imported.alternateGreetings.size} 条 · 标签 ${imported.tags.size} 个",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            V9PMActionButton(label = "导入并新建", onClick = viewModel::confirmImportedCharacter)
            V9PMActionButton(label = "取消", onClick = viewModel::clearPendingImport)
        }
    } else if (error != null) {
        CharacterDialog("角色卡操作失败", viewModel::clearPendingImport) {
            Text(error, color = MaterialTheme.colorScheme.error)
            V9PMActionButton(label = "关闭", onClick = viewModel::clearPendingImport)
        }
    }

    val tokens = LocalVisualTheme.current.tokens
    Column(Modifier.fillMaxSize().padding(top = 48.dp).wrapContentWidth().widthIn(max = 600.dp).fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 24.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "角色", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Normal, color = tokens.contentPrimary
            )
            V9PMIconButton(Icons.Outlined.FileOpen, "导入角色卡", { importLauncher.launch(arrayOf("*/*")) }, size = 40.dp)
            V9PMIconButton(Icons.Outlined.Add, "创建角色", createCharacter, size = 40.dp, iconSize = 22.dp)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, bottom = 16.dp)
        ) {
            val rows = characters ?: return@LazyColumn
            if (rows.isEmpty()) {
                item { EmptyState(Modifier.fillMaxWidth(), onCreateCharacter = createCharacter) }
            } else {
                items(rows, key = { it.id }) { character ->
                    CharacterRow(
                        character = character,
                        avatarOverride = avatarOverrides[character.id],
                        onStartChat = { onStartChat(character.id) },
                        onOpenDetail = { onOpenDetail(character.id) },
                        onEdit = { onEditCharacter(character.id) },
                        onDelete = { onDeleteCharacter(character.id) },
                        onExport = { format -> viewModel.exportCharacterCard(character.id, format) }
                    )
                    Divider(Modifier.padding(start = 66.dp, end = 8.dp), thickness = .5.dp,
                        color = tokens.contentPrimary.copy(alpha = .12f))
                }
            }
        }
    }
}

@Composable
fun EmptyState(modifier: Modifier = Modifier, onCreateCharacter: () -> Unit) {
    Column(
        modifier.padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("还没有角色", style = MaterialTheme.typography.titleMedium)
        Button(onClick = rememberTactileAction(action = onCreateCharacter), modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("创建角色")
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun CharacterRow(
    character: ChatCharacter,
    avatarOverride: String? = null,
    onStartChat: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenDetail: (() -> Unit)? = null,
    onExport: ((CharacterExportFormat) -> Unit)? = null
) {
    val tokens = LocalVisualTheme.current.tokens
    var showActionMenu by remember(character.id) { mutableStateOf(false) }
    var showExportMenu by remember(character.id) { mutableStateOf(false) }
    val custom = character.isCustom()
    val rowInteraction = if (custom) {
        val interaction = remember { MutableInteractionSource() }
        Modifier.combinedClickable(
            interactionSource = interaction, indication = null, role = Role.Button,
            onClick = rememberTactileAction(action = onStartChat),
            onLongClickLabel = "角色操作",
            onLongClick = rememberTactileAction(gesture = TactileGesture.LONG_PRESS) { showActionMenu = true }
        ).pressResponse(interaction, tokens.backdrop.isDark, MaterialTheme.shapes.medium)
    } else {
        Modifier.tactileClickable(role = Role.Button, onClick = onStartChat)
    }
    Row(
        Modifier.fillMaxWidth().then(rowInteraction)
            .border(.5.dp, auraColorFor(character.name).copy(alpha = .24f), MaterialTheme.shapes.medium)
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val avatar = CharacterAvatarResolver.resolve(character, overrideAvatar = avatarOverride)
        Avatar(
            backgroundColor = auraColorFor(character.name), avatarUrl = avatar.avatarUrl, emoji = avatar.emoji,
            size = 52.dp, showRing = true
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(character.name, style = MaterialTheme.typography.titleMedium, color = tokens.contentPrimary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (character.description.isNotBlank()) {
                Text(character.description, style = MaterialTheme.typography.bodyMedium, color = tokens.contentSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (custom) "自定义" else "内置", Modifier.background(MaterialTheme.colorScheme.primaryContainer,
                    CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("开始对话", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelSmall, color = tokens.contentPrimary)
                    Icon(Icons.Outlined.NorthEast, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(14.dp),
                        tint = tokens.contentPrimary)
                }
            }
        }
        if (onOpenDetail != null) {
            TextButton(onClick = onOpenDetail, modifier = Modifier.semantics {
                contentDescription = "角色详情：${character.name}"
            }) { Text("详情") }
        }
        if (custom) {
            V9PMIconButton(Icons.Outlined.MoreHoriz, "角色操作：${character.name}", { showActionMenu = true },
                size = 36.dp, tint = tokens.contentSecondary)
        } else if (onExport != null) {
            V9PMIconButton(Icons.Outlined.FileDownload, "导出角色卡：${character.name}", { showExportMenu = true },
                size = 36.dp, tint = tokens.contentSecondary)
        }
    }
    if (custom && showActionMenu) {
        CharacterDialog(character.name, { showActionMenu = false }) {
            V9PMActionButton(label = "编辑角色", icon = Icons.Outlined.Edit, onClick = {
                showActionMenu = false
                onEdit()
            })
            if (onExport != null) {
                V9PMActionButton(label = "导出角色卡", icon = Icons.Outlined.FileDownload, onClick = {
                    showActionMenu = false
                    showExportMenu = true
                })
            }
            V9PMActionButton(label = "删除角色", icon = Icons.Outlined.Delete, destructive = true, onClick = {
                showActionMenu = false
                onDelete()
            })
            V9PMActionButton(label = "取消", onClick = { showActionMenu = false })
        }
    }
    if (showExportMenu && onExport != null) {
        CharacterDialog("导出 ${character.name}", { showExportMenu = false }) {
            Text("选择文件格式", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CharacterExportFormat.values().forEach { format ->
                V9PMActionButton(label = format.label, icon = Icons.Outlined.FileDownload, onClick = {
                    showExportMenu = false
                    onExport(format)
                })
            }
            V9PMActionButton(label = "取消", onClick = { showExportMenu = false })
        }
    }
}

@Composable
private fun CharacterDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}
