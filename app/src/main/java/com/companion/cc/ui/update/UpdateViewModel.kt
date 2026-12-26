package com.companion.cc.ui.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.BuildConfig
import com.companion.cc.data.backup.UpgradeBackup
import com.companion.cc.data.backup.BackupException
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.update.GithubUpdates
import com.companion.cc.data.update.UpdateRejected
import com.companion.cc.domain.update.AppRelease
import com.companion.cc.domain.update.shouldCheck
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Provider

@HiltViewModel
internal class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updates: GithubUpdates,
    settings: SettingsManager,
    private val backup: Provider<UpgradeBackup>
) : ViewModel() {
    private val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    val localModel = settings.localModelIdFlow
    var automatic by mutableStateOf(prefs.getBoolean("automatic", false))
        private set
    var previews by mutableStateOf(prefs.getBoolean("previews", '-' in BuildConfig.VERSION_NAME))
        private set
    var release by mutableStateOf<AppRelease?>(null)
        private set
    var notice by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var downloaded by mutableStateOf(false)
        private set
    val progress = MutableStateFlow<Int?>(null)
    private var operation: Job? = null
    private var checkingAutomatically = false

    fun setAuto(enabled: Boolean) {
        automatic = enabled
        prefs.edit().putBoolean("automatic", enabled).apply()
        if (!enabled) {
            notice = false
            if (checkingAutomatically) operation?.cancel()
        }
    }

    fun setChannel(includePreviews: Boolean) {
        if (busy || includePreviews == previews) return
        previews = includePreviews
        prefs.edit().putBoolean("previews", previews).remove("last_check").apply()
        release = null
        downloaded = false
        status = ""
        notice = false
    }

    fun dismiss(ignore: Boolean) {
        notice = false
        if (ignore) {
            prefs.edit().putString("ignored", release?.tag).apply()
            status = "已忽略此版本，手动检查仍可查看。"
            release = null
            downloaded = false
        }
    }

    fun check(silent: Boolean) {
        if (busy) return
        val now = System.currentTimeMillis()
        if (silent && !shouldCheck(automatic, prefs.getLong("last_check", 0), now)) return
        checkingAutomatically = silent
        runOperation("正在检查版本…") {
            if (silent && localModel.first() != null) {
                status = ""
                return@runOperation
            }
            prefs.edit().putLong("last_check", now).apply()
            val found = if (!silent) updates.latest(previews) else coroutineScope {
                val watcher = launch {
                    localModel.collect { if (it != null) this@coroutineScope.cancel() }
                }
                try {
                    updates.latest(previews)
                } finally {
                    watcher.cancel()
                }
            }
            if (silent && !automatic) return@runOperation
            val ignored = silent && found?.tag == prefs.getString("ignored", null)
            if (found != release) downloaded = false
            release = found.takeUnless { ignored }
            notice = silent && release != null && automatic
            status = if (found == null) "当前渠道暂无可用更新。" else ""
        }
    }

    fun download() {
        val target = release ?: return
        runOperation("正在下载…") {
            progress.value = 0
            updates.download(target) { progress.value = it }
            downloaded = true
            status = "已核对安装包、版本和签名。安装前会先在本机备份数据。"
        }
    }

    fun cancelDownload() {
        if (progress.value != null) operation?.cancel()
    }

    fun install(launch: (Intent) -> Unit) {
        val target = release ?: return
        if (!downloaded) return
        runOperation("正在复核安装包…") {
            if (!context.packageManager.canRequestPackageInstalls()) {
                launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                status = "如同意从弦曜安装更新，请授权后返回，再点「备份并安装」。"
                return@runOperation
            }
            val intent = try {
                updates.installer(target)
            } catch (e: IOException) {
                downloaded = false
                throw e
            }
            status = "正在备份，完成后交由系统确认…"
            try {
                withContext(Dispatchers.IO) { backup.get().save() }
            } catch (e: BackupException) {
                throw UpdateRejected("备份未完成，已暂停安装。请检查存储空间和数据备份设置后重试。")
            }
            launch(intent)
            status = "已备份。请在系统安装器中确认更新。"
        }
    }

    private fun runOperation(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = message
        operation = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                action()
            } catch (e: CancellationException) {
                status = "已取消。"
                throw e
            } catch (e: UpdateRejected) {
                status = e.reason
            } catch (e: ActivityNotFoundException) {
                status = "系统安装器不可用，请从项目发布页手动安装。"
            } catch (e: SecurityException) {
                status = "系统未允许此操作，请检查安装权限。"
            } catch (e: IOException) {
                status = "更新请求失败，请检查网络或可用空间后重试。"
            } catch (e: IllegalArgumentException) {
                status = "无法识别更新信息，请查看项目发布页。"
            } finally {
                checkingAutomatically = false
                progress.value = null
                busy = false
            }
        }
    }
}
