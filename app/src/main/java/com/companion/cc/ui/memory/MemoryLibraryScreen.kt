package com.companion.cc.ui.memory

import com.companion.cc.ui.designsystem.auroraScreenBackground
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.CompactGlassSurface
import androidx.compose.material3.FilterChip
import com.companion.cc.ui.components.V9PMTextField
import com.companion.cc.ui.components.V9PMTopBar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.hilt.navigation.compose.hiltViewModel
import com.companion.cc.data.local.entity.MemoryNodeEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryLibraryScreen(
    companionId: String,
    onNavigateBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    viewModel: MemoryLibraryViewModel = hiltViewModel()
) {
    LaunchedEffect(companionId) { viewModel.setCompanion(companionId) }
    val nodes by viewModel.nodes.collectAsState()
    val query by viewModel.queryText.collectAsState()
    val selectedStatus by viewModel.selectedStatus.collectAsState()
    Scaffold(
        modifier = Modifier.auroraScreenBackground(LocalVisualTheme.current.tokens.backdrop.isDark),
        topBar = {
            V9PMTopBar(
                title = { Text("记忆库", fontWeight = FontWeight.SemiBold) },
                onNavigateBack = onNavigateBack,
                modifier = Modifier.padding(top = 44.dp)
            )
        },
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            V9PMTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                placeholder = "搜索正式记忆",
                leadingIcon = Icons.Default.Search
            )
            LazyRow(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(memoryFilters, key = { it.second }) { (label, status) ->
                    FilterChip(selected = selectedStatus == status, onClick = { viewModel.setStatus(status) },
                        label = { Text(label) })
                }
            }
            LazyColumn(contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (nodes.isEmpty()) item {
                    Text(if (query.isBlank()) "这个分类下还没有记忆" else "没有找到匹配的记忆",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                items(nodes, key = { it.id }) { node -> MemoryNodeRow(node, onClick = { onOpenDetail(node.id) }) }
            }
        }
    }
}

private val memoryFilters = listOf("正常" to "active", "已禁止召回" to "do_not_recall", "已删除" to "deleted")

@Composable
private fun MemoryNodeRow(node: MemoryNodeEntity, onClick: () -> Unit) {
    CompactGlassSurface(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (node.title != node.content) Text(node.title, style = MaterialTheme.typography.titleMedium)
            Text(node.content, style = MaterialTheme.typography.bodyLarge)
            Text("${kindLabel(node.kind)} · 可信度 ${(node.confidence * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
