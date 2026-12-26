package com.companion.cc.ui.voice

import android.os.Build
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.audio.VoiceTTSEngine
import com.companion.cc.domain.character.CharacterVoiceResolver
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.ui.components.V9PMChoiceRow
import com.companion.cc.ui.components.V9PMDialogSurface
import java.util.Locale
import kotlin.math.roundToInt

private const val sample = "你好，很高兴听到你的声音。今天过得怎么样？"

@Composable
private fun rememberPreviewEngine(): VoiceTTSEngine {
    val context = LocalContext.current.applicationContext
    val engine = remember(context) { VoiceTTSEngine(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(engine, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) engine.stop()
        }
        lifecycle.addObserver(observer)
        engine.initialize()
        onDispose {
            lifecycle.removeObserver(observer)
            engine.shutdown()
        }
    }
    return engine
}

/** Detail pages pass the persisted configuration, never a transcript or another character's preview. */
@Composable
fun CharacterVoicePreview(characterId: String, config: VoiceConfig? = null) = key(characterId, config) {
    val engine = rememberPreviewEngine()
    val playback by engine.playback.collectAsStateWithLifecycle()
    val problem by engine.error.collectAsStateWithLifecycle()
    val selected = CharacterVoiceResolver.resolve(characterId, config)
    Column {
        OutlinedButton(onClick = {
            if (playback == null) engine.play(sample, selected) else engine.stop()
        }, enabled = selected.volume > 0f) {
            Text(when {
                selected.volume == 0f -> "角色声音已静音"
                playback != null -> "停止试听"
                else -> "试听角色声音"
            })
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Capability checks do not start recognition or request microphone access. */
@Composable
fun VoiceServiceStatus() {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("语音服务", style = MaterialTheme.typography.titleMedium)
        Text("本机模式只使用设备端识别；朗读需系统已安装的离线中文声音。麦克风权限仅在主动使用语音时申请。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (attempt > 0) key(attempt) {
            val engine = rememberPreviewEngine()
            val voices by engine.voices.collectAsStateWithLifecycle()
            val problem by engine.error.collectAsStateWithLifecycle()
            val playback by engine.playback.collectAsStateWithLifecycle()
            val result = remember(context) {
                try {
                    when {
                        Build.VERSION.SDK_INT < 31 -> "设备端识别需要 Android 12 或更高版本"
                        SpeechRecognizer.isOnDeviceRecognitionAvailable(context) -> "检测到设备端识别服务，中文支持以实际识别为准"
                        else -> "未检测到设备端识别服务"
                    }
                } catch (_: RuntimeException) { "无法查询设备端识别服务" }
            }
            Text(result, style = MaterialTheme.typography.bodyMedium)
            Text(problem ?: if (voices.isEmpty()) "正在查询朗读服务…" else "检测到 ${voices.size} 个离线中文声音",
                style = MaterialTheme.typography.bodyMedium)
            if (voices.isNotEmpty()) {
                OutlinedButton(onClick = {
                    if (playback == null) engine.play(sample, VoiceConfig.default()) else engine.stop()
                }) { Text(if (playback == null) "试听离线朗读" else "停止试听") }
            }
        }
        OutlinedButton(onClick = { attempt++ }) { Text(if (attempt == 0) "检测语音服务" else "重新检测") }
    }
}

/** Embedded below the editor's pitch and speed sliders. Only the caller persists changes. */
@Composable
fun CharacterVoicePicker(config: VoiceConfig, onChange: (VoiceConfig) -> Unit) {
    val engine = rememberPreviewEngine()
    val voices by engine.voices.collectAsStateWithLifecycle()
    val playback by engine.playback.collectAsStateWithLifecycle()
    val problem by engine.error.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val normalized = remember(config) { CharacterVoiceResolver.resolve("", config) }
    val selection = normalized.voiceId
    val current = voices.firstOrNull { selection == null || it.name == selection }
    // Stop a stale preview immediately, especially when the volume is set to zero.
    LaunchedEffect(normalized) { engine.stop() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("离线中文声音", style = MaterialTheme.typography.labelLarge)
        Text(current?.name ?: selection ?: if (problem == null) "正在查找本机声音…" else "暂无可用声音",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selection != null && current == null && voices.isNotEmpty()) {
            Text("原声音在此设备上不可用，请重新选择。", color = MaterialTheme.colorScheme.error)
        }
        VoiceSlider("音量", normalized.volume, 0f..1f) { onChange(config.copy(volume = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { expanded = true }, enabled = voices.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Text("选声音")
            }
            Button(onClick = {
                if (playback != null) engine.stop() else engine.play(sample, normalized)
            }, enabled = playback != null || current != null && normalized.volume > 0f, modifier = Modifier.weight(1f)) {
                Text(if (playback == null) "试听" else "停止")
            }
        }
        problem?.let { reason ->
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (voices.isEmpty()) TextButton(onClick = engine::initialize) { Text("重新检测") }
        }
    }
    if (expanded) V9PMDialogSurface(onDismissRequest = { expanded = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("选择本机声音", style = MaterialTheme.typography.titleLarge)
            fun choose(id: String?) {
                engine.stop()
                engine.clearError()
                onChange(config.copy(voiceId = id))
                expanded = false
            }
            V9PMChoiceRow("自动选择", onClick = { choose(null) }, selected = selection == null)
            voices.forEach { voice ->
                V9PMChoiceRow(voice.name, subtitle = voice.locale.getDisplayName(Locale.SIMPLIFIED_CHINESE),
                    onClick = { choose(voice.name) }, selected = selection == voice.name)
            }
            TextButton(onClick = { expanded = false }) { Text("取消") }
        }
    }
}

@Composable
private fun VoiceSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(value, change, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = range)
        Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun ChatVoiceSettings(initial: VoiceConfig, onApply: (VoiceConfig?) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    V9PMDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("角色声音", style = MaterialTheme.typography.titleLarge)
            Text("调整仅对本次聊天生效。自定义角色可在角色编辑中保存声音。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            VoiceSlider("音调", value.pitch, 0.5f..2f) { value = value.copy(pitch = it) }
            VoiceSlider("语速", value.speed, 0.5f..2f) { value = value.copy(speed = it) }
            CharacterVoicePicker(value) { value = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onApply(null) }, modifier = Modifier.weight(1f)) { Text("恢复角色声音") }
                Button(onClick = { onApply(value) }, modifier = Modifier.weight(1f)) { Text("应用") }
            }
        }
    }
}
