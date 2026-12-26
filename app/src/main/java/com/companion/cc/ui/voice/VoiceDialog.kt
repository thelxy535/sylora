package com.companion.cc.ui.voice

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.audio.VoicePlayback
import com.companion.cc.ui.components.V9PMDialogSurface
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun VoicePlaybackBar(voice: ChatVoice, modifier: Modifier = Modifier) {
    if (voice.panel != VoicePanel.Closed) return
    val playback by voice.manager.ttsEngine.playback.collectAsStateWithLifecycle()
    val error by voice.manager.ttsError.collectAsStateWithLifecycle()
    if (playback == null && error == null) return
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.VolumeUp, null)
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                playback?.let { PlaybackProgress(it) } ?: Text(error.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
            if (playback != null) IconButton(onClick = voice.manager::stopSpeaking) { Icon(Icons.Default.Stop, "停止朗读") }
            else IconButton(onClick = voice.manager::clearErrors) { Icon(Icons.Default.Close, "关闭语音提示") }
        }
    }
}

@Composable
private fun PlaybackProgress(playback: VoicePlayback) {
    val start = playback.startedAt
    val label = when {
        start == null -> "正在准备声音…"
        playback.offset == 0 -> {
            val seconds by produceState(0L, start) {
                while (isActive) {
                    value = (SystemClock.elapsedRealtime() - start) / 1000L
                    delay(1000L)
                }
            }
            "正在朗读 · ${seconds} 秒"
        }
        else -> "朗读进度 · ${(playback.fraction * 100).roundToInt().coerceAtMost(99)}%"
    }
    Text(label, style = MaterialTheme.typography.labelMedium)
    if (playback.offset > 0) LinearProgressIndicator(playback.fraction, Modifier.fillMaxWidth().padding(top = 4.dp))
}

@Composable
internal fun VoiceDialog(voice: ChatVoice, name: String) {
    val call = voice.panel == VoicePanel.Call
    val step = voice.step
    val colors = MaterialTheme.colorScheme
    V9PMDialogSurface(onDismissRequest = voice::close) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (call) "与 $name 通话" else "语音输入", style = MaterialTheme.typography.titleLarge)
                val status = when (step) {
                    VoiceStep.Setup -> if (call) "说完一句后会自动发送文字。回复朗读结束后会再次收听，离开聊天或切到后台即结束。"
                        else "识别结果只填入输入框，由你确认发送。"
                    VoiceStep.Permission -> "等待麦克风授权…"
                    VoiceStep.Start, VoiceStep.Resuming -> "准备收听…"
                    VoiceStep.Listening -> {
                        val ready by voice.manager.speechRecognizer.isReady.collectAsStateWithLifecycle()
                        if (ready) "正在听，请说话" else "语音识别中…"
                    }
                    VoiceStep.Waiting -> "已发送，等待回复…"
                    VoiceStep.Speaking -> "$name 正在回复"
                    VoiceStep.Error -> voice.error.orEmpty()
                }
                Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = if (step == VoiceStep.Error) colors.error else colors.onSurface)
                if (step == VoiceStep.Listening) {
                    val level by voice.manager.volumeLevel.collectAsStateWithLifecycle()
                    val partial by voice.manager.speechRecognizer.partialResult.collectAsStateWithLifecycle()
                    LinearProgressIndicator(level / 10f, Modifier.fillMaxWidth())
                    partial?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                }
                if (step == VoiceStep.Speaking) {
                    val playback by voice.manager.ttsEngine.playback.collectAsStateWithLifecycle()
                    playback?.let { PlaybackProgress(it) }
                }
                if (voice.transcript.isNotEmpty()) Text("我：${voice.transcript}", style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                if (voice.reply.isNotEmpty()) Text(voice.reply, style = MaterialTheme.typography.bodyLarge)
                if (step == VoiceStep.Setup || step == VoiceStep.Error) {
                    Text(when (voice.localOnly) {
                        true -> "本机模式只用设备端识别，不会改用联网服务。"
                        false -> "设备端识别不上传音频。若选择系统识别，系统服务可能联网处理录音。"
                        null -> "正在读取识别设置…"
                    }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Button(onClick = { voice.request(true) }, enabled = voice.localOnly != null, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Mic, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (call) "用设备端识别通话" else "用设备端识别输入")
                    }
                    if (voice.localOnly == false) {
                        OutlinedButton(onClick = { voice.request(false) }, modifier = Modifier.fillMaxWidth()) { Text("使用系统识别（可能联网）") }
                    }
                } else {
                    Text(if (voice.onDevice) "设备端识别" else "系统识别 · 可能联网", style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                }
            }
            if (step == VoiceStep.Listening) {
                Button(onClick = voice.manager::stopVoiceInput, modifier = Modifier.fillMaxWidth()) { Text("说完了") }
            } else if (step == VoiceStep.Speaking) {
                Button(onClick = voice::nextTurn, modifier = Modifier.fillMaxWidth()) { Text("打断并说话") }
            }
            OutlinedButton(onClick = voice::close, modifier = Modifier.fillMaxWidth()) {
                if (call) {
                    Icon(Icons.Default.CallEnd, null, tint = colors.error)
                    Spacer(Modifier.width(8.dp))
                }
                Text(when {
                    step == VoiceStep.Error -> "回到文字聊天"
                    call && step == VoiceStep.Waiting -> "停止回复并结束通话"
                    call -> "结束通话"
                    else -> "取消"
                })
            }
        }
    }
}
