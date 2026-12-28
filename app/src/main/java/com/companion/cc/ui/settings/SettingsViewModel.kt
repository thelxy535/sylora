package com.companion.cc.ui.settings

import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.ModelDownloads
import com.companion.cc.data.remote.vision.SelfHostedVisionProvider
import com.companion.cc.data.remote.vision.normalizeGatewayBaseUrl
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.manager.AIProviderManager
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.model.StreamHttpException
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
import com.google.gson.JsonParseException
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class ApiFeedback(val text: String, val success: Boolean)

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

    private val _availableModels = MutableStateFlow<List<String>>(emptyList())
    val availableModels: StateFlow<List<String>> = _availableModels

    private val _validationMessage = MutableStateFlow<ApiFeedback?>(null)
    internal val validationMessage = _validationMessage.asStateFlow()
    private val _modelError = MutableStateFlow<String?>(null)
    internal val modelError = _modelError.asStateFlow()
    private var validationJob: Job? = null

    private val _isValidating = MutableStateFlow(false)
    val isValidating: StateFlow<Boolean> = _isValidating

    val visionApiKeySaved = settingsManager.visionApiKeyFlow
        .map { !it.isNullOrBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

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
                    validationJob?.cancel()
                    _validationMessage.value = null
                    _modelError.value = null
                    _availableModels.value = emptyList()
                }
            }
        }
    }

    private val _loadingModels = MutableStateFlow(false)
    internal val loadingModels = _loadingModels.asStateFlow()

    internal suspend fun loadCloudModels() {
        if (_loadingModels.value || _isValidating.value) return
        _loadingModels.value = true
        _modelError.value = null
        try {
            cloudOperation(onError = { if (_availableModels.value.isEmpty()) _modelError.value = it }) {
                if (settingsManager.localModelIdFlow.first() != null) return@cloudOperation
                val config = providerManager.getCurrentConfig() ?: return@cloudOperation
                if (settingsManager.localModelIdFlow.first() != null || _isValidating.value || _availableModels.value.isNotEmpty()) {
                    return@cloudOperation
                }
                _availableModels.value = config.availableModels
            }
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
        libraryJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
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

    fun validateAndConfigureApiKey(apiKey: String, customBaseUrl: String) = validateCloud {
        val config = providerManager.detectAndConfigureProvider(apiKey, customBaseUrl)
        _availableModels.value = config.availableModels
        _modelError.value = null
        "已保存 ${config.provider.displayName}，读取到 ${config.availableModels.size} 个模型。可点「测试」检查 ${config.selectedModel} 的回复。"
    }

    fun switchModel(modelName: String) {
        if (_isValidating.value || modelName !in _availableModels.value) {
            _modelError.value = "正在检查连接或模型列表已变更，请稍后重新选择。"
            return
        }
        viewModelScope.launch {
            _modelError.value = null
            cloudOperation(onError = { _modelError.value = it }) {
                if (settingsManager.localModelIdFlow.first() != null) return@cloudOperation
                settingsManager.saveModel(modelName)
                _validationMessage.value = null
            }
        }
    }

    fun testConnection() = validateCloud {
        val config = settingsManager.cloudConfigFlow.first()
        check(!config.apiKey.isNullOrBlank()) { "请先配置 API Key。" }
        var receivedText = false
        streamSendMessageUseCase(
            systemPrompt = "You are a test assistant.",
            conversationHistory = listOf(mapOf("role" to "user", "content" to "test")),
            apiParams = ApiParameters(maxTokens = 10, temperature = 0.7, topP = 0.9, frequencyPenalty = 0.0, presencePenalty = 0.0)
        ).collect { if (it.isNotBlank()) receivedText = true }
        check(receivedText) { "未收到文字回复，请检查配置。" }
        "连接成功，${config.model} 回复正常。"
    }

    private fun validateCloud(operation: suspend () -> String) {
        if (_isValidating.value) return
        _isValidating.value = true
        _validationMessage.value = null
        validationJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                cloudOperation(onError = { _validationMessage.value = ApiFeedback(it, false) }) {
                    if (settingsManager.localModelIdFlow.first() != null) return@cloudOperation
                    _validationMessage.value = ApiFeedback(operation(), true)
                }
            } finally {
                _isValidating.value = false
            }
        }
    }

    // Never show untrusted response bodies or header values in feedback, including on parse failure.
    private suspend fun cloudOperation(onError: (String) -> Unit, operation: suspend () -> Unit) {
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: StreamHttpException) {
            onError(when (error.code) {
                401, 403 -> "服务拒绝访问，请检查 API Key 和模型权限。"
                404 -> "未找到接口，请检查 OpenAI 兼容服务的 Base URL。"
                else -> "服务请求失败（HTTP ${error.code}）。"
            })
        } catch (_: JsonParseException) {
            onError("服务返回的模型列表格式不正确。")
        } catch (_: IOException) {
            onError("请求或保存失败，请检查网络、服务地址和设备存储。")
        } catch (_: IllegalArgumentException) {
            onError("请检查 API Key 和 HTTPS 服务地址，不要附带查询参数。")
        } catch (_: IllegalStateException) {
            onError("未能获取有效结果或安全保存设置，请检查接口、模型和设备密钥服务。")
        } catch (_: RuntimeException) {
            // Retrofit can fail while resolving suspend method types, before any HTTP response.
            onError("云端配置处理失败，请重试。若问题持续，请检查应用更新。")
        }
    }

    internal fun visionAllowed(userId: String, characterId: String): Flow<Boolean> =
        settingsManager.capabilityFlagsFlow(userId, characterId).map { it.vision }.distinctUntilChanged()

    internal fun setVisionAllowed(userId: String, characterId: String, enabled: Boolean) = updateVision {
        if (settingsManager.getOrCreateUserId() != userId) {
            _selfHostedVisionMessage.value = "当前账户已变更，请重新选择角色。"
            return@updateVision
        }
        val flags = settingsManager.capabilityFlagsFlow(userId, characterId).first()
        settingsManager.saveCapabilityFlags(userId, characterId, flags.copy(vision = enabled))
    }

    fun saveVisionApiKey(visionApiKey: String) = updateVision {
        val key = visionApiKey.trim()
        if (key.isEmpty() || key.any { it !in '!'..'~' }) {
            _selfHostedVisionMessage.value = "请检查 Gemini API Key，不应含有空格或换行。"
            return@updateVision
        }
        val replacing = visionApiKeySaved.value
        settingsManager.saveVisionApiKey(key)
        if (replacing) _selfHostedVisionMessage.value = "已更新 Gemini API Key。"
    }

    fun selectVisionService(mode: VisionServiceMode) = updateVision {
        settingsManager.saveVisionServiceMode(mode.name)
    }

    /** The gateway address is user data now, so pairing takes it and stores it only once valid. */
    fun pairSelfHostedVision(pairingCode: String, gatewayBaseUrl: String) {
        if (_isPairingSelfHostedVision.value) return
        updateVision {
            if (settingsManager.localModelIdFlow.first() != null) return@updateVision
            val baseUrl = normalizeGatewayBaseUrl(gatewayBaseUrl)
            if (baseUrl == null) {
                _selfHostedVisionMessage.value = "请填写我的视觉服务器地址，例如 https://vision.example.com"
                return@updateVision
            }
            settingsManager.saveSelfHostedBaseUrl(baseUrl)
            _isPairingSelfHostedVision.value = true
            try {
                selfHostedVisionProvider.pair(pairingCode).onFailure { error ->
                    _selfHostedVisionMessage.value = error.message ?: "配对失败，请检查配对码和网络。"
                }
            } finally {
                _isPairingSelfHostedVision.value = false
            }
        }
    }

    /** Prefills the settings field with the address already in use, if any. */
    suspend fun currentSelfHostedBaseUrl(): String = settingsManager.selfHostedBaseUrlFlow.first().orEmpty()

    fun unpairSelfHostedVision() = updateVision {
        selfHostedVisionProvider.clearPairing()
        // Disconnecting is not consent to send future photos to a different service.
        _selfHostedVisionMessage.value = "已取消配对。重新配对前，不会向此服务发送图片。"
    }

    private fun updateVision(operation: suspend () -> Unit) {
        viewModelScope.launch {
            _selfHostedVisionMessage.value = null
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                _selfHostedVisionMessage.value = "无法保存图片理解设置，请检查设备存储。"
            } catch (_: RuntimeException) {
                _selfHostedVisionMessage.value = "无法安全保存图片理解设置，请重试。"
            }
        }
    }

    private val _preferenceErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    internal val preferenceErrors = _preferenceErrors.asSharedFlow()

    private fun savePreference(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (_: IOException) {
                _preferenceErrors.emit("设置未能完整保存，请检查设备存储后重试。")
            }
        }
    }

    fun saveThemeMode(mode: String) = savePreference { settingsManager.saveThemeMode(mode) }
    fun setSimpleMaterial(enabled: Boolean) = savePreference { settingsManager.setSimpleMaterial(enabled) }

    internal fun saveMaterialStyle(style: String, opacity: Float?) = savePreference {
        visualCustomizationManager.applyMaterial(style, opacity)
    }

    fun saveFontSize(size: String) = savePreference { settingsManager.saveFontSize(size) }
    fun saveNotificationsEnabled(enabled: Boolean) = savePreference { settingsManager.saveNotificationsEnabled(enabled) }
    fun saveQuietHours(startHour: Int, endHour: Int) = savePreference { settingsManager.saveQuietHours(startHour, endHour) }
    fun saveTactileIntensity(preference: TactileIntensityPreference) = savePreference {
        settingsManager.saveTactileIntensity(preference)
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

    fun saveVisualAccent(accentHex: String?) = savePreference {
        visualCustomizationManager.update { it.copy(accentHex = accentHex?.trim()?.ifEmpty { null }) }
    }

    fun saveVisualEffectsPreference(preference: VisualEffectsPreference) = savePreference {
        visualCustomizationManager.update { it.copy(effectsPreference = preference) }
    }

    internal fun saveDynamicBackground(enabled: Boolean) = savePreference {
        visualCustomizationManager.update { it.copy(dynamicBackground = enabled) }
    }

    fun resetVisualCustomization() = changeBackdrop("外观已恢复默认") {
        visualCustomizationManager.reset()
    }

    internal fun restoreAppearance() = savePreference {
        visualCustomizationManager.update { VisualCustomization(backdrops = it.backdrops) }
        settingsManager.saveThemeMode("dark")
        settingsManager.saveMaterialStyle("GLASS")
        settingsManager.saveFontSize("medium")
        settingsManager.saveTactileIntensity(TactileIntensityPreference.SYSTEM)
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

    fun saveUserAvatar(avatarUrl: String?) = savePreference { settingsManager.saveUserAvatar(avatarUrl) }

    fun saveCompanionAvatar(owner: String, companionId: String, avatarUrl: String?) = savePreference {
        settingsManager.saveCompanionAvatar(owner, companionId, avatarUrl)
    }
}
