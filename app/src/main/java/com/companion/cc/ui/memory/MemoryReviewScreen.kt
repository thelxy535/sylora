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
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction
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
    val state by viewModel.state.collectAsState()

    Scaffold(
        modifier = Modifier.auroraScreenBackground(LocalVisualTheme.current.tokens.backdrop.isDark),
        topBar = {
            V9PMTopBar(
                title = { Text("记忆收件箱", fontWeight = FontWeight.SemiBold) },
                onNavigateBack = onNavigateBack,
                modifier = Modifier.padding(top = 44.dp)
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
            is MemoryReviewState.Error -> ReviewList(
                reviews = current.previous,
                deferred = emptyList(),
                padding = padding,
                viewModel = viewModel,
                errorMessage = current.message
            )
            is MemoryReviewState.Content -> ReviewList(
                reviews = current.reviews,
                deferred = current.deferred,
                padding = padding,
                viewModel = viewModel
            )
        }
    }
}

@Composable
private fun ReviewList(
    reviews: List<com.companion.cc.data.local.entity.MemoryReviewEntity>,
    deferred: List<com.companion.cc.data.local.entity.MemoryReviewEntity>,
    padding: PaddingValues,
    viewModel: MemoryReviewViewModel,
    errorMessage: String? = null
) {
    val groups = ReviewInboxPolicy.group(reviews)
    val regularGroups = groups.filter { group -> group.items.all(ReviewInboxPolicy::isBatchable) }
    val deliberateGroups = groups.filterNot { group -> group.items.all(ReviewInboxPolicy::isBatchable) }
    if (reviews.isEmpty() && deferred.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (errorMessage == null) {
                    Icons.Default.CheckCircle
                } else {
                    Icons.Default.ErrorOutline
                },
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = if (errorMessage == null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
            Text(
                text = if (errorMessage == null) "记忆收件箱是空的" else "暂时无法加载",
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = errorMessage ?: "之后有值得留下的片段，会在这里安静出现",
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorMessage == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) {
        if (errorMessage != null) {
            item {
                Text(
                    text = "操作未完成：$errorMessage",
                    modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Divider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        if (deliberateGroups.isNotEmpty()) {
            item { ReviewHeading("需要逐条确认 · ${deliberateGroups.size} 条") }
            items(deliberateGroups, key = { it.representative.id }) { group ->
                val review = group.items.single()
                ReviewCard(group, onAccept = { viewModel.accept(review) }, onReject = { viewModel.reject(review) },
                    onDefer = { viewModel.defer(review) })
            }
        }
        if (regularGroups.isNotEmpty()) {
            item { ReviewHeading("普通片段 · ${regularGroups.sumOf { it.items.size }} 条") }
            if (regularGroups.size > 1) item {
                ReviewActions("全部保留", "全部拒绝", "全部稍后",
                    onAccept = { viewModel.acceptAll(regularGroups) }, onReject = { viewModel.rejectAll(regularGroups) },
                    onDefer = { viewModel.deferAll(regularGroups) })
            }
            items(regularGroups, key = { it.key }) { group ->
                ReviewCard(group, onAccept = { viewModel.acceptGroup(group) }, onReject = { viewModel.rejectGroup(group) },
                    onDefer = { viewModel.deferGroup(group) })
            }
        }

        if (deferred.isNotEmpty()) {
            item {
                Text(
                    text = "已延后 · ${deferred.size}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)
                )
            }
            items(deferred, key = { "deferred-${it.id}" }) { review ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = review.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        review.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    V9PMActionButton(
                        label = "恢复待审核",
                        icon = Icons.Default.Refresh,
                        onClick = rememberTactileAction { viewModel.restore(review) },
                        modifier = Modifier.fillMaxWidth(),
                        height = 40.dp
                    )
                    Divider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun ReviewHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
private fun ReviewCard(group: ReviewInboxGroup, onAccept: () -> Unit, onReject: () -> Unit, onDefer: () -> Unit) {
    val review = group.representative
    val conflict = review.status == "conflict"
    CompactGlassSurface(Modifier.fillMaxWidth().padding(vertical = 6.dp),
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
            ReviewActions(onAccept = onAccept, onReject = onReject, onDefer = onDefer)
        }
    }
}

@Composable
private fun ReviewActions(
    accept: String = "接受", reject: String = "拒绝", defer: String = "稍后",
    onAccept: () -> Unit, onReject: () -> Unit, onDefer: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        V9PMActionButton(defer, rememberTactileAction(gesture = TactileGesture.CANCEL) { onDefer() }, Modifier.weight(1f))
        V9PMActionButton(reject, rememberTactileAction(gesture = TactileGesture.DESTRUCTIVE_CONFIRM) { onReject() },
            Modifier.weight(1f), destructive = true)
        V9PMActionButton(accept, rememberTactileAction { onAccept() }, Modifier.weight(1f), selected = true)
    }
}
