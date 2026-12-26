package com.companion.cc.ui.settings

import android.os.Process
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.inference.InferenceConditions
import com.companion.cc.data.local.inference.InferenceHeat
import com.companion.cc.data.local.inference.LocalInferenceDevice
import com.companion.cc.domain.inference.LocalBenchmarkResult
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

internal data class DeviceSnapshot(val cpu: String, val conditions: InferenceConditions, val storage: Long)

internal sealed interface BenchmarkState {
    object Running : BenchmarkState
    data class Complete(val model: LocalModel, val result: LocalBenchmarkResult) : BenchmarkState
    data class Failed(val model: LocalModel, val message: String) : BenchmarkState
}

@HiltViewModel
internal class LocalPerformanceViewModel @Inject constructor(
    device: LocalInferenceDevice,
    private val engine: LocalInferenceEngine
) : ViewModel() {
    val snapshots = flow {
        while (true) {
            emit(DeviceSnapshot(device.cpu, device.conditions(), device.availableStorage()))
            delay(5_000)
        }
    }.flowOn(Dispatchers.IO)

    var state by mutableStateOf<BenchmarkState?>(null)
        private set
    private var test: Job? = null

    fun start(model: LocalModel) {
        if (state == BenchmarkState.Running) return
        state = BenchmarkState.Running
        // Enter the cancellation handler before the user can dismiss the section or switch models.
        test = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            state = try {
                BenchmarkState.Complete(model, engine.benchmark(model))
            } catch (e: CancellationException) {
                state = null
                throw e
            } catch (e: IllegalStateException) {
                BenchmarkState.Failed(model, e.message ?: "本机测试失败，请检查模型。")
            } catch (e: IllegalArgumentException) {
                BenchmarkState.Failed(model, "模型文件或上下文设置无效，请重新选择模型。")
            }
        }
    }

    fun cancel() {
        test?.cancel()
    }
}

@Composable
internal fun LocalPerformanceSection(active: LocalModel?, busy: Boolean) {
    val viewModel = hiltViewModel<LocalPerformanceViewModel>()
    val device by viewModel.snapshots.collectAsStateWithLifecycle(initialValue = null)
    val state = viewModel.state
    val running = state == BenchmarkState.Running
    val context = LocalContext.current
    DisposableEffect(viewModel, active, busy) {
        onDispose { viewModel.cancel() }
    }
    UtilitySection(title = "本机性能", icon = Icons.Default.Speed) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            device?.let { snapshot ->
                val conditions = snapshot.conditions
                val storage = Formatter.formatShortFileSize(context, snapshot.storage)
                val battery = conditions.batteryTenths?.let { "${it / 10.0} °C" } ?: "暂无读数"
                val heat = when (conditions.heat) {
                    InferenceHeat.HOT -> "高温降载"
                    InferenceHeat.WARM -> "温度较高，已降载"
                    InferenceHeat.NORMAL -> "温度正常"
                    InferenceHeat.UNKNOWN -> "热状态未知"
                }
                Text("CPU · ${snapshot.cpu} · ${conditions.processors} 核\n可用存储 · $storage")
                Text("电池温度 · $battery\n$heat · 自动分配 ${conditions.threads} 个推理线程")
            } ?: Text("正在读取设备信息…")
            val canTest = active != null && Process.is64Bit()
            Text(
                when {
                    !Process.is64Bit() -> "本机测试需要 64 位系统和应用。"
                    active == null -> "选择本地模型后即可测试。"
                    else -> "测试「${active.displayName}」：使用固定提示词，最多生成 32 个词元。仅在本机运行，不写入聊天记录。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val announce = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            when (state) {
                BenchmarkState.Running -> {
                    Text("正在测试本地模型…", announce)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is BenchmarkState.Complete -> if (state.model == active) {
                    val result = state.result
                    val pss = if (result.processPssBytes > 0) Formatter.formatShortFileSize(context, result.processPssBytes) else "暂无读数"
                    Text(
                        "首字延迟 · %.1f 毫秒\n生成速度 · %.2f 词元/秒（共 %d 个）\n应用内存占用 · %s（PSS）"
                            .format(result.firstTextMillis, result.tokensPerSecond, result.generatedTokens, pss),
                        announce
                    )
                }
                is BenchmarkState.Failed -> if (state.model == active) {
                    Text(state.message, announce, color = MaterialTheme.colorScheme.error)
                }
                null -> Unit
            }
            V9PMActionButton(
                label = if (running) "取消测试" else "本机性能测试",
                onClick = { if (running) viewModel.cancel() else active?.let(viewModel::start) },
                enabled = running || canTest && !busy
            )
        }
    }
}
