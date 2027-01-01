package com.companion.cc.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Both chat timelines use reverse layout. Capture proximity before inserted keys move the anchor. */
@Composable
internal fun LazyListState.followConversation(
    latestId: String?, mine: Boolean, leadingRow: String?, immersive: Boolean = false, focusIndex: Int? = null
): Boolean {
    val threshold = with(LocalDensity.current) { 36.dp.roundToPx() }
    val near by remember(this, threshold) {
        derivedStateOf { firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset <= threshold }
    }
    val follow = near
    var lastId by remember(this) { mutableStateOf(latestId) }
    var left by remember(this) { mutableStateOf(false) }
    var focused by remember(this) { mutableStateOf(false) }
    LaunchedEffect(this, focusIndex, immersive, latestId, leadingRow) {
        when {
            focusIndex != null -> {
                focused = true
                if (focusIndex >= 0) scrollToItem(focusIndex)
            }
            immersive -> left = true
            else -> {
                val changed = latestId != lastId
                val jump = focused || changed && (left || mine) || !left && follow && !isScrollInProgress
                lastId = latestId
                left = false
                focused = false
                if (jump) scrollToItem(0)
            }
        }
    }
    return !near || focusIndex != null
}

@Composable
internal fun ReturnToLatest(list: LazyListState, exitHistory: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (exitHistory != null) "历史消息" else "正在查看较早消息", Modifier.weight(1f), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { if (exitHistory != null) exitHistory() else scope.launch { list.scrollToItem(0) } }) {
            Text("回到最新")
        }
    }
}
