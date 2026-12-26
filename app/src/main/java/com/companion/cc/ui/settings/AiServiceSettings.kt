package com.companion.cc.ui.settings

import com.companion.cc.ui.designsystem.ExpandableContent
import com.companion.cc.ui.theme.tactileClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.manager.normalizeApiBaseUrl
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.ui.components.UtilityDivider
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMChoiceRow
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMTextField
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.theme.LocalVisualTheme
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff

@Composable
internal fun ProviderStatusSection(
    provider: AIProvider?,
    modelCount: Int,
    selectedModel: String?,
    isValidating: Boolean,
    onTestConnection: () -> Unit
) {
    val connected = provider != null
    val successColor = LocalVisualTheme.current.tokens.status.success
    UtilitySection(title = "AI 服务", icon = Icons.Default.Cloud) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (connected) Icons.Default.CheckCircle else Icons.Default.Info,
                contentDescription = null,
                tint = if (connected) successColor else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (connected) "已配置" else "未配置",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = provider?.displayName ?: "请添加 API Key；若原密钥无法读取，请重新配置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (connected) {
                V9PMActionButton(
                    label = "测试",
                    onClick = onTestConnection,
                    enabled = !isValidating,
                    modifier = Modifier.width(72.dp),
                    height = 48.dp
                )
            }
        }
        if (connected) {
            UtilityDivider()
            selectedModel?.let { InfoRow("当前模型", it) }
            InfoRow("可用模型", if (modelCount == 0) "展开「云端模型」后加载" else "$modelCount 个")
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun ApiConfigSection(
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    isValidating: Boolean,
    validationMessage: ApiFeedback?,
    baseUrl: String,
    onValidate: () -> Unit
) {
    UtilitySection(title = "API 配置", icon = Icons.Default.Key) {
        var showKey by remember { mutableStateOf(false) }
        val endpoint = remember(baseUrl) {
            try { normalizeApiBaseUrl(baseUrl) } catch (_: IllegalArgumentException) { null }
        }
        V9PMTextField(
            value = apiKey,
            onValueChange = onApiKeyChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isValidating,
            label = "API Key",
            placeholder = "先核对地址，再粘贴 API Key",
            leadingIcon = Icons.Default.Key,
            trailingIcon = if (showKey) Icons.Default.Visibility else Icons.Default.VisibilityOff,
            onTrailingIconClick = { showKey = !showKey },
            trailingIconDescription = if (showKey) "隐藏密钥" else "显示密钥",
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation()
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (endpoint == null) "请在「高级」填写 HTTPS 服务地址，不含查询参数或账号信息。"
            else "请先在「高级」核对地址，修改地址会清空输入。验证时密钥将发送至 $endpoint/models。「测试」使用已保存的配置。",
            style = MaterialTheme.typography.bodySmall,
            color = if (endpoint == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        V9PMActionButton(
            label = if (isValidating) "验证中..." else "验证并保存",
            onClick = onValidate,
            enabled = apiKey.isNotBlank() && endpoint != null && !isValidating,
            icon = if (isValidating) null else Icons.Default.Check,
            modifier = Modifier.fillMaxWidth()
        )
        validationMessage?.let { message ->
            Spacer(Modifier.height(12.dp))
            val success = message.success
            val color = if (success) LocalVisualTheme.current.tokens.status.success else MaterialTheme.colorScheme.error
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (success) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp)
                )
                Text(message.text, color = color, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun ModelSelectionSection(
    selectedModel: String,
    availableModels: List<String>,
    providerName: String?,
    onModelChange: (String) -> Unit
) {
    var showModelDialog by remember { mutableStateOf(false) }
    UtilitySection(title = "模型", icon = Icons.Default.SmartToy) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp).tactileClickable(enabled = availableModels.isNotEmpty()) { showModelDialog = true }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("当前模型", style = MaterialTheme.typography.bodyMedium)
                Text(
                    selectedModel,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = "选择模型")
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "共 ${availableModels.size} 个 ${providerName.orEmpty()} 模型可用",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (showModelDialog) {
        V9PMDialogSurface(onDismissRequest = { showModelDialog = false }) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("选择模型", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp).selectableGroup()) {
                    items(availableModels, key = { it }) { model ->
                        V9PMChoiceRow(
                            title = model,
                            selected = selectedModel == model,
                            onClick = {
                                onModelChange(model)
                                showModelDialog = false
                            },
                            modifier = Modifier.padding(vertical = 2.dp),
                            trailing = {
                                RadioButton(selected = selectedModel == model, onClick = null)
                            }
                        )
                    }
                }
                V9PMActionButton(label = "取消", onClick = { showModelDialog = false }, height = 48.dp)
            }
        }
    }
}

@Composable
internal fun AdvancedSettingsSection(
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    UtilitySection(title = "高级", icon = Icons.Default.Tune) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).tactileClickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("自定义 API 端点")
                Text(
                    "请先填写 OpenAI 兼容服务地址，再输入密钥验证并保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开"
            )
        }
        ExpandableContent(expanded) {
            Column {
                UtilityDivider()
                V9PMTextField(
                    value = baseUrl,
                    onValueChange = onBaseUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = "Base URL",
                    placeholder = "https://api.example.com/v1"
                )
            }
        }
    }
}
