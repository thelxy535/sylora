package com.companion.cc.ui.privacy

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.backup.BackupFormat
import com.companion.cc.data.backup.BackupMeta
import com.companion.cc.data.backup.BackupPolicy
import com.companion.cc.data.privacy.AppLockMethod
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.SwitchTrack
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MIN_PASSPHRASE_LENGTH = BackupFormat.MIN_PASSWORD_LENGTH

@Composable
fun PrivacySettingsSection(
    modifier: Modifier = Modifier,
    viewModel: PrivacyViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val appLockEnabled by viewModel.appLockEnabled.collectAsStateWithLifecycle()
    val appLockMethod by viewModel.appLockMethod.collectAsStateWithLifecycle()
    val hideNotificationContent by viewModel.hideNotificationContent.collectAsStateWithLifecycle()
    val periodicBackupEnabled by viewModel.periodicBackupEnabled.collectAsStateWithLifecycle()
    val lastBackupError by viewModel.lastBackupError.collectAsStateWithLifecycle()
    val backups by viewModel.backups.collectAsStateWithLifecycle()
    val trash by viewModel.trash.collectAsStateWithLifecycle()
    val pendingExport by viewModel.pendingExport.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val stackedActions = LocalConfiguration.current.screenWidthDp < 380 ||
        LocalDensity.current.fontScale >= 1.2f

    val pendingRestore by viewModel.pendingRestore.collectAsStateWithLifecycle()
    var showEncryptedExportDialog by remember { mutableStateOf(false) }
    var showPlainExportWarning by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var passphraseConfirm by remember { mutableStateOf("") }
    var restorePassphrase by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) {
            viewModel.consumePendingExport()
            viewModel.reportError("已取消导出，备份未保存")
        } else viewModel.saveDocument { content ->
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
                ?: error("无法打开目标文件")
        }
    }

    LaunchedEffect(pendingExport) {
        val archive = pendingExport ?: return@LaunchedEffect
        if (viewModel.requestDocument()) {
            try {
                exportLauncher.launch(archive.fileName)
            } catch (_: ActivityNotFoundException) {
                viewModel.consumePendingExport()
                viewModel.reportError("没有可用的系统文件选择器，备份未保存")
            }
        }
    }

    val restoreFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        restorePassphrase = ""
        viewModel.prepareRestore { readUtf8Limited(context, uri, BackupFormat.MAX_ARCHIVE_BYTES) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        PrivacySectionTitle("应用锁")
        Text(
            text = "开启后，冷启动或从后台回到应用时需要系统指纹或锁屏密码。应用不会保存你的凭据。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PrivacyToggleRow(
            title = "使用应用锁",
            description = if (viewModel.isAppLockAvailable()) {
                "系统验证通过前不显示任何内容"
            } else {
                "请先在系统设置中设置锁屏密码或生物识别"
            },
            checked = appLockEnabled,
            onCheckedChange = viewModel::setAppLockEnabled
        )
        if (appLockEnabled) {
            PrivacyMethodChoices(
                selected = appLockMethod,
                onSelect = viewModel::setAppLockMethod,
                stacked = stackedActions
            )
        }

        PrivacyDivider()

        PrivacySectionTitle("通知隐私")
        PrivacyToggleRow(
            title = "隐藏通知中的敏感内容",
            description = "开启后移除已有通知，新通知不显示角色、消息正文或记忆数量，并在锁屏上隐藏",
            checked = hideNotificationContent,
            onCheckedChange = viewModel::setHideNotificationContent
        )

        PrivacyDivider()

        PrivacySectionTitle("备份与恢复")
        PrivacyToggleRow(
            title = "每 24 小时自动本地备份",
            description = "始终使用本机 Android Keystore 密钥加密，仅当前设备可解密，保留最近 5 份",
            checked = periodicBackupEnabled,
            onCheckedChange = viewModel::setPeriodicBackupEnabled,
            enabled = !busy
        )
        Text(
            text = "当前账户最近可用备份：${backups.firstOrNull()?.let { formatTimestamp(it.createdAt) } ?: "暂无"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        lastBackupError?.let { error ->
            Text(
                text = "最近一次备份失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        PrivacyActionPair(
            firstLabel = "立即本地备份",
            onFirst = viewModel::backupNow,
            secondLabel = "从文件恢复",
            onSecond = {
                try {
                    restoreFileLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                } catch (_: ActivityNotFoundException) {
                    viewModel.reportError("没有可用的系统文件选择器，无法打开备份")
                }
            },
            enabled = !busy,
            stacked = stackedActions
        )
        PrivacyActionPair(
            firstLabel = "导出加密备份",
            onFirst = { showEncryptedExportDialog = true },
            secondLabel = "导出明文备份",
            onSecond = { showPlainExportWarning = true },
            enabled = !busy,
            stacked = stackedActions
        )
        Text(
            text = "导出加密备份的口令不会被保存或上传；忘记口令将无法恢复该文件。恢复前会自动把当前数据放入回收站。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        PrivacyDivider()

        PrivacySectionTitle("本地备份")
        if (backups.isEmpty()) {
            Text(
                text = "暂无本地备份",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            backups.forEach { backup ->
                BackupRow(
                    meta = backup,
                    busy = busy,
                    onRestore = { viewModel.restoreLocalBackup(backup.name) },
                    onDelete = { viewModel.deleteBackup(backup.name) }
                )
            }
        }

        PrivacyDivider()

        PrivacySectionTitle("恢复回收站")
        Text(
            text = "每次恢复数据前会自动保存当前数据快照，恢复出错时原数据不会改变。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (trash.isEmpty()) {
            Text(
                text = "回收站为空",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            trash.forEach { entry ->
                BackupRow(
                    meta = entry,
                    busy = busy,
                    onRestore = { viewModel.restoreTrash(entry.name) },
                    onDelete = { viewModel.deleteTrash(entry.name) }
                )
            }
        }

        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }

    if (showEncryptedExportDialog) {
        val invalidPassphrase = passphrase.length < MIN_PASSPHRASE_LENGTH || passphrase.isBlank()
        val mismatch = passphrase != passphraseConfirm
        PrivacyDialog(
            title = "设置备份口令",
            onDismiss = {
                showEncryptedExportDialog = false
                passphrase = ""
                passphraseConfirm = ""
            }
        ) {
            Text(
                text = "口令至少 ${MIN_PASSPHRASE_LENGTH} 位，不会保存到任何地方。请妥善保管。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text("备份口令") },
                isError = passphrase.isNotEmpty() && invalidPassphrase,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = passphraseConfirm,
                onValueChange = { passphraseConfirm = it },
                label = { Text("再次输入口令") },
                isError = passphraseConfirm.isNotEmpty() && mismatch,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            if (passphrase.isNotEmpty() && invalidPassphrase) {
                Text("口令至少需要 $MIN_PASSPHRASE_LENGTH 位，不能全为空白", color = MaterialTheme.colorScheme.error)
            } else if (passphraseConfirm.isNotEmpty() && mismatch) {
                Text("两次输入的口令不一致", color = MaterialTheme.colorScheme.error)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = {
                        showEncryptedExportDialog = false
                        passphrase = ""
                        passphraseConfirm = ""
                    }
                ) { Text("取消") }
                Button(
                    onClick = {
                        viewModel.exportEncrypted(passphrase)
                        showEncryptedExportDialog = false
                        passphrase = ""
                        passphraseConfirm = ""
                    },
                    enabled = !busy && !invalidPassphrase && !mismatch
                ) { Text("生成备份") }
            }
        }
    }

    if (showPlainExportWarning) {
        PrivacyDialog(
            title = "导出明文备份",
            onDismiss = { showPlainExportWarning = false }
        ) {
            Text(
                text = "明文备份包含完整对话与角色数据，任何拿到文件的人都能读取。API Key 等凭据不会写入。",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "仅建议用于本机迁移，完成后请删除文件。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = { showPlainExportWarning = false }) { Text("取消") }
                Button(
                    onClick = {
                        viewModel.exportPlain()
                        showPlainExportWarning = false
                    },
                    enabled = !busy
                ) { Text("仍然导出") }
            }
        }
    }

    if (pendingRestore != null) {
        var migrate by remember { mutableStateOf(false) }
        PrivacyDialog(
            title = "恢复数据备份",
            onDismiss = {
                viewModel.clearPendingRestore()
                restorePassphrase = ""
            }
        ) {
            Text(
                text = "仅导入可信备份。现有记录不会被覆盖，连接设置保持不变。未加密备份可留空口令。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PrivacyToggleRow("从旧版或其他设备迁移", "确认这是我的备份，允许将其他本地身份的数据并入当前账户。",
                migrate, { migrate = it })
            OutlinedTextField(
                value = restorePassphrase,
                onValueChange = { restorePassphrase = it },
                label = { Text("备份口令（可留空）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = {
                        viewModel.clearPendingRestore()
                        restorePassphrase = ""
                    }
                ) { Text("取消") }
                Button(
                    onClick = {
                        val text = pendingRestore
                        if (text == null) {
                            viewModel.reportError("备份内容为空")
                            return@Button
                        }
                        viewModel.restoreArchive(text, restorePassphrase.ifEmpty { null }, migrate)
                        restorePassphrase = ""
                    },
                    enabled = !busy
                ) { Text("恢复") }
            }
        }
    }
}

@Composable
private fun PrivacySectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun PrivacyDivider() {
    Divider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@Composable
private fun PrivacyMethodChoices(
    selected: AppLockMethod,
    onSelect: (AppLockMethod) -> Unit,
    stacked: Boolean
) {
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppLockMethod.entries.forEach { method ->
                PrivacyMethodChoice(
                    method = method,
                    selected = selected,
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppLockMethod.entries.forEach { method ->
                PrivacyMethodChoice(
                    method = method,
                    selected = selected,
                    onSelect = onSelect,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PrivacyMethodChoice(
    method: AppLockMethod,
    selected: AppLockMethod,
    onSelect: (AppLockMethod) -> Unit,
    modifier: Modifier
) {
    V9PMActionButton(
        label = method.label(),
        onClick = { onSelect(method) },
        modifier = modifier,
        selected = selected == method,
        height = 48.dp
    )
}

@Composable
private fun PrivacyActionPair(
    firstLabel: String,
    onFirst: () -> Unit,
    secondLabel: String,
    onSecond: () -> Unit,
    enabled: Boolean,
    stacked: Boolean
) {
    if (stacked) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            V9PMActionButton(
                label = firstLabel,
                onClick = onFirst,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                height = 48.dp
            )
            V9PMActionButton(
                label = secondLabel,
                onClick = onSecond,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                height = 48.dp
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            V9PMActionButton(
                label = firstLabel,
                onClick = onFirst,
                modifier = Modifier.weight(1f),
                enabled = enabled,
                height = 48.dp
            )
            V9PMActionButton(
                label = secondLabel,
                onClick = onSecond,
                modifier = Modifier.weight(1f),
                enabled = enabled,
                height = 48.dp
            )
        }
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SwitchTrack(checked, enabled)
    }
}

@Composable
private fun BackupRow(
    meta: BackupMeta,
    busy: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    var confirmDelete by remember(meta.name) { mutableStateOf(false) }
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
            text = kindLabel(meta.kind),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = buildString {
                append(formatTimestamp(meta.createdAt))
                append(" · ").append(protectionLabel(meta.protection))
                append(" · ").append(meta.messageCount).append(" 条消息")
                if (meta.storyCount > 0) {
                    append(" · ").append(meta.storyCount).append(" 部故事")
                }
                if (meta.memoryCapsuleCount > 0) {
                    append(" · ").append(meta.memoryCapsuleCount).append(" 个记忆胶囊")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onRestore, enabled = !busy) { Text("恢复") }
            TextButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("删除") }
        }
    }
    if (confirmDelete) {
        PrivacyDialog("删除${kindLabel(meta.kind)}？", onDismiss = { confirmDelete = false }) {
            Text("将永久删除 ${formatTimestamp(meta.createdAt)} 的备份文件，当前聊天和角色不受影响。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }, enabled = !busy) { Text("永久删除", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun PrivacyDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            content()
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun kindLabel(kind: String): String = when (kind) {
    BackupPolicy.KIND_UPGRADE -> "更新前备份"
    BackupPolicy.KIND_TRASH -> "恢复前快照"
    else -> "自动备份"
}

private fun protectionLabel(protection: String): String = when (protection) {
    BackupFormat.PROTECTION_DEVICE -> "设备密钥加密"
    BackupFormat.PROTECTION_PASSWORD -> "口令加密"
    BackupFormat.PROTECTION_NONE -> "未加密"
    else -> "未知"
}

private fun formatTimestamp(epochMillis: Long): String =
    if (epochMillis <= 0L) {
        "从未"
    } else {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
    }

private fun readUtf8Limited(context: Context, uri: Uri, maxBytes: Int): String {
    val stream = context.contentResolver.openInputStream(uri) ?: error("无法打开源文件")
    stream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) error("文件过大，最大支持 48 MB")
            output.write(buffer, 0, read)
        }
        return output.toString("UTF-8")
    }
}