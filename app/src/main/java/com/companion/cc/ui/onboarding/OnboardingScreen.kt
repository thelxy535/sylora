package com.companion.cc.ui.onboarding

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.settings.SettingsViewModel
import com.companion.cc.ui.theme.LocalVisualTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LocalModelShortcut(onOpen: () -> Unit) {
    V9PMActionButton("本地模型推荐与下载", onClick = onOpen, icon = Icons.Outlined.Download)
}

@Composable
internal fun OnboardingScreen(
    firstRun: Boolean,
    viewModel: SettingsViewModel = hiltViewModel(),
    onFinish: (SetupAction?) -> Unit
) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val advice by produceState<DeviceAdvice?>(null, context, refresh) {
        value = withContext(Dispatchers.IO) {
            DeviceAdvice(LocalModelMemory.read(context), context.filesDir.usableSpace)
        }
    }
    val preset by viewModel.preset.collectAsStateWithLifecycle()
    BackHandler { if (preset != PresetState.SAVING) onFinish(null) }
    GuideContent(firstRun, advice, preset, { refresh++ }, viewModel::applySafePreset, onFinish)
}

internal enum class PresetState { READY, SAVING, SAVED, FAILED }

@Composable
internal fun GuideContent(
    firstRun: Boolean,
    advice: DeviceAdvice?,
    preset: PresetState,
    onRefresh: () -> Unit,
    onApply: () -> Unit,
    onFinish: (SetupAction?) -> Unit
) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val tokens = LocalVisualTheme.current.tokens
    val enabled = preset != PresetState.SAVING
    Box(Modifier.fillMaxSize().padding(top = 48.dp).navigationBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("弦曜 Sylora", Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge, color = tokens.contentPrimary)
                TextButton(enabled = enabled, onClick = { onFinish(null) }) {
                    Text(if (firstRun) "跳过" else "返回")
                }
            }
            Text("先选一种对话方式。跳过后，也能在消息页和设置顶部找到本地模型。",
                style = MaterialTheme.typography.bodyMedium, color = tokens.contentPrimary)
            UtilitySection("本机文字对话", icon = Icons.Outlined.Memory) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (advice == null) {
                        Text("正在检查本机内存和存储空间…")
                    } else {
                        val memory = advice.memory
                        val model = advice.recommended
                        val ram = if (memory.totalBytes > 0) "可用内存 ${size(memory.availableBytes)} / ${size(memory.totalBytes)}" else "内存未知"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${if (memory.is64Bit) 64 else 32} 位 · $ram\n可用存储 ${size(advice.freeStorage)}",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, "重新检测设备") }
                        }
                        if (model != null) {
                            Text("${model.name} · ${size(model.bytes)}", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        Text(advice.description, style = MaterialTheme.typography.bodyMedium)
                        if (memory.is64Bit) {
                            Text("无需 API Key。可在应用内或浏览器下载，也能导入已有文件。只有你点选启用后才会切换。",
                                style = MaterialTheme.typography.bodySmall)
                            V9PMActionButton(if (model == null) "查看模型与下载条件" else "本地模型推荐与下载",
                                onClick = { onFinish(SetupAction.DOWNLOAD) }, icon = Icons.Outlined.Download, enabled = enabled)
                            V9PMActionButton("导入已有 GGUF", onClick = { onFinish(SetupAction.IMPORT) },
                                icon = Icons.Outlined.FileOpen, enabled = enabled)
                        }
                    }
                }
            }
            UtilitySection("云端对话", icon = Icons.Outlined.Cloud) {
                Text("需自行配置 API Key。对话和相关历史会发送给所选服务，可能产生费用。")
                Spacer(Modifier.height(8.dp))
                V9PMActionButton("配置云端服务", onClick = { onFinish(SetupAction.CLOUD) }, enabled = enabled)
            }
            Text("安全预设会关闭应用通知、精简材质并减弱动态，不下载模型，也不切换对话方式。",
                style = MaterialTheme.typography.bodyMedium, color = tokens.contentPrimary)
            V9PMActionButton(if (enabled) "一键应用安全预设" else "正在保存…", onClick = onApply, enabled = enabled)
            if (preset == PresetState.SAVED || preset == PresetState.FAILED) {
                Text(if (preset == PresetState.SAVED) "安全预设已应用，可在设置中逐项调整。" else "部分设置未保存，请重试。",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (preset == PresetState.SAVED) tokens.contentPrimary else MaterialTheme.colorScheme.error)
            }
            TextButton(modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = { onFinish(null) }) {
                Text(if (firstRun) "先逛逛，稍后设置" else "返回设置")
            }
        }
    }
}
