package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.companion.cc.ui.components.UtilityDivider
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMTopBar
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Content
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Loading

@Composable
fun MemoryRetrievalTraceScreen(
    companionId: String,
    traceId: String,
    onNavigateBack: () -> Unit,
    onOpenDetail: (String) -> Unit = {},
    viewModel: MemoryRetrievalTraceViewModel = hiltViewModel()
) {
    LaunchedEffect(viewModel, companionId, traceId) { viewModel.load(companionId, traceId) }
    val state = viewModel.state
    // Route arguments can change one composition before the new load starts.
    val changed = state is Content && (state.companionId != companionId || state.traceId != traceId)
    MemoryRetrievalTraceContent(
        state = if (changed) Loading else state,
        onNavigateBack = onNavigateBack,
        onOpenDetail = onOpenDetail,
        onRetry = { viewModel.load(companionId, traceId) },
        onFeedback = { nodeId, vote ->
            if (viewModel.state === state) viewModel.submitFeedback(nodeId, vote)
        }
    )
}

@Composable
internal fun MemoryRetrievalTraceContent(
    state: MemoryRetrievalTraceState,
    onNavigateBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onRetry: () -> Unit,
    onFeedback: (String, String) -> Unit
) {
    Scaffold(topBar = {
        V9PMTopBar(
            title = { Text("记忆召回记录", fontWeight = FontWeight.SemiBold) },
            onNavigateBack = onNavigateBack,
            modifier = Modifier.padding(top = 44.dp)
        )
    }) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                UtilitySection(title = "本次召回") {
                    when (state) {
                        Loading -> {
                            Text("正在加载召回记录…")
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                        MemoryRetrievalTraceState.Missing -> Text("召回记录不存在或不属于当前角色")
                        MemoryRetrievalTraceState.Error -> {
                            Text("召回记录加载失败，请重试", color = MaterialTheme.colorScheme.error)
                            V9PMActionButton("重新加载", onRetry, Modifier.padding(top = 8.dp))
                        }
                        is Content -> {
                            Text("查询：${state.query}")
                            Text("耗时：${state.durationMs} ms")
                        }
                    }
                }
            }
            if (state is Content) {
                item {
                    UtilitySection(title = "相关记忆 · ${state.selections.size} 条") {
                        Text(if (state.selections.isEmpty()) "没有匹配到已确认的细节，本轮不额外引用。"
                            else "反馈会影响后续排序。内容有误时，可在记忆详情里选择「禁止召回」。")
                    }
                }
                items(state.selections, key = { it.nodeId }) { selection ->
                    val nodeId = selection.nodeId
                    val vote = state.feedback[nodeId]
                    val heading = selection.title.takeUnless { it.isBlank() || selection.content.startsWith(it) } ?: "记忆内容"
                    UtilitySection(title = heading) {
                        if (selection.content.isNotBlank()) {
                            Text(selection.content)
                            UtilityDivider()
                        }
                        if (selection.explanation.isNotBlank()) {
                            Text(selection.explanation)
                            UtilityDivider()
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V9PMActionButton(
                                label = "有帮助",
                                onClick = { onFeedback(nodeId, "positive") },
                                modifier = Modifier.weight(1f),
                                enabled = state.submittingNodeId == null && vote != "positive",
                                selected = vote == "positive"
                            )
                            V9PMActionButton(
                                label = "无帮助",
                                onClick = { onFeedback(nodeId, "negative") },
                                modifier = Modifier.weight(1f),
                                enabled = state.submittingNodeId == null && vote != "negative",
                                selected = vote == "negative",
                                destructive = true
                            )
                        }
                        when {
                            state.submittingNodeId == nodeId -> Text("正在提交反馈…")
                            vote == "positive" -> Text("已反馈：有帮助")
                            vote == "negative" -> Text("已反馈：无帮助")
                        }
                        if (state.feedbackErrorNodeId == nodeId) {
                            Text("记忆反馈失败，请重试", color = MaterialTheme.colorScheme.error)
                        }
                        OutlinedButton(
                            onClick = { onOpenDetail(nodeId) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("查看记忆详情")
                        }
                    }
                }
            }
        }
    }
}
