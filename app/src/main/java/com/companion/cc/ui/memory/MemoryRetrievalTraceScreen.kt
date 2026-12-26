package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.ui.components.UtilityDivider
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMTopBar
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Content
import com.companion.cc.ui.memory.MemoryRetrievalTraceState.Loading
import com.companion.cc.ui.memory.MemoryScopeViewModel.Visibility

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
    val display = when {
        changed -> Loading
        state !is Content -> state
        else -> key(state.userId, companionId, traceId) {
            val scope = hiltViewModel<MemoryScopeViewModel>()
            val visibility by remember(scope, state.selections, state.query) {
                scope.visibleNodes(state.userId, companionId, state.selections.map { it.nodeId }, state.query)
            }.collectAsStateWithLifecycle(initialValue = null)
            when (val current = visibility) {
                null -> Loading
                Visibility.Hidden -> MemoryRetrievalTraceState.Missing
                Visibility.Error -> MemoryRetrievalTraceState.Error
                is Visibility.Current -> state.visibleTrace(current.ids)
            }
        }
    }
    MemoryRetrievalTraceContent(
        state = display,
        onNavigateBack = onNavigateBack,
        onOpenDetail = { if (viewModel.state === state) onOpenDetail(it) },
        onRetry = { viewModel.load(companionId, traceId) },
        onFeedback = { nodeId, vote ->
            if (viewModel.state === state) viewModel.submitFeedback(nodeId, vote)
        }
    )
}

internal fun Content.visibleTrace(ids: Set<String>): MemoryRetrievalTraceState {
    if (selections.all { it.nodeId in ids }) return this
    val visible = selections.filter { it.nodeId in ids }
    return if (visible.isEmpty()) MemoryRetrievalTraceState.Missing else copy(selections = visible)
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
            title = { Text("为什么记得？", fontWeight = FontWeight.SemiBold) },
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
                UtilitySection(title = "这次聊天") {
                    when (state) {
                        Loading -> {
                            Text("正在查看这次回复参考了什么…")
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                        MemoryRetrievalTraceState.Missing -> Text("当前对话里已找不到这条记录。")
                        MemoryRetrievalTraceState.Error -> {
                            Text("暂时看不到这条记录，请重试。", color = MaterialTheme.colorScheme.error)
                            V9PMActionButton("重新加载", onRetry, Modifier.padding(top = 8.dp))
                        }
                        is Content -> {
                            if (state.query.isNotBlank()) {
                                Text("你说：“${state.query}”", style = MaterialTheme.typography.bodyLarge)
                            }
                            Text(if (state.selections.isEmpty()) "这次回复没有参考以前的回忆。"
                                else "这次回复参考了下面 ${state.selections.size} 条回忆。你的反馈会影响以后优先参考哪些回忆。",
                                Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
            if (state is Content) {
                items(state.selections, key = { it.nodeId }) { selection ->
                    val nodeId = selection.nodeId
                    val vote = state.feedback[nodeId]
                    val heading = selection.title.takeUnless { it.isBlank() || selection.content.startsWith(it) } ?: "相关回忆"
                    UtilitySection(title = heading) {
                        if (selection.content.isNotBlank()) {
                            Text(selection.content)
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
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
                        ) {
                            Text("查看记忆详情")
                        }
                    }
                }
                item {
                    key(state.userId, state.companionId, state.traceId) {
                        Column(Modifier.fillMaxWidth()) {
                            MemoryDisclosure("技术详情") {
                                Text("查找耗时：${state.durationMs} ms")
                                state.selections.forEachIndexed { index, selection ->
                                    if (selection.explanation.isNotBlank()) {
                                        Text("第 ${index + 1} 条：${selection.explanation}", Modifier.padding(top = 8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
