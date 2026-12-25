package com.companion.cc.ui.memory

import com.companion.cc.ui.designsystem.auroraScreenBackground
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMTopBar
import com.companion.cc.ui.theme.CompactGlassSurface
import com.companion.cc.domain.memory.ReviewInboxGroup
import com.companion.cc.ui.theme.LocalVisualTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import com.companion.cc.domain.memory.ReviewInboxPolicy

/** 候选类型的中文标签（V9PM）。 */
internal fun kindLabel(kind: String): String = when (kind) {
    "fact" -> "事实"
    "event" -> "事件"
    "emotion" -> "情绪"
    "preference" -> "偏好"
    "relationship_narrative" -> "关系叙事"
    "observation" -> "观察"
    "commitment" -> "承诺"
    else -> kind
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryReviewScreen(
    companionId: String,
    onNavigateBack: () -> Unit,
    viewModel: MemoryReviewViewModel = hiltViewModel()
) {
    LaunchedEffect(companionId) { viewModel.setCompanion(companionId) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier.auroraScreenBackground(LocalVisualTheme.current.tokens.backdrop.isDark),
        topBar = {
            V9PMTopBar(
                title = { Text("记忆确认", fontWeight = FontWeight.SemiBold) },
                onNavigateBack = onNavigateBack,
                modifier = Modifier.padding(top = 48.dp)
            )
        },
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) { padding ->
        when (val current = state) {
            MemoryReviewState.Loading -> Text(
                "正在加载…",
                modifier = Modifier
                    .padding(padding)
                    .navigationBarsPadding()
                    .padding(24.dp)
            )
            is MemoryReviewState.Error -> MemoryReviewInboxContent(
                companionId, current.previous, current.deferred, padding = padding, errorMessage = current.message,
                onAccept = viewModel::accept, onReject = viewModel::reject,
                onDefer = viewModel::defer, onRestore = viewModel::restore,
                onAcceptBatch = viewModel::acceptAll, onRejectBatch = viewModel::rejectAll,
                onDeferBatch = viewModel::deferAll
            )
            is MemoryReviewState.Content -> MemoryReviewInboxContent(
                companionId, current.reviews, current.deferred, padding = padding, busy = current.busy,
                onAccept = viewModel::accept, onReject = viewModel::reject,
                onDefer = viewModel::defer, onRestore = viewModel::restore,
                onAcceptBatch = viewModel::acceptAll, onRejectBatch = viewModel::rejectAll,
                onDeferBatch = viewModel::deferAll
            )
        }
    }
}

@Composable
internal fun MemoryReviewInboxContent(
    companionId: String,
    reviews: List<com.companion.cc.data.local.entity.MemoryReviewEntity>,
    deferred: List<com.companion.cc.data.local.entity.MemoryReviewEntity>,
    padding: PaddingValues = PaddingValues(),
    busy: Boolean = false,
    errorMessage: String? = null,
    onAccept: (com.companion.cc.data.local.entity.MemoryReviewEntity) -> Unit,
    onReject: (com.companion.cc.data.local.entity.MemoryReviewEntity) -> Unit,
    onDefer: (com.companion.cc.data.local.entity.MemoryReviewEntity) -> Unit,
    onRestore: (com.companion.cc.data.local.entity.MemoryReviewEntity) -> Unit,
    onAcceptBatch: (List<ReviewInboxGroup>) -> Unit,
    onRejectBatch: (List<ReviewInboxGroup>) -> Unit,
    onDeferBatch: (List<ReviewInboxGroup>) -> Unit,
    capturePreferences: @Composable () -> Unit = { MemoryCaptureControl(companionId) },
) {
    var advancedExpanded by remember(companionId) { mutableStateOf(false) }
    val first = reviews.firstOrNull()
    val (regularGroups, deliberateGroups) = remember(advancedExpanded, reviews) {
        if (!advancedExpanded || reviews.size < 2) emptyList<ReviewInboxGroup>() to emptyList()
        else ReviewInboxPolicy.group(reviews.subList(1, reviews.size)).partition { group ->
            group.items.all(ReviewInboxPolicy::isBatchable)
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding).navigationBarsPadding().testTag("memory-review-list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) {
        if (busy) item(key = "progress") {
            Text("正在处理记忆…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (errorMessage != null) item(key = "error") {
            Text("操作未完成：$errorMessage", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        if (first == null && deferred.isEmpty()) {
            item(key = "empty") { EmptyInbox(errorMessage) }
        } else if (first != null) {
            item(key = "question") {
                Text("要记住吗？", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
            }
            item(key = "current:${first.id}") {
                ReviewCard(ReviewInboxGroup("individual:${first.id}", listOf(first)), enabled = !busy,
                    onAccept = { onAccept(first) }, onReject = { onReject(first) }, onDefer = { onDefer(first) },
                    simple = true)
            }
        } else {
            val onlyDeferred = deferred.first()
            item(key = "deferred-current:${onlyDeferred.id}") {
                ReviewHeading("已延后，重新选择")
                DeferredReviewCard(onlyDeferred, enabled = !busy, onRestore = { onRestore(onlyDeferred) })
            }
        }
        item(key = "advanced-toggle") {
            V9PMActionButton(
                label = if (advancedExpanded) "收起更多选项" else "更多选项${if (reviews.size > 1) " · 还有 ${reviews.size - 1} 条" else ""}${if (deferred.isNotEmpty()) " · 已延后 ${deferred.size} 条" else ""}",
                icon = if (advancedExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                onClick = { advancedExpanded = !advancedExpanded }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
        }
        if (advancedExpanded) {
            item(key = "capture") { capturePreferences() }
            if (first != null) item(key = "defer-first:${first.id}") {
                V9PMActionButton("稍后处理这条", onClick = { onDefer(first) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            if (regularGroups.isNotEmpty()) {
                item(key = "regular-heading") { ReviewHeading("普通片段 · ${regularGroups.sumOf { it.items.size }} 条") }
                if (regularGroups.sumOf { it.items.size } > 1) item(key = "regular-batch") {
                    ReviewActions("全部记住", "全部不记", "全部稍后", enabled = !busy,
                        onAccept = { onAcceptBatch(regularGroups) },
                        onReject = { onRejectBatch(regularGroups) },
                        onDefer = { onDeferBatch(regularGroups) })
                }
                items(regularGroups, key = { it.key }) { group ->
                    ReviewCard(group, enabled = !busy,
                        onAccept = { onAcceptBatch(listOf(group)) }, onReject = { onRejectBatch(listOf(group)) },
                        onDefer = { onDeferBatch(listOf(group)) })
                }
            }
            if (deliberateGroups.isNotEmpty()) {
                item { ReviewHeading("需要单独确认 · ${deliberateGroups.size} 条") }
                items(deliberateGroups, key = { "check:${it.representative.id}" }) { group ->
                    val review = group.representative
                    ReviewCard(ReviewInboxGroup("individual:${review.id}", listOf(review)), enabled = !busy,
                        onAccept = { onAccept(review) }, onReject = { onReject(review) }, onDefer = { onDefer(review) })
                }
            }
            if (deferred.isNotEmpty()) {
                item { ReviewHeading("已延后 · ${deferred.size}") }
                items(deferred.drop(if (first == null) 1 else 0), key = { "deferred-${it.id}" }) { review ->
                    DeferredReviewCard(review, enabled = !busy, onRestore = { onRestore(review) })
                }
            }
        }
    }
}

@Composable
private fun DeferredReviewCard(
    review: com.companion.cc.data.local.entity.MemoryReviewEntity,
    enabled: Boolean,
    onRestore: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(review.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(review.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        V9PMActionButton(label = "重新选择", onClick = onRestore, icon = Icons.Default.Refresh,
            enabled = enabled, modifier = Modifier.fillMaxWidth())
        Divider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun EmptyInbox(errorMessage: String?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(if (errorMessage == null) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
            contentDescription = null, modifier = Modifier.size(48.dp),
            tint = if (errorMessage == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Text(if (errorMessage == null) "没有需要确认的记忆" else "暂时无法加载", style = MaterialTheme.typography.titleLarge)
        Text(errorMessage ?: "已保存的内容可以在记忆库查看和修改。", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ReviewHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
private fun ReviewCard(group: ReviewInboxGroup, enabled: Boolean, onAccept: () -> Unit, onReject: () -> Unit, onDefer: () -> Unit, simple: Boolean = false) {
    val review = group.representative
    val conflict = review.status == "conflict"
    CompactGlassSurface(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("memory-review-card-${review.id}"),
        borderOverride = if (conflict) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else null) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(buildString {
                append(kindLabel(review.kind))
                if (group.items.size > 1) append(" · ${group.items.size} 条相近片段")
                if (conflict) append(" · 新旧说法不一致")
            }, style = MaterialTheme.typography.labelLarge,
                color = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (conflict && review.resolutionNote.isNotBlank()) {
                Text(review.resolutionNote, style = MaterialTheme.typography.bodyMedium)
            }
            group.items.forEach { item ->
                if (item.title.isNotBlank() && !item.content.startsWith(item.title)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                }
                Text(item.content, style = MaterialTheme.typography.bodyLarge)
            }
            if (simple) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V9PMActionButton("不记", onReject, Modifier.weight(1f), enabled = enabled, destructive = true)
                    V9PMActionButton("记住", onAccept, Modifier.weight(1f), enabled = enabled)
                }
            } else ReviewActions(enabled = enabled, onAccept = onAccept, onReject = onReject, onDefer = onDefer)
        }
    }
}

@Composable
private fun ReviewActions(
    accept: String = "记住", reject: String = "不记", defer: String = "稍后",
    enabled: Boolean, onAccept: () -> Unit, onReject: () -> Unit, onDefer: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        V9PMActionButton(defer, onDefer, Modifier.weight(1f), enabled = enabled)
        V9PMActionButton(reject, onReject, Modifier.weight(1f), enabled = enabled, destructive = true)
        V9PMActionButton(accept, onAccept, Modifier.weight(1f), enabled = enabled)
    }
}
