package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.local.repository.MemoryCaptureSettings
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.ui.designsystem.ExpandableContent
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
class MemoryCaptureViewModel @Inject constructor(
    private val users: CurrentUserProvider,
    private val settings: MemoryCaptureSettings
) : ViewModel() {
    internal val account = users.userId
    internal fun observe(userId: String, characterId: String) = settings.observe(userId, characterId)

    internal var saving by mutableStateOf(false)
        private set
    internal var failedFor by mutableStateOf<Pair<String, String>?>(null)
        private set

    internal fun save(userId: String, characterId: String, preference: MemoryCapturePreference) {
        if (saving) return
        saving = true
        failedFor = null
        // A LazyColumn may dispose the editor immediately after the row collapses.
        viewModelScope.launch {
            try {
                if (users.requireUserId() == userId) settings.save(userId, characterId, preference)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failedFor = userId to characterId
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun MemoryCaptureControl(characterId: String, viewModel: MemoryCaptureViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle(initialValue = null)
    val userId = account ?: return
    key(userId, characterId) {
        val flow = remember { viewModel.observe(userId, characterId) }
        val current by flow.collectAsStateWithLifecycle(initialValue = null)
        val preference = current
        if (preference != null) {
            val ink = LocalVisualTheme.current.tokens.contentPrimary
            Divider(color = ink.copy(alpha = 0.09f), thickness = 0.5.dp)
            MemoryCapturePicker(preference, enabled = !viewModel.saving) { choice ->
                viewModel.save(userId, characterId, choice)
            }
            val failed = viewModel.failedFor
            if (failed != null && failed.first == userId && failed.second == characterId) {
                Text("偏好未保存，请重试", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun MemoryCapturePicker(
    preference: MemoryCapturePreference,
    enabled: Boolean = true,
    onChoose: (MemoryCapturePreference) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val tokens = LocalVisualTheme.current.tokens
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).tactileClickable(enabled, Role.Button) { expanded = !expanded }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Tune, null, Modifier.size(20.dp), tokens.contentPrimary)
        Column(Modifier.weight(1f)) {
            Text("记忆偏好", style = MaterialTheme.typography.bodyLarge, color = tokens.contentPrimary)
            Text(preference.label, style = MaterialTheme.typography.bodySmall, color = tokens.contentSecondary)
        }
        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            if (expanded) "收起记忆偏好" else "选择记忆偏好", tint = tokens.contentSecondary)
    }
    ExpandableContent(expanded) {
        MemoryCaptureOptions(preference, enabled && expanded) { option ->
            expanded = false
            if (option != preference) onChoose(option)
        }
    }
}

@Composable
private fun MemoryCaptureOptions(
    preference: MemoryCapturePreference,
    enabled: Boolean,
    onChoose: (MemoryCapturePreference) -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    Column(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 12.dp)) {
        Text("只影响这个角色的新记忆。敏感信息、冲突、纠错、承诺和关系变化仍需确认。",
            style = MaterialTheme.typography.bodySmall, color = tokens.contentSecondary)
        MemoryCapturePreference.entries.forEach { option ->
            val active = option == preference
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(active, enabled, Role.RadioButton) {
                onChoose(option)
            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = active, onClick = null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(option.label, style = MaterialTheme.typography.titleSmall, color = tokens.contentPrimary)
                    Text(when (option) {
                        MemoryCapturePreference.ASK_FIRST -> "先问你，点「记住」后才会保存。"
                        MemoryCapturePreference.AUTO_DAILY_PREFERENCES -> "有明确原话的日常喜好、事实和经历可直接入库。"
                        MemoryCapturePreference.SHARED_EXPERIENCES -> "只有明确的经历可自动入库，其他内容先问你。"
                        MemoryCapturePreference.LOW_DISTURBANCE -> "不自动保存。积累 5 条后才提醒，至少间隔 3 天。"
                    }, style = MaterialTheme.typography.bodySmall, color = tokens.contentSecondary)
                }
            }
        }
    }
}
