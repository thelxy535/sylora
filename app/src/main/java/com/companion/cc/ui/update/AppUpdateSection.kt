package com.companion.cc.ui.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.companion.cc.BuildConfig
import com.companion.cc.domain.update.AppRelease
import com.companion.cc.domain.update.RELEASES
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.SwitchTrack
import com.companion.cc.ui.theme.GlassAlertDialog

// The home notice and the nested settings destination must observe the same preferences and job.
@Composable
private fun updateModel(): UpdateViewModel =
    hiltViewModel(checkNotNull(LocalView.current.findViewTreeViewModelStoreOwner()))

@Composable
internal fun AppUpdateSection() {
    val model = updateModel()
    UtilitySection("软件更新 · ${BuildConfig.VERSION_NAME}") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UpdateSwitch("包含测试版", model.previews, !model.busy, model::setChannel)
            UpdateSwitch("自动检查更新", model.automatic, true, model::setAuto)
            val localModel by model.localModel.collectAsStateWithLifecycle(initialValue = null)
            Text(
                if (localModel != null) "本机模式下暂停自动检查。手动检查会连接 GitHub。"
                else "开启后进入消息页时向 GitHub 查询版本，每 24 小时最多一次。不会自动下载或安装。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = { model.check(false) }, enabled = !model.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("检查更新")
            }
            model.release?.let { release ->
                Text("发现新版本 ${release.tag}", style = MaterialTheme.typography.titleMedium)
                ReleaseDetails(release, model)
                TextButton(onClick = { model.dismiss(true) }, enabled = !model.busy) { Text("忽略这个版本") }
            }
            if (model.status.isNotBlank()) Text(model.status)
            if (model.release == null) ReleaseLink(RELEASES)
        }
    }
}

@Composable
private fun UpdateSwitch(label: String, value: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = value, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        SwitchTrack(value, enabled)
    }
}

@Composable
internal fun HomeUpdateNotice() {
    val model = updateModel()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.check(silent = true) }
    }
    val release = model.release ?: return
    if (!model.notice) return
    GlassAlertDialog(
        onDismissRequest = { if (!model.busy) model.dismiss(false) },
        title = { Text("弦曜 ${release.tag} 可更新") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReleaseDetails(release, model)
                if (model.status.isNotBlank()) Text(model.status)
            }
        },
        dismissButton = {
            TextButton(onClick = { model.dismiss(true) }, enabled = !model.busy) { Text("忽略此版") }
        },
        confirmButton = {
            TextButton(onClick = { model.dismiss(false) }, enabled = !model.busy) { Text("关闭") }
        }
    )
}

@Composable
private fun ReleaseDetails(release: AppRelease, model: UpdateViewModel) {
    val context = LocalContext.current
    val progress by model.progress.collectAsState()
    if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodyMedium)
    when {
        BuildConfig.DEBUG -> Text("旧体验版与签名版不能覆盖安装。请先在旧版导出备份，再从发布页并排安装新版、导入并核对资料。不要先卸载旧版。")
        progress != null -> {
            LinearProgressIndicator(progress = (progress ?: 0) / 100f, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = model::cancelDownload) { Text("取消下载 · $progress%") }
        }
        model.downloaded -> Button(onClick = { model.install { context.startActivity(it) } }, enabled = !model.busy) {
            Text("备份并安装")
        }
        else -> Button(onClick = model::download, enabled = !model.busy) {
            Text("下载更新 · %.1f MiB".format(release.size / 1048576.0))
        }
    }
    ReleaseLink("$RELEASES/tag/${release.tag}")
}

@Composable
private fun ReleaseLink(url: String) {
    val context = LocalContext.current
    TextButton(onClick = {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "未找到可用浏览器", Toast.LENGTH_SHORT).show()
        }
    }) { Text("在 GitHub 查看发布说明") }
}
