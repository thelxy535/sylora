package com.companion.cc.ui.settings

import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.ModelDownloads
import com.companion.cc.data.remote.vision.SelfHostedVisionProvider
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.manager.AIProviderManager
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.domain.model.BackdropTarget
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.repository.LocalModelException
import com.companion.cc.domain.repository.LocalModelRepository
import com.companion.cc.domain.model.VisionServiceMode
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import com.companion.cc.ui.onboarding.PresetState
import com.companion.cc.ui.theme.TactileIntensityPreference
import com.companion.cc.ui.theme.VisualEffectsPreference
import com.companion.cc.util.ErrorMessageHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class ModelLibrary(val activeId: String?, val models: List<LocalModel>) {
    val cloud: Boolean get() = activeId == null
    val active: LocalModel? get() = models.find { it.id == activeId }
}

internal sealed interface LibraryTask {
    data class Copying(val bytes: Long, val total: Long?) : LibraryTask
    object Saving : LibraryTask
    data class Notice(val message: String, val error: Boolean = false) : LibraryTask
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsManager: SettingsManager,
    private val localModels: LocalModelRepository,
    private val providerManager: AIProviderManager,
    private val streamSendMessageUseCase: StreamSendMessageUseCase,
    private val selfHostedVisionProvider: SelfHostedVisionProvider,
    private val visualCustomizationManager: VisualCustomizationManager,
    internal val downloads: ModelDownloads
) : ViewModel() {

    val apiKey = settingsManager.apiKeyFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        null
    )

    val baseUrl = settingsManager.baseUrlFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "https://api.siliconflow.cn/v1"
    )

    val model = settingsManager.modelFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "deepseek-ai/DeepSeek-V3"
    )

    val themeMode = settingsManager.themeModeFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "dark"
    )

    val materialStyle = settingsManager.materialStyleFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "GLASS"
    )

    val fontSize = settingsManager.fontSizeFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "medium"
    )

    val notificationsEnabled = settingsManager.notificationsEnabledFlow.stateIn(
        viewModelScope,
        kotlinx.coroutines.flow.SharingStarted.Eagerly,
        true
    )

    val quietHoursStart = settingsManager.quietHoursStartFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        22
    )

    val quietHoursEnd = settingsManager.quietHoursEndFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        8
    )

    val tactileIntensity = settingsManager.tactileIntensityFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        TactileIntensityPreference.SYSTEM
    )

    val visualCustomization = visualCustomizationManager.customizationFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        VisualCustomization.default()
    )

    private val _visualCustomizationMessage = MutableStateFlow<String?>(null)
    val visualCustomizationMessage: StateFlow<String?> = _visualCustomizationMessage

    val userAvatar = settingsManager.userAvatarFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        null
    )

    // AI 伴侣头像（默认获取小璨的）
    val xiaoChanAvatar = settingsManager.getCompanionAvatarFlow("xiaocan").stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        null
    )

    val museAvatar = settingsManager.getCompanionAvatarFlow("muse").stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        null
    )

    private val _currentProvider = MutableStateFlow<AIProvider?>(null)
    val currentProvider: StateFlow<AIProvider?> = _currentProvider

    private val _availableModels = MutableStateFlow<List<String>>(emptyList())
    val availableModels: StateFlow<List<String>> = _availableModels

    private val _validationMessage = MutableStateFlow<String?>(null)
    val validationMessage: StateFlow<String?> = _validationMessage

    private val _isValidating = MutableStateFlow(false)
    val isValidating: StateFlow<Boolean> = _isValidating

    private val _visionApiKeySaved = MutableStateFlow(false)
    val visionApiKeySaved: StateFlow<Boolean> = _visionApiKeySaved

    val visionServiceMode = settingsManager.visionServiceModeFlow
        .map(VisionServiceMode::fromStoredValue)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VisionServiceMode.GEMINI)

    val isSelfHostedVisionPaired = settingsManager.selfHostedDeviceTokenFlow
        .map { !it.isNullOrBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _isPairingSelfHostedVision = MutableStateFlow(false)
    val isPairingSelfHostedVision: StateFlow<Boolean> = _isPairingSelfHostedVision

    private val _selfHostedVisionMessage = MutableStateFlow<String?>(null)
    val selfHostedVisionMessage: StateFlow<String?> = _selfHostedVisionMessage

    private val _libraryTask = MutableStateFlow<LibraryTask?>(null)
    internal val libraryTask = _libraryTask.asStateFlow()
    private var libraryJob: Job? = null

    // null while loading is not the same as a confirmed cloud preference.
    internal val modelLibrary: StateFlow<ModelLibrary?> = combine(
        settingsManager.localModelIdFlow,
        localModels.observeModels()
    ) { id, models ->
        ModelLibrary(id, models)
    }.catch { error ->
        if (error !is IOException && error !is SQLiteException) throw error
        _libraryTask.value = LibraryTask.Notice("无法读取模型库，请重新打开设置。", error = true)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            // Opening settings or the guide must not send a saved key to /models.
            modelLibrary.filterNotNull().map { it.cloud }.distinctUntilChanged().drop(1).collectLatest { cloud ->
                if (cloud) loadCloudModels() else {
                    _currentProvider.value = null
                    _availableModels.value = emptyList()
                }
            }
        }
    }

    private val _loadingModels = MutableStateFlow(false)
    internal val loadingModels = _loadingModels.asStateFlow()

    internal suspend fun loadCloudModels() {
        if (_loadingModels.value || settingsManager.localModelIdFlow.first() != null) return
        _loadingModels.value = true
        try {
            val config = providerManager.getCurrentConfig()
            if (settingsManager.localModelIdFlow.first() != null) return
            _currentProvider.value = config?.provider
            _availableModels.value = config?.availableModels.orEmpty()
        } finally {
            _loadingModels.value = false
        }
    }

    private val _preset = MutableStateFlow(PresetState.READY)
    internal val preset = _preset.asStateFlow()

    internal fun clearPresetFeedback() {
        if (_preset.value != PresetState.SAVING) _preset.value = PresetState.READY
    }

    internal fun applySafePreset() {
        if (_preset.value == PresetState.SAVING) return
        _preset.value = PresetState.SAVING
        viewModelScope.launch {
            _preset.value = try {
                settingsManager.saveNotificationsEnabled(false)
                settingsManager.setSimpleMaterial(true)
                visualCustomizationManager.update { it.copy(effectsPreference = VisualEffectsPreference.REDUCED) }
                PresetState.SAVED
            } catch (_: IOException) {
                PresetState.FAILED
            }
        }
    }

    fun importLocalModel(uri: Uri) {
        runLibraryTask(LibraryTask.Copying(0, null)) {
            val imported = localModels.importModel(uri) { copied, total ->
                _libraryTask.value = LibraryTask.Copying(copied, total)
            }
            if (settingsManager.localModelIdFlow.first() == imported.id) "已恢复当前模型。"
            else "导入完成。选择下方模型即可启用，当前模式未改变。"
        }
    }

    fun reportModelPickerUnavailable() {
        _libraryTask.value = LibraryTask.Notice("找不到文件选择器，请启用系统文件应用。", error = true)
    }

    fun cancelModelImport() {
        if (_libraryTask.value is LibraryTask.Copying) libraryJob?.cancel()
    }

    fun selectLocalModel(id: String?) {
        runLibraryTask(LibraryTask.Saving) {
            settingsManager.selectLocalModel(id)
            if (id == null) "已切换到云端，请检查 API 与连接。" else "已启用本地模型，下次对话时加载。"
        }
    }

    fun setLocalContextSize(id: String, contextSize: Int) {
        runLibraryTask(LibraryTask.Saving) {
            localModels.setContextSize(id, contextSize)
            "已保存 $contextSize 词元。下次使用此模型时生效，不影响正在生成的回复。"
        }
    }

    fun deleteLocalModel(id: String) {
        runLibraryTask(LibraryTask.Saving) {
            localModels.deleteModel(id)
            "已删除应用内副本，原文件未改变。"
        }
    }

    private fun runLibraryTask(initial: LibraryTask, operation: suspend () -> String) {
        if (libraryJob?.isCompleted == false) return
        _libraryTask.value = initial
        libraryJob = viewModelScope.launch {
            _libraryTask.value = try {
                LibraryTask.Notice(operation())
            } catch (cancelled: CancellationException) {
                _libraryTask.value = LibraryTask.Notice("已停止导入。")
                throw cancelled
            } catch (error: LocalModelException) {
                LibraryTask.Notice(error.message.orEmpty(), error = true)
            } catch (_: SecurityException) {
                LibraryTask.Notice("无法访问该文件，请重新授权或选择其他文件。", error = true)
            } catch (_: IllegalArgumentException) {
                LibraryTask.Notice("文件提供方不支持读取，请先将模型保存到设备。", error = true)
            } catch (_: IOException) {
                LibraryTask.Notice("读写失败，请检查文件和剩余存储空间。", error = true)
            } catch (_: SQLiteException) {
                LibraryTask.Notice("模型库更新失败，请检查剩余存储空间。", error = true)
            }
        }
    }

    /**
     * 验证并配置API密钥
     */
    fun validateAndConfigureApiKey(apiKey: String, customBaseUrl: String? = null) {
        viewModelScope.launch {
            if (settingsManager.localModelIdFlow.first() != null) return@launch
            _isValidating.value = true
            _validationMessage.value = null

            android.util.Log.d("SettingsViewModel", "开始验证 API Key")
            android.util.Log.d("SettingsViewModel", "API Key 长度: ${apiKey.length}")
            android.util.Log.d("SettingsViewModel", "自定义 Base URL: $customBaseUrl")

            try {
                val result = providerManager.detectAndConfigureProvider(apiKey, customBaseUrl)

                result.onSuccess { config ->
                    android.util.Log.d("EnhancedSettingsViewModel", "配置成功")
                    android.util.Log.d("EnhancedSettingsViewModel", "供应商: ${config.provider.displayName}")
                    android.util.Log.d("EnhancedSettingsViewModel", "Base URL: ${config.baseUrl}")
                    android.util.Log.d("EnhancedSettingsViewModel", "可用模型数量: ${config.availableModels.size}")
                    android.util.Log.d("EnhancedSettingsViewModel", "模型列表: ${config.availableModels.joinToString()}")

                    _currentProvider.value = config.provider
                    _availableModels.value = config.availableModels
                    _validationMessage.value = "✅ 已识别：${config.provider.displayName}\n可用模型：${config.availableModels.size}个"
                }.onFailure { error ->
                    android.util.Log.e("EnhancedSettingsViewModel", "配置失败", error)
                    _validationMessage.value = "❌ ${error.message}"
                }
            } catch (e: Exception) {
                android.util.Log.e("EnhancedSettingsViewModel", "异常", e)
                _validationMessage.value = "❌ 配置失败：${e.message}"
            } finally {
                _isValidating.value = false
            }
        }
    }

    /**
     * 切换模型
     */
    fun switchModel(modelName: String) {
        viewModelScope.launch {
            if (settingsManager.localModelIdFlow.first() != null) return@launch
            providerManager.switchModel(modelName).onFailure { error ->
                _validationMessage.value = "❌ ${error.message}"
            }
        }
    }

    /**
     * 保存视觉 API Key（用于图片理解）
     */
    fun saveVisionApiKey(visionApiKey: String) {
        viewModelScope.launch {
            try {
                settingsManager.saveVisionApiKey(visionApiKey)
                _visionApiKeySaved.value = true
                android.util.Log.d("SettingsViewModel", "视觉 API Key 已保存")

                // 3秒后重置状态
                kotlinx.coroutines.delay(3000)
                _visionApiKeySaved.value = false
            } catch (error: Exception) {
                _visionApiKeySaved.value = false
                _validationMessage.value = "❌ 视觉 API Key 保存失败：${error.message}"
            }
        }
    }

    fun selectVisionService(mode: VisionServiceMode) {
        viewModelScope.launch {
            settingsManager.saveVisionServiceMode(mode.name)
            _selfHostedVisionMessage.value = when (mode) {
                VisionServiceMode.GEMINI -> null
                VisionServiceMode.SELF_HOSTED -> if (isSelfHostedVisionPaired.value) {
                    "已选择我的视觉服务器"
                } else {
                    "请输入一次性配对码以连接我的视觉服务器"
                }
            }
        }
    }

    fun pairSelfHostedVision(pairingCode: String) {
        viewModelScope.launch {
            if (settingsManager.localModelIdFlow.first() != null) return@launch
            _isPairingSelfHostedVision.value = true
            _selfHostedVisionMessage.value = null
            selfHostedVisionProvider.pair(pairingCode)
                .onSuccess {
                    _selfHostedVisionMessage.value = "已连接到我的视觉服务器"
                }
                .onFailure { error ->
                    _selfHostedVisionMessage.value = error.message ?: "配对失败，请检查配对码和网络"
                }
            _isPairingSelfHostedVision.value = false
        }
    }

    fun unpairSelfHostedVision() {
        viewModelScope.launch {
            selfHostedVisionProvider.clearPairing()
            if (visionServiceMode.value == VisionServiceMode.SELF_HOSTED) {
                settingsManager.saveVisionServiceMode(VisionServiceMode.GEMINI.name)
            }
            _selfHostedVisionMessage.value = "已取消我的视觉服务器配对"
        }
    }

    /**
     * 手动设置供应商
     */
    fun setCustomProvider(provider: AIProvider, apiKey: String, baseUrl: String) {
        viewModelScope.launch {
            try {
                settingsManager.saveApiKey(apiKey)
                settingsManager.saveBaseUrl(baseUrl)
                _currentProvider.value = provider
                _availableModels.value = provider.models

                if (provider.models.isNotEmpty()) {
                    settingsManager.saveModel(provider.models.first())
                }
            } catch (error: Exception) {
                _validationMessage.value = "❌ 配置保存失败：${error.message}"
            }
        }
    }

    /**
     * 获取所有支持的供应商
     */
    fun getAllProviders(): List<AIProvider> {
        return providerManager.getAllProviders()
    }

    /**
     * 测试当前API配置（简单ping测试）
     */
    fun testConnection() {
        viewModelScope.launch {
            if (settingsManager.localModelIdFlow.first() != null) return@launch
            _isValidating.value = true
            _validationMessage.value = "⏳ 正在测试连接..."

            try {
                val currentApiKey = apiKey.value
                val currentBaseUrl = baseUrl.value
                val currentModel = model.value

                if (currentApiKey.isNullOrBlank()) {
                    _validationMessage.value = "❌ 请先配置API Key"
                    _isValidating.value = false
                    return@launch
                }

                if (currentBaseUrl.isNullOrBlank()) {
                    _validationMessage.value = "❌ 请先配置Base URL"
                    _isValidating.value = false
                    return@launch
                }

                // 使用StreamSendMessageUseCase进行简单的ping测试
                val testMessages = listOf(
                    mapOf("role" to "user", "content" to "test")
                )

                var receivedResponse = false
                streamSendMessageUseCase(
                    systemPrompt = "You are a test assistant.",
                    conversationHistory = testMessages,
                    apiParams = ApiParameters(
                        maxTokens = 10,
                        temperature = 0.7,
                        topP = 0.9,
                        frequencyPenalty = 0.0,
                        presencePenalty = 0.0
                    )
                ).catch { e ->
                    // 使用友好的错误消息
                    val friendlyMessage = ErrorMessageHelper.getFriendlyMessage(e)
                    val suggestion = ErrorMessageHelper.getSuggestion(e)

                    _validationMessage.value = if (suggestion != null) {
                        "❌ $friendlyMessage\n\n$suggestion"
                    } else {
                        "❌ $friendlyMessage"
                    }
                }.collect { content ->
                    // 只要收到任何响应就算成功
                    if (!receivedResponse) {
                        receivedResponse = true
                        _validationMessage.value = "✅ 连接成功！\n模型：$currentModel\n响应正常"
                    }
                }

                // 如果没有收到响应
                if (!receivedResponse && _validationMessage.value == "⏳ 正在测试连接...") {
                    _validationMessage.value = "❌ 未收到响应，请检查配置"
                }
            } catch (e: Exception) {
                val friendlyMessage = ErrorMessageHelper.getFriendlyMessage(e)
                _validationMessage.value = "❌ $friendlyMessage"
            } finally {
                _isValidating.value = false
            }
        }
    }

    fun saveThemeMode(mode: String) {
        viewModelScope.launch {
            settingsManager.saveThemeMode(mode)
            android.util.Log.d("SettingsViewModel", "主题模式已保存: $mode")
        }
    }

    fun setSimpleMaterial(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setSimpleMaterial(enabled) }
    }

    fun saveMaterialStyle(style: String) {
        viewModelScope.launch {
            settingsManager.saveMaterialStyle(style)
        }
    }

    fun saveFontSize(size: String) {
        viewModelScope.launch {
            settingsManager.saveFontSize(size)
            android.util.Log.d("SettingsViewModel", "字体大小已保存: $size")
        }
    }

    fun saveNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.saveNotificationsEnabled(enabled)
        }
    }

    fun saveQuietHours(startHour: Int, endHour: Int) {
        viewModelScope.launch {
            settingsManager.saveQuietHours(startHour, endHour)
        }
    }

    fun saveTactileIntensity(preference: TactileIntensityPreference) {
        viewModelScope.launch {
            settingsManager.saveTactileIntensity(preference)
        }
    }

    private val _backdropBusy = MutableStateFlow(false)
    internal val backdropBusy = _backdropBusy.asStateFlow()

    fun selectVisualBackdrop(target: BackdropTarget, source: Uri) = changeBackdrop("背景已更新") {
        visualCustomizationManager.replaceBackdrop(target, source)
    }

    fun clearVisualBackdrop(target: BackdropTarget) = changeBackdrop("已恢复主题背景") {
        visualCustomizationManager.clearBackdrop(target)
    }

    private fun changeBackdrop(success: String, action: suspend () -> Unit) {
        if (_backdropBusy.value) return
        _backdropBusy.value = true
        _visualCustomizationMessage.value = null
        viewModelScope.launch {
            try {
                action()
                _visualCustomizationMessage.value = success
            } catch (error: IllegalArgumentException) {
                _visualCustomizationMessage.value = error.message ?: "无法使用这张背景图片"
            } catch (_: SecurityException) {
                _visualCustomizationMessage.value = "无权读取这张图片，请重新选择"
            } catch (_: IOException) {
                _visualCustomizationMessage.value = "无法读写背景，请检查文件和可用空间"
            } catch (error: IllegalStateException) {
                if (error is CancellationException) throw error
                _visualCustomizationMessage.value = "背景保存失败，请重试"
            } finally {
                _backdropBusy.value = false
            }
        }
    }

    internal fun reportBackdropPickerUnavailable() {
        _visualCustomizationMessage.value = "无法打开图片选择器，请检查系统相册或文件应用"
    }

    fun saveVisualAccent(accentHex: String?) {
        viewModelScope.launch {
            visualCustomizationManager.update { it.copy(accentHex = accentHex?.trim()?.ifEmpty { null }) }
        }
    }

    fun saveVisualEffectsPreference(preference: VisualEffectsPreference) {
        viewModelScope.launch {
            visualCustomizationManager.update { it.copy(effectsPreference = preference) }
        }
    }

    fun saveGlassOpacity(opacity: Float) {
        viewModelScope.launch {
            visualCustomizationManager.update { it.copy(glassOpacity = opacity.coerceIn(0.28f, 0.88f)) }
        }
    }

    fun resetVisualCustomization() = changeBackdrop("外观已恢复默认") {
        visualCustomizationManager.reset()
    }

    internal fun restoreAppearance() {
        viewModelScope.launch {
            visualCustomizationManager.update { VisualCustomization(backdrops = it.backdrops) }
            settingsManager.saveThemeMode("dark")
            settingsManager.saveMaterialStyle("GLASS")
            settingsManager.saveFontSize("medium")
        }
    }

    fun saveBackdropAppearance(
        target: BackdropTarget,
        imageOpacity: Float,
        scrimOpacity: Float
    ) {
        viewModelScope.launch {
            visualCustomizationManager.update { current ->
                val changed = current.backdropFor(target).copy(
                    imageOpacity = imageOpacity.coerceIn(0f, 1f),
                    scrimOpacity = scrimOpacity.coerceIn(0f, 1f)
                )
                current.copy(backdrops = current.backdrops + (target to changed))
            }
        }
    }

    // ==================== 头像管理 ====================

    fun saveUserAvatar(avatarUrl: String?) {
        viewModelScope.launch {
            settingsManager.saveUserAvatar(avatarUrl)
            android.util.Log.d("SettingsViewModel", "用户头像已保存")
        }
    }

    fun saveCompanionAvatar(companionId: String, avatarUrl: String?) {
        viewModelScope.launch {
            settingsManager.saveCompanionAvatar(settingsManager.getOrCreateUserId(), companionId, avatarUrl)
            android.util.Log.d("SettingsViewModel", "伴侣 $companionId 头像已保存")
        }
    }
}
