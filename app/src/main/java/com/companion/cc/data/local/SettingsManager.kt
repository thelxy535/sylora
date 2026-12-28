package com.companion.cc.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.companion.cc.data.local.dao.LocalModelDao
import com.companion.cc.data.local.entity.managedFile
import com.companion.cc.data.theme.AvatarImageStore
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.character.EndocrineMode
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.CloudConfig
import com.companion.cc.domain.repository.LocalModelException
import com.companion.cc.util.EncryptionHelper
import com.companion.cc.util.Logger
import com.companion.cc.domain.capability.CapabilityFlags
import com.companion.cc.domain.capability.CapabilityScope
import com.companion.cc.domain.usage.UsageRecord
import com.companion.cc.domain.usage.UsageSummary
import com.companion.cc.domain.usage.UsageCostCalculator
import com.companion.cc.ui.theme.TactileIntensityPreference
import com.companion.cc.ui.theme.TactileIntensityPreferenceCodec
import dagger.Lazy
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

internal data class ConversationPreferences(val readAt: Long, val pinned: Boolean = false, val muted: Boolean = false)

@Singleton
class SettingsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val encryptionHelper: EncryptionHelper,
    private val localModels: Lazy<LocalModelDao>,
    private val inferenceEngine: Lazy<LocalInferenceEngine>
) {
    companion object {
        const val ENCRYPTED_VALUE_PREFIX = "keystore:"

        private const val DEFAULT_BASE_URL = "https://api.siliconflow.cn/v1/"
        private const val DEFAULT_MODEL = "deepseek-ai/DeepSeek-V3"
    }

    private object Keys {
        val USER_ID = stringPreferencesKey("user_id")
        val API_KEY = stringPreferencesKey("api_key")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val LOCAL_MODEL_ID = stringPreferencesKey("local_model_id")
        val VISION_API_KEY = stringPreferencesKey("vision_api_key")  // 视觉模型专用 API Key
        val VISION_SERVICE_MODE = stringPreferencesKey("vision_service_mode")
        val SELF_HOSTED_DEVICE_TOKEN = stringPreferencesKey("self_hosted_device_token")
        val SELF_HOSTED_BASE_URL = stringPreferencesKey("self_hosted_base_url")
        val INSTALLATION_ID = stringPreferencesKey("installation_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")  // dark, light, glacier, dawn, system
        val SIMPLE_MATERIAL = booleanPreferencesKey("simple_material")
        val FONT_SIZE = stringPreferencesKey("font_size")  // 字体大小: "small", "medium", "large", "xlarge"
        val TACTILE_INTENSITY = stringPreferencesKey("tactile_intensity")
        val MATERIAL_STYLE = stringPreferencesKey("material_style")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val QUIET_HOURS_START = intPreferencesKey("quiet_hours_start")
        val QUIET_HOURS_END = intPreferencesKey("quiet_hours_end")
        val VISUAL_CUSTOMIZATION = stringPreferencesKey("visual_customization")
        val USER_AVATAR = stringPreferencesKey("user_avatar")  // 用户头像 URL
        const val COMPANION_AVATAR_PREFIX = "companion_avatar_"
        val AVATAR_MIGRATED = booleanPreferencesKey("account_avatars_migrated")
        const val CONVERSATION_READ_AT_PREFIX = "conversation_read_at_"
    }

    val userIdFlow: Flow<String> = flow {
        emit(getOrCreateUserId())
        emitAll(
            context.dataStore.data
                .map { preferences -> preferences[Keys.USER_ID] }
                .filterNotNull()
                .distinctUntilChanged()
        )
    }.distinctUntilChanged()

    suspend fun getOrCreateUserId(): String {
        var userId: String? = null
        context.dataStore.edit { preferences ->
            userId = preferences[Keys.USER_ID]
            if (userId == null) {
                userId = generateUserId()
                preferences[Keys.USER_ID] = requireNotNull(userId)
            }
            if (preferences[Keys.AVATAR_MIGRATED] != true) {
                val prefix = avatarPrefix(requireNotNull(userId))
                preferences.asMap().entries.filter { it.key.name.startsWith(Keys.COMPANION_AVATAR_PREFIX) }
                    .forEach { (key, value) ->
                        val id = key.name.removePrefix(Keys.COMPANION_AVATAR_PREFIX)
                        preferences[stringPreferencesKey(prefix + id)] = value as String
                        preferences.remove(stringPreferencesKey(key.name))
                    }
                preferences[Keys.AVATAR_MIGRATED] = true
            }
        }
        return requireNotNull(userId)
    }


    internal fun readApiKey(stored: String?): String? = when {
        stored.isNullOrBlank() -> null
        stored.startsWith(ENCRYPTED_VALUE_PREFIX) -> encryptionHelper.decrypt(stored.removePrefix(ENCRYPTED_VALUE_PREFIX))
        // Older installations used both unmarked ciphertext and plaintext keys.
        else -> encryptionHelper.decrypt(stored) ?: stored.takeUnless { value ->
            // Legacy EncryptionHelper envelope: IV length byte, 12-byte IV, ciphertext and GCM tag.
            // Never send an unreadable envelope to the service as if it were a plaintext key.
            val bytes = try {
                java.util.Base64.getDecoder().decode(value)
            } catch (_: IllegalArgumentException) {
                return@takeUnless false
            }
            bytes.size > 1 + 12 + 16 && bytes[0].toInt() == 12
        }
    }

    val apiKeyFlow: Flow<String?> = context.dataStore.data.map { it[Keys.API_KEY] }
        .distinctUntilChanged().map(::readApiKey)

    val baseUrlFlow: Flow<String> = context.dataStore.data.map { it[Keys.BASE_URL] ?: DEFAULT_BASE_URL }

    val modelFlow: Flow<String> = context.dataStore.data.map { it[Keys.MODEL] ?: DEFAULT_MODEL }

    // Never combine values read in separate transactions: credentials belong to one endpoint.
    internal val cloudConfigFlow: Flow<CloudConfig> = context.dataStore.data.map { preferences ->
        CloudConfig(
            apiKey = readApiKey(preferences[Keys.API_KEY]),
            baseUrl = preferences[Keys.BASE_URL] ?: DEFAULT_BASE_URL,
            model = preferences[Keys.MODEL] ?: DEFAULT_MODEL
        )
    }

    // Only an explicit switch removes this ID. An unavailable model must not enable cloud chat.
    val localModelIdFlow: Flow<String?> = context.dataStore.data
        .map { it[Keys.LOCAL_MODEL_ID] }
        .distinctUntilChanged()

    private val selectionMutex = Mutex()

    suspend fun selectLocalModel(id: String?) = withContext(Dispatchers.IO) {
        selectionMutex.withLock {
            if (localModelIdFlow.first() == id) return@withLock
            if (id != null) {
                val model = localModels.get().getModel(id) ?: throw LocalModelException("模型已移除，请重新导入。")
                val file = model.managedFile(File(context.filesDir, "models"))
                if (!file.isFile || file.length() != model.sizeBytes) {
                    throw LocalModelException("模型文件丢失或不完整，请重新导入。")
                }
            }
            // Publish first: the request watcher cancels native decode before unload waits on its mutex.
            context.dataStore.edit { preferences ->
                if (id == null) preferences.remove(Keys.LOCAL_MODEL_ID) else preferences[Keys.LOCAL_MODEL_ID] = id
            }
            withContext(kotlinx.coroutines.NonCancellable) { inferenceEngine.get().unload() }
        }
    }

    /** Serialize the active-model check and removal with any concurrent selection. */
    internal suspend fun withInactiveLocalModel(id: String, remove: suspend () -> Unit) {
        selectionMutex.withLock {
            if (localModelIdFlow.first() == id) throw LocalModelException("请先切换模型，再删除当前模型。")
            remove()
        }
    }

    val visionApiKeyFlow: Flow<String?> = context.dataStore.data.map { it[Keys.VISION_API_KEY] }
        .distinctUntilChanged().map(::readApiKey)

    val visionServiceModeFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.VISION_SERVICE_MODE] ?: "GEMINI"
    }

    val selfHostedDeviceTokenFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[Keys.SELF_HOSTED_DEVICE_TOKEN]
            ?.takeIf { it.startsWith(ENCRYPTED_VALUE_PREFIX) }
            ?.removePrefix(ENCRYPTED_VALUE_PREFIX)
            ?.let(encryptionHelper::decrypt)
    }

    /** The gateway address the user typed. No release build ships a server address any more. */
    val selfHostedBaseUrlFlow: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[Keys.SELF_HOSTED_BASE_URL]?.takeIf { it.isNotBlank() } }
        .distinctUntilChanged()

    /**
     * 在同一次 DataStore 事务内创建或读取安装标识，避免并发首次配对时拿到不同 ID。
     */
    suspend fun getOrCreateInstallationId(): String {
        var installationId: String? = null
        context.dataStore.edit { preferences ->
            installationId = preferences[Keys.INSTALLATION_ID]
            if (installationId == null) {
                installationId = UUID.randomUUID().toString()
                preferences[Keys.INSTALLATION_ID] = requireNotNull(installationId)
            }
        }
        return requireNotNull(installationId)
    }

    val themeModeFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.THEME_MODE] ?: "dark"
    }

    internal val simpleMaterialFlow = context.dataStore.data.map { it[Keys.SIMPLE_MATERIAL] == true }.distinctUntilChanged()

    val materialStyleFlow: Flow<String> = context.dataStore.data.map { preferences ->
        if (preferences[Keys.SIMPLE_MATERIAL] == true) "MATTE" else preferences[Keys.MATERIAL_STYLE] ?: "GLASS"
    }

    val fontSizeFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.FONT_SIZE] ?: "medium"  // 默认中等
    }

    // V7 设置页通知开关（持久化偏好，独立于系统运行时授权）
    val notificationsEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[Keys.NOTIFICATIONS_ENABLED] ?: true
    }

    /** User do-not-disturb window; proactive contact never crosses it. */
    val quietHoursStartFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[Keys.QUIET_HOURS_START] ?: 22).coerceIn(0, 23)
    }
    val quietHoursEndFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[Keys.QUIET_HOURS_END] ?: 8).coerceIn(0, 23)
    }

    suspend fun quietHours(): Pair<Int, Int> {
        val preferences = context.dataStore.data.first()
        return ((preferences[Keys.QUIET_HOURS_START] ?: 22).coerceIn(0, 23)) to
            ((preferences[Keys.QUIET_HOURS_END] ?: 8).coerceIn(0, 23))
    }

    suspend fun saveQuietHours(startHour: Int, endHour: Int) {
        context.dataStore.edit { preferences ->
            preferences[Keys.QUIET_HOURS_START] = startHour.coerceIn(0, 23)
            preferences[Keys.QUIET_HOURS_END] = endHour.coerceIn(0, 23)
        }
    }

    val tactileIntensityFlow: Flow<TactileIntensityPreference> = context.dataStore.data.map { preferences ->
        TactileIntensityPreferenceCodec.fromStoredValue(preferences[Keys.TACTILE_INTENSITY])
    }

    /** Serialized appearance settings owned by the visual customization manager. */
    val visualCustomizationFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[Keys.VISUAL_CUSTOMIZATION]
    }

    /** Serialized appearance settings owned by the visual customization manager. */
    fun usageSummaryFlow(userId: String, characterId: String): Flow<UsageSummary> =
        context.dataStore.data.map { preferences ->
            val scope = "usage:${userId}:${characterId}"
            UsageSummary(
                inputTokens = preferences[longPreferencesKey("$scope:input")] ?: 0L,
                outputTokens = preferences[longPreferencesKey("$scope:output")] ?: 0L,
                estimatedCost = (preferences[longPreferencesKey("$scope:costMicros")] ?: 0L) / 1_000_000.0
            )
        }

    suspend fun recordUsage(record: UsageRecord) {
        val scope = "usage:${record.userId}:${record.characterId}"
        val costMicros = (UsageCostCalculator.cost(record) * 1_000_000.0).toLong()
        context.dataStore.edit { preferences ->
            val inputKey = longPreferencesKey("$scope:input")
            val outputKey = longPreferencesKey("$scope:output")
            val costKey = longPreferencesKey("$scope:costMicros")
            preferences[inputKey] = (preferences[inputKey] ?: 0L) + record.inputTokens
            preferences[outputKey] = (preferences[outputKey] ?: 0L) + record.outputTokens
            preferences[costKey] = (preferences[costKey] ?: 0L) + costMicros
        }
    }
    fun capabilityFlagsFlow(userId: String, characterId: String): Flow<CapabilityFlags> =
        context.dataStore.data.map { preferences ->
            val scope = CapabilityScope.key(userId, characterId)
            CapabilityFlags(
                image = preferences[booleanPreferencesKey("$scope:image")] ?: false,
                video = preferences[booleanPreferencesKey("$scope:video")] ?: false,
                voice = preferences[booleanPreferencesKey("$scope:voice")] ?: false,
                vision = preferences[booleanPreferencesKey("$scope:vision")] ?: false,
                time = preferences[booleanPreferencesKey("$scope:time")] ?: false,
                email = preferences[booleanPreferencesKey("$scope:email")] ?: false
            )
        }

    suspend fun saveCapabilityFlags(
        userId: String,
        characterId: String,
        flags: CapabilityFlags
    ) {
        val scope = CapabilityScope.key(userId, characterId)
        context.dataStore.edit { preferences ->
            preferences[booleanPreferencesKey("$scope:image")] = flags.image
            preferences[booleanPreferencesKey("$scope:video")] = flags.video
            preferences[booleanPreferencesKey("$scope:voice")] = flags.voice
            preferences[booleanPreferencesKey("$scope:vision")] = flags.vision
            preferences[booleanPreferencesKey("$scope:time")] = flags.time
            preferences[booleanPreferencesKey("$scope:email")] = flags.email
        }
    }

    private fun generateUserId(): String {
        return "user_${UUID.randomUUID()}"
    }

    private suspend fun saveUserId(userId: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.USER_ID] = userId
        }
    }

    suspend fun saveCloudConfig(apiKey: String, baseUrl: String, model: String) {
        val encrypted = encryptionHelper.encrypt(apiKey)
            ?: throw IllegalStateException("API Key 加密失败，请检查系统密钥服务后重试")
        context.dataStore.edit { preferences ->
            check(preferences[Keys.LOCAL_MODEL_ID] == null) { "已切换到本地模式，云端配置未保存。" }
            preferences[Keys.API_KEY] = ENCRYPTED_VALUE_PREFIX + encrypted
            preferences[Keys.BASE_URL] = baseUrl
            preferences[Keys.MODEL] = model
        }
    }

    suspend fun saveModel(model: String) {
        context.dataStore.edit { preferences ->
            check(preferences[Keys.LOCAL_MODEL_ID] == null && preferences[Keys.API_KEY] != null) {
                "云端配置已变更，请重新打开模型列表。"
            }
            preferences[Keys.MODEL] = model
        }
    }

    suspend fun saveVisionApiKey(apiKey: String) {
        if (apiKey.isBlank()) {
            context.dataStore.edit { preferences -> preferences.remove(Keys.VISION_API_KEY) }
            return
        }
        val encrypted = encryptionHelper.encrypt(apiKey)
            ?: throw IllegalStateException("视觉 API Key 加密失败，请检查系统密钥服务后重试")
        context.dataStore.edit { preferences ->
            preferences[Keys.VISION_API_KEY] = ENCRYPTED_VALUE_PREFIX + encrypted
            Logger.d("SettingsManager", "【加密】视觉 API Key 已加密保存")
        }
    }

    suspend fun saveVisionServiceMode(mode: String) {
        val normalized = if (mode == "SELF_HOSTED") "SELF_HOSTED" else "GEMINI"
        context.dataStore.edit { preferences ->
            preferences[Keys.VISION_SERVICE_MODE] = normalized
        }
    }

    suspend fun saveSelfHostedDeviceToken(token: String) {
        require(token.isNotBlank()) { "设备令牌不能为空" }
        val encryptedToken = encryptionHelper.encrypt(token)
            ?: throw SecurityException("无法安全保存设备令牌，请检查设备安全设置后重试")
        context.dataStore.edit { preferences ->
            preferences[Keys.SELF_HOSTED_DEVICE_TOKEN] = ENCRYPTED_VALUE_PREFIX + encryptedToken
        }
    }

    suspend fun clearSelfHostedDeviceToken() {
        context.dataStore.edit { preferences ->
            preferences.remove(Keys.SELF_HOSTED_DEVICE_TOKEN)
        }
    }

    /** Stores the already-normalized, already-validated gateway address. */
    suspend fun saveSelfHostedBaseUrl(baseUrl: String) {
        require(baseUrl.isNotBlank()) { "视觉服务器地址不能为空" }
        context.dataStore.edit { preferences ->
            preferences[Keys.SELF_HOSTED_BASE_URL] = baseUrl
        }
    }

    suspend fun saveThemeMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.THEME_MODE] = mode
            Logger.d("SettingsManager", "主题模式已保存: $mode")
        }
    }

    /** The quick toggle overlays the chosen texture instead of overwriting it. */
    suspend fun setSimpleMaterial(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[Keys.SIMPLE_MATERIAL] = enabled
        }
    }

    suspend fun saveMaterialStyle(style: String, serializedCustomization: String? = null) {
        context.dataStore.edit { preferences ->
            preferences.remove(Keys.SIMPLE_MATERIAL)
            preferences[Keys.MATERIAL_STYLE] = style
            if (serializedCustomization != null) preferences[Keys.VISUAL_CUSTOMIZATION] = serializedCustomization
            Logger.d("SettingsManager", "材质风格已保存: $style")
        }
    }

    // V9 造人：TA 的内在状态快照（scopeKey = "userId:companionId"），重启不失忆
    suspend fun saveEmotionSnapshot(scopeKey: String, snapshot: String) {
        context.dataStore.edit { preferences ->
            preferences[stringPreferencesKey("emotion_$scopeKey")] = snapshot
        }
    }

    suspend fun loadEmotionSnapshot(scopeKey: String): String? =
        context.dataStore.data.map { it[stringPreferencesKey("emotion_$scopeKey")] }.first()

    suspend fun saveInnerState(scopeKey: String, state: String) {
        context.dataStore.edit { preferences ->
            preferences[stringPreferencesKey("inner_state_$scopeKey")] = state
        }
    }

    suspend fun loadInnerState(scopeKey: String): String? =
        context.dataStore.data.map { it[stringPreferencesKey("inner_state_$scopeKey")] }.first()

    suspend fun isNotificationEnabled(): Boolean =
        context.dataStore.data.first()[Keys.NOTIFICATIONS_ENABLED] ?: true

    suspend fun saveNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[Keys.NOTIFICATIONS_ENABLED] = enabled
        }
        if (!enabled) com.companion.cc.util.NotificationHelper.clearNotifications(context)
    }

    internal fun conversationPreferences(userId: String, companionId: String): Flow<ConversationPreferences> {
        val scope = MemoryScopeKey.forCharacter(userId, companionId)
        val read = longPreferencesKey("${Keys.CONVERSATION_READ_AT_PREFIX}${userId}_${companionId}")
        val pin = booleanPreferencesKey("pinned:$scope")
        val mute = booleanPreferencesKey("muted:$scope")
        return context.dataStore.data.map {
            ConversationPreferences(it[read] ?: 0L, it[pin] == true, it[mute] == true)
        }.distinctUntilChanged()
    }

    suspend fun isConversationMuted(userId: String, companionId: String): Boolean =
        conversationPreferences(userId, companionId).first().muted

    internal suspend fun updateConversation(userId: String, companionId: String, pinned: Boolean? = null, muted: Boolean? = null) {
        val scope = MemoryScopeKey.forCharacter(userId, companionId)
        context.dataStore.edit { data ->
            if (pinned != null) data[booleanPreferencesKey("pinned:$scope")] = pinned
            if (muted != null) data[booleanPreferencesKey("muted:$scope")] = muted
        }
    }

    suspend fun saveConversationReadAt(userId: String, companionId: String, timestamp: Long) {
        val key = longPreferencesKey(
            "${Keys.CONVERSATION_READ_AT_PREFIX}${userId}_${companionId}"
        )
        context.dataStore.edit { preferences ->
            preferences[key] = timestamp
        }
    }

    suspend fun saveFontSize(size: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.FONT_SIZE] = size
            Logger.d("SettingsManager", "字体大小已保存: $size")
        }
    }

    suspend fun saveTactileIntensity(preference: TactileIntensityPreference) {
        context.dataStore.edit { preferences ->
            preferences[Keys.TACTILE_INTENSITY] = TactileIntensityPreferenceCodec.toStoredValue(preference)
        }
    }

    suspend fun saveVisualCustomization(serializedCustomization: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.VISUAL_CUSTOMIZATION] = serializedCustomization
        }
    }

    // ==================== 头像管理 ====================

    /**
     * 获取用户头像 URL
     */
    val userAvatarFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[Keys.USER_AVATAR]
    }

    // Only reclaim a private file after the replacement/removal was durably committed.
    private suspend fun editAvatar(change: (MutablePreferences) -> String?) {
        var obsolete: String? = null
        val saved = context.dataStore.edit { obsolete = change(it) }
        val reference = obsolete ?: return
        if (reference.startsWith("file:") && !saved.asMap().containsValue(reference)) {
            AvatarImageStore.discard(context, reference)
        }
    }

    suspend fun saveUserAvatar(avatarUrl: String?) = editAvatar { prefs ->
        val previous = prefs.remove(Keys.USER_AVATAR)
        if (avatarUrl != null) prefs[Keys.USER_AVATAR] = avatarUrl
        previous
    }

    private fun avatarPrefix(owner: String) = "avatar:${owner.length}:$owner:"

    fun getCompanionAvatarFlow(companionId: String): Flow<String?> = context.dataStore.data.map { prefs ->
        val owner = prefs[Keys.USER_ID] ?: return@map null
        prefs[stringPreferencesKey(avatarPrefix(owner) + companionId)]
    }.distinctUntilChanged()

    val companionAvatarOverridesFlow: Flow<Map<String, String>> = context.dataStore.data.map { prefs ->
        val owner = prefs[Keys.USER_ID] ?: return@map emptyMap<String, String>()
        val prefix = avatarPrefix(owner)
        prefs.asMap().entries.asSequence().filter { it.key.name.startsWith(prefix) }
            .associate { it.key.name.removePrefix(prefix) to it.value as String }
    }.distinctUntilChanged()

    suspend fun saveCompanionAvatar(owner: String, companionId: String, avatarUrl: String?) {
        val key = stringPreferencesKey(avatarPrefix(owner) + companionId)
        editAvatar { prefs ->
            if (prefs[Keys.USER_ID] != owner) return@editAvatar avatarUrl
            val previous = prefs.remove(key)
            if (avatarUrl != null) prefs[key] = avatarUrl
            previous
        }
    }

    internal fun builtInMemoryPreference(scope: String): Flow<MemoryCapturePreference> {
        val key = stringPreferencesKey("memory_capture:$scope")
        return context.dataStore.data.map { MemoryCapturePreference.fromLabel(it[key]) }.distinctUntilChanged()
    }

    internal suspend fun saveBuiltInMemoryPreference(scope: String, preference: MemoryCapturePreference) {
        context.dataStore.edit { it[stringPreferencesKey("memory_capture:$scope")] = preference.label }
    }

    // Length framing avoids collisions even for imported IDs containing separators. Nothing in
    // a character card, chat transcript, or generated response can opt a character into this.
    private fun endocrineKey(owner: String, character: String) =
        stringPreferencesKey("private_endocrine:${owner.length}:$owner:$character")

    private fun recoveryKey(owner: String, character: String) =
        longPreferencesKey("private_recovery:${owner.length}:$owner:$character")

    private fun decodeEndocrine(raw: String?): Pair<EndocrineMode, Long>? {
        if (raw == null) return null
        val mode = EndocrineMode.values().find { it != EndocrineMode.OFF && it.name == raw.substringBefore(':') } ?: return null
        val day = raw.substringAfter(':', "").toLongOrNull() ?: return null
        return mode to day
    }

    internal data class PrivatePanelPrefs(val mode: EndocrineMode, val anchor: Long, val recordedAt: Long?)

    internal fun privatePanelPrefs(owner: String, character: String): Flow<PrivatePanelPrefs?> =
        context.dataStore.data.map { prefs ->
            if (owner.isBlank() || character.isBlank() || prefs[Keys.USER_ID] != owner) null
            else decodeEndocrine(prefs[endocrineKey(owner, character)])?.let { (mode, day) ->
                PrivatePanelPrefs(mode, day, prefs[recoveryKey(owner, character)])
            }
        }.distinctUntilChanged()

    internal fun privateEndocrine(owner: String, character: String): Flow<Pair<EndocrineMode, Long>?> =
        privatePanelPrefs(owner, character).map { it?.run { mode to anchor } }.distinctUntilChanged()

    internal suspend fun setRecoveryAt(owner: String, character: String, at: Long?): Boolean {
        if (owner.isBlank() || character.isBlank() || (at != null && at < 0)) return false
        var accepted = false
        context.dataStore.edit { prefs ->
            if (prefs[Keys.USER_ID] != owner || decodeEndocrine(prefs[endocrineKey(owner, character)]) == null) return@edit
            val key = recoveryKey(owner, character)
            if (at == null) prefs.remove(key) else prefs[key] = at
            accepted = true
        }
        return accepted
    }

    internal suspend fun setPrivateEndocrine(owner: String, character: String, mode: EndocrineMode, day: Long): Boolean {
        if (owner.isBlank() || character.isBlank()) return false
        val prefs = context.dataStore.edit {
            if (it[Keys.USER_ID] != owner) return@edit
            val key = endocrineKey(owner, character)
            if (mode == EndocrineMode.OFF) {
                it.remove(key)
                it.remove(recoveryKey(owner, character))
            }
            else if (decodeEndocrine(it[key])?.first != mode) it[key] = "${mode.name}:$day"
        }
        return prefs[Keys.USER_ID] == owner
    }

    /** Remove every per-character DataStore value after a character is deleted. */
    suspend fun clearCharacterData(userId: String, characterId: String) {
        val scope = "$userId:$characterId"
        val usagePrefix = "usage:$scope:"
        val capabilityPrefix = "capability:$scope:"
        val exactKeys = setOf(
            endocrineKey(userId, characterId).name,
            recoveryKey(userId, characterId).name,
            "memory_capture:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "pinned:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "muted:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "emotion_$scope",
            "inner_state_$scope",
            "${Keys.CONVERSATION_READ_AT_PREFIX}${userId}_${characterId}"
        )
        editAvatar { preferences ->
            preferences.asMap().keys
                .filter { key ->
                    key.name in exactKeys ||
                        key.name.startsWith(usagePrefix) ||
                        key.name.startsWith(capabilityPrefix)
                }
                .forEach { key ->
                    @Suppress("UNCHECKED_CAST")
                    preferences.remove(key as Preferences.Key<Any>)
                }
            preferences.remove(stringPreferencesKey(avatarPrefix(userId) + characterId))
        }
    }

    /** Reset cloud/display preferences; preserve local-only routing and per-character state. */
    suspend fun resetUserPreferences() {
        editAvatar { preferences ->
            preferences.remove(Keys.API_KEY)
            preferences.remove(Keys.BASE_URL)
            preferences.remove(Keys.MODEL)
            preferences.remove(Keys.VISION_API_KEY)
            preferences.remove(Keys.VISION_SERVICE_MODE)
            preferences.remove(Keys.SELF_HOSTED_DEVICE_TOKEN)
            preferences.remove(Keys.THEME_MODE)
            preferences.remove(Keys.FONT_SIZE)
            preferences.remove(Keys.TACTILE_INTENSITY)
            preferences.remove(Keys.MATERIAL_STYLE)
            preferences.remove(Keys.SIMPLE_MATERIAL)
            preferences.remove(Keys.NOTIFICATIONS_ENABLED)
            preferences.remove(Keys.QUIET_HOURS_START)
            preferences.remove(Keys.QUIET_HOURS_END)
            preferences.remove(Keys.VISUAL_CUSTOMIZATION)
            preferences.remove(Keys.USER_AVATAR)
        }
    }

    suspend fun clearAllSettings() {
        selectionMutex.withLock {
            if (localModelIdFlow.first() != null) inferenceEngine.get().unload()
            val avatars = mutableSetOf<String>()
            context.dataStore.edit { preferences ->
                preferences.asMap().forEach { (key, value) ->
                    if ((key == Keys.USER_AVATAR || key.name.startsWith("avatar:")) && value is String) avatars.add(value)
                }
                preferences.clear()
            }
            avatars.forEach { AvatarImageStore.discard(context, it) }
        }
    }
}
