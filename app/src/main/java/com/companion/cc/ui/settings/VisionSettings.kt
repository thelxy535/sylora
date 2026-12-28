package com.companion.cc.ui.settings

import com.companion.cc.ui.designsystem.ExpandableContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.model.VisionServiceMode
import com.companion.cc.ui.components.UtilityDivider
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMTextField
import com.companion.cc.ui.components.V9PMSwitch

@Composable
internal fun VisionApiConfigSection(
    characterId: String?,
    characterName: String?,
    userId: String?,
    viewModel: SettingsViewModel,
    mode: VisionServiceMode,
    isSelfHostedPaired: Boolean,
    selfHostedBaseUrl: String,
    onSelfHostedBaseUrlChange: (String) -> Unit,
    pairingCode: String,
    onPairingCodeChange: (String) -> Unit,
    isPairing: Boolean,
    message: String?,
    onModeChange: (VisionServiceMode) -> Unit,
    onPair: () -> Unit,
    onUnpair: () -> Unit,
    visionApiKey: String,
    onVisionApiKeyChange: (String) -> Unit,
    onSaveGemini: () -> Unit,
    isGeminiKeySaved: Boolean
) {
    UtilitySection(title = "图片理解", icon = Icons.Default.Image) {
        Text(
            "服务选择适用于所有已授权角色。发送图片时，图片、附带文字及最近最多三条消息会交给所选服务，分析结果会用于云端对话。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (userId != null && characterId != null && characterName != null) {
            key(userId, characterId) {
                val allowed by remember(viewModel) { viewModel.visionAllowed(userId, characterId) }
                    .collectAsStateWithLifecycle(initialValue = null)
                val label = "允许「$characterName」理解图片"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    V9PMSwitch(
                        checked = allowed == true,
                        enabled = allowed != null,
                        onCheckedChange = { viewModel.setVisionAllowed(userId, characterId, it) },
                        modifier = Modifier.semantics { contentDescription = label }
                    )
                }
            }
        } else {
            Text("请选择角色后单独授权图片理解。")
        }
        UtilityDivider()
        SettingsSelectionRow(
            title = "Gemini",
            description = "使用 Gemini API Key 进行图片理解",
            selected = mode == VisionServiceMode.GEMINI,
            onClick = { onModeChange(VisionServiceMode.GEMINI) }
        )
        UtilityDivider()
        SettingsSelectionRow(
            title = "我的视觉服务器",
            description = selfHostedBaseUrl.ifBlank { "尚未填写地址" } +
                if (isSelfHostedPaired) " · 已配对" else " · 需要一次性配对码",
            selected = mode == VisionServiceMode.SELF_HOSTED,
            onClick = { onModeChange(VisionServiceMode.SELF_HOSTED) }
        )
        UtilityDivider()

        if (mode == VisionServiceMode.GEMINI) {
            GeminiCredentials(
                apiKey = visionApiKey,
                onApiKeyChange = onVisionApiKeyChange,
                onSave = onSaveGemini,
                isSaved = isGeminiKeySaved
            )
        } else {
            LaunchedEffect(isSelfHostedPaired) { if (isSelfHostedPaired) onPairingCodeChange("") }
            SelfHostedPairing(
                paired = isSelfHostedPaired,
                baseUrl = selfHostedBaseUrl,
                onBaseUrlChange = onSelfHostedBaseUrlChange,
                pairingCode = pairingCode,
                onPairingCodeChange = onPairingCodeChange,
                isPairing = isPairing,
                onPair = onPair,
                onUnpair = onUnpair
            )
        }

        message?.let {
            Spacer(Modifier.height(12.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GeminiCredentials(
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    onSave: () -> Unit,
    isSaved: Boolean
) {
    V9PMTextField(
        value = apiKey,
        onValueChange = onApiKeyChange,
        modifier = Modifier.fillMaxWidth(),
        label = "Gemini API Key",
        placeholder = if (isSaved) "输入新密钥可替换" else "请粘贴密钥，原密钥无法读取时请重新配置",
        visualTransformation = PasswordVisualTransformation(),
        leadingIcon = Icons.Default.Key
    )
    Spacer(Modifier.height(12.dp))
    V9PMActionButton(
        label = "保存 Gemini API Key",
        onClick = onSave,
        modifier = Modifier.fillMaxWidth(),
        icon = Icons.Default.Check,
        enabled = apiKey.isNotBlank()
    )
    ExpandableContent(isSaved) {
        Row(
            modifier = Modifier.padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = LocalVisualTheme.current.tokens.status.success
            )
            Text(
                "Gemini API Key 已保存",
                color = LocalVisualTheme.current.tokens.status.success
            )
        }
    }
}

@Composable
private fun SelfHostedPairing(
    paired: Boolean,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    pairingCode: String,
    onPairingCodeChange: (String) -> Unit,
    isPairing: Boolean,
    onPair: () -> Unit,
    onUnpair: () -> Unit
) {
    if (paired) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = LocalVisualTheme.current.tokens.status.success
            )
            Text("已配对我的视觉服务器", color = LocalVisualTheme.current.tokens.status.success)
        }
        Spacer(Modifier.height(12.dp))
        V9PMActionButton(
            label = "取消配对",
            onClick = onUnpair,
            modifier = Modifier.fillMaxWidth(),
            destructive = true
        )
    } else {
        V9PMTextField(
            value = baseUrl,
            onValueChange = onBaseUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = "服务器地址",
            placeholder = "https://vision.example.com",
            enabled = !isPairing,
            leadingIcon = Icons.Default.Link
        )
        Spacer(Modifier.height(12.dp))
        V9PMTextField(
            value = pairingCode,
            onValueChange = onPairingCodeChange,
            modifier = Modifier.fillMaxWidth(),
            label = "一次性配对码",
            placeholder = "在服务器终端生成后输入",
            visualTransformation = PasswordVisualTransformation(),
            enabled = !isPairing,
            leadingIcon = Icons.Default.Key
        )
        Spacer(Modifier.height(12.dp))
        V9PMActionButton(
            label = if (isPairing) "正在配对..." else "连接我的视觉服务器",
            onClick = onPair,
            modifier = Modifier.fillMaxWidth(),
            icon = if (isPairing) null else Icons.Default.Link,
            enabled = pairingCode.isNotBlank() && baseUrl.isNotBlank() && !isPairing
        )
    }
}
