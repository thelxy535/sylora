package com.companion.cc.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.companion.cc.data.local.dao.LocalModelDao
import com.companion.cc.data.local.entity.managedFile
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.MemoryScopeKey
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

        @Volatile private var cachedApiKey: String? = null
        @Volatile private var apiKeyCacheReady = false
        @Volatile private var notificationsEnabledCache = true
        @Volatile private var notificationsCacheReady = false

        /**
         * Sync gate for notification senders. Reads a process-local cache so callers never
         * block on DataStore I/O (the old implementation did runBlocking on the caller thread,
         * including the main thread during startup).
         */
        fun isNotificationPrefEnabled(): Boolean = notificationsEnabledCache

        internal fun cacheNotificationPreference(enabled: Boolean) {
            notificationsEnabledCache = enabled
            notificationsCacheReady = true
        }
    }

    /** Warm the caches used by synchronous callers (AuthInterceptor, notification gates). */
    suspend fun primeCaches() {
        if (!apiKeyCacheReady) {
            val loaded = runCatching { apiKeyFlow.first() }.getOrNull()?.takeIf { it.isNotBlank() }
            // A saveApiKey() may have landed while this read was in flight; never overwrite it.
            if (!apiKeyCacheReady) {
                cachedApiKey = loaded
                apiKeyCacheReady = true
            }
        }
        if (!notificationsCacheReady) {
            val loaded = runCatching { notificationsEnabledFlow.first() }.getOrDefault(true)
            if (!notificationsCacheReady) {
                notificationsEnabledCache = loaded
                notificationsCacheReady = true
            }
        }
    }

    /** Non-blocking API-key read for OkHttp interceptors; reads DataStore at most once per process. */
    fun currentApiKey(): String? {
        if (!apiKeyCacheReady) {
            cachedApiKey = runCatching {
                kotlinx.coroutines.runBlocking { apiKeyFlow.first() }
            }.getOrNull()?.takeIf { it.isNotBlank() }
            apiKeyCacheReady = true
        }
        return cachedApiKey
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


    val apiKeyFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        val encryptedKey = preferences[Keys.API_KEY]
        if (encryptedKey != null) {
            // 尝试解密
            val decrypted = encryptionHelper.decrypt(encryptedKey)
            if (decrypted != null) {
                Logger.d("SettingsManager", "【加密】API Key 解密成功")
                decrypted
            } else {
                // 解密失败，可能是旧版本未加密的数据
                Logger.w("SettingsManager", "【加密】API Key 解密失败，返回原始数据")
                encryptedKey
            }
        } else {
            null
        }
    }

    val baseUrlFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.BASE_URL] ?: "https://api.siliconflow.cn/v1/"
    }

    val modelFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.MODEL] ?: "deepseek-ai/DeepSeek-V3"  // 原Web版使用的模型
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

    val visionApiKeyFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        val encryptedKey = preferences[Keys.VISION_API_KEY]
        if (encryptedKey != null) {
            // 尝试解密
            val decrypted = encryptionHelper.decrypt(encryptedKey)
            if (decrypted != null) {
                Logger.d("SettingsManager", "【加密】视觉 API Key 解密成功")
                decrypted
            } else {
                Logger.w("SettingsManager", "【加密】视觉 API Key 解密失败，返回原始数据")
                encryptedKey
            }
        } else {
            null
        }
    }

    val visionServiceModeFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[Keys.VISION_SERVICE_MODE] ?: "GEMINI"
    }

    val selfHostedDeviceTokenFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[Keys.SELF_HOSTED_DEVICE_TOKEN]
            ?.takeIf { it.startsWith(ENCRYPTED_VALUE_PREFIX) }
            ?.removePrefix(ENCRYPTED_VALUE_PREFIX)
            ?.let(encryptionHelper::decrypt)
    }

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

    suspend fun saveApiKey(apiKey: String) {
        if (apiKey.isBlank()) {
            cachedApiKey = null
            apiKeyCacheReady = true
            context.dataStore.edit { preferences -> preferences.remove(Keys.API_KEY) }
            return
        }
        val encrypted = encryptionHelper.encrypt(apiKey)
            ?: throw IllegalStateException("API Key 加密失败，请检查系统密钥服务后重试")
        cachedApiKey = apiKey
        apiKeyCacheReady = true
        context.dataStore.edit { preferences ->
            preferences[Keys.API_KEY] = encrypted
            Logger.d("SettingsManager", "【加密】API Key 已加密保存")
        }
    }

    suspend fun saveBaseUrl(baseUrl: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.BASE_URL] = baseUrl
        }
    }

    suspend fun saveModel(model: String) {
        context.dataStore.edit { preferences ->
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
            preferences[Keys.VISION_API_KEY] = encrypted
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
            if (!enabled && preferences[Keys.MATERIAL_STYLE] == "MATTE") {
                preferences[Keys.MATERIAL_STYLE] = "GLASS"
            }
        }
    }

    suspend fun saveMaterialStyle(style: String) {
        context.dataStore.edit { preferences ->
            preferences.remove(Keys.SIMPLE_MATERIAL)
            preferences[Keys.MATERIAL_STYLE] = style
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
        cacheNotificationPreference(enabled)
        context.dataStore.edit { preferences ->
            preferences[Keys.NOTIFICATIONS_ENABLED] = enabled
        }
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

    /**
     * 保存用户头像
     */
    suspend fun saveUserAvatar(avatarUrl: String?) {
        context.dataStore.edit { preferences ->
            if (avatarUrl != null) {
                preferences[Keys.USER_AVATAR] = avatarUrl
                Logger.d("SettingsManager", "用户头像已保存")
            } else {
                preferences.remove(Keys.USER_AVATAR)
                Logger.d("SettingsManager", "用户头像已清除")
            }
        }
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
        context.dataStore.edit { prefs ->
            if (prefs[Keys.USER_ID] != owner) return@edit
            if (avatarUrl == null) prefs.remove(key) else prefs[key] = avatarUrl
        }
    }

    internal fun builtInMemoryPreference(scope: String): Flow<MemoryCapturePreference> {
        val key = stringPreferencesKey("memory_capture:$scope")
        return context.dataStore.data.map { MemoryCapturePreference.fromLabel(it[key]) }.distinctUntilChanged()
    }

    internal suspend fun saveBuiltInMemoryPreference(scope: String, preference: MemoryCapturePreference) {
        context.dataStore.edit { it[stringPreferencesKey("memory_capture:$scope")] = preference.label }
    }

    /** Remove every per-character DataStore value after a character is deleted. */
    suspend fun clearCharacterData(userId: String, characterId: String) {
        val scope = "$userId:$characterId"
        val usagePrefix = "usage:$scope:"
        val capabilityPrefix = "capability:$scope:"
        val exactKeys = setOf(
            "memory_capture:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "pinned:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "muted:${MemoryScopeKey.forCharacter(userId, characterId)}",
            "emotion_$scope",
            "inner_state_$scope",
            avatarPrefix(userId) + characterId,
            "${Keys.CONVERSATION_READ_AT_PREFIX}${userId}_${characterId}"
        )
        context.dataStore.edit { preferences ->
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
        }
    }

    /** Reset cloud/display preferences; preserve local-only routing and per-character state. */
    suspend fun resetUserPreferences() {
        context.dataStore.edit { preferences ->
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
            preferences.remove(Keys.NOTIFICATIONS_ENABLED)
            preferences.remove(Keys.QUIET_HOURS_START)
            preferences.remove(Keys.QUIET_HOURS_END)
            preferences.remove(Keys.VISUAL_CUSTOMIZATION)
            preferences.remove(Keys.USER_AVATAR)
        }
        cachedApiKey = null
        apiKeyCacheReady = true
        notificationsEnabledCache = true
        notificationsCacheReady = true
    }

    suspend fun clearAllSettings() {
        selectionMutex.withLock {
            if (localModelIdFlow.first() != null) inferenceEngine.get().unload()
            context.dataStore.edit { preferences -> preferences.clear() }
        }
        cachedApiKey = null
        apiKeyCacheReady = true
        notificationsEnabledCache = true
        notificationsCacheReady = true
    }
}
