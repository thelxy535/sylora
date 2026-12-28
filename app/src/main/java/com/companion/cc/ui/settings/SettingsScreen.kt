package com.companion.cc.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalConfiguration
import com.companion.cc.ui.designsystem.selectionMotion
import com.companion.cc.ui.designsystem.ExpandableContent
import com.companion.cc.ui.theme.LocalSurfaceMaterial
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.ui.memory.MemoryCaptureControl
import com.companion.cc.ui.onboarding.LocalModelShortcut
import com.companion.cc.ui.onboarding.OnboardingScreen
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.update.AppUpdateSection
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.character.CharacterCustomizationViewModel
import com.companion.cc.ui.chat.PortraitViewModel
import com.companion.cc.ui.components.V9PMSwitch
import com.companion.cc.ui.designsystem.materialSurface
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.util.NotificationHelper
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    initialSetup: SetupAction? = null,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    var pendingSetup by rememberSaveable { mutableStateOf(initialSetup) }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var expandedSection by rememberSaveable { mutableStateOf<String?>(null) }
    if (showGuide) {
        OnboardingScreen(firstRun = false, viewModel = viewModel) { action ->
            viewModel.clearPresetFeedback()
            pendingSetup = action
            showGuide = false
        }
        return
    }
    val library by viewModel.modelLibrary.collectAsStateWithLifecycle()
    val cloud = library?.cloud == true
    val apiKey = if (cloud) viewModel.apiKey.collectAsStateWithLifecycle().value else null
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importLocalModel(uri)
    }
    val notificationsOn by viewModel.notificationsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val quietHoursStart by viewModel.quietHoursStart.collectAsStateWithLifecycle()
    val quietHoursEnd by viewModel.quietHoursEnd.collectAsStateWithLifecycle()
    val baseUrl by viewModel.baseUrl.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    val availableModels by viewModel.availableModels.collectAsStateWithLifecycle()
    val currentProvider = remember(apiKey, baseUrl) {
        apiKey?.takeIf { it.isNotBlank() }?.let { AIProvider.detectProvider(baseUrl) }
    }
    val isValidating by viewModel.isValidating.collectAsStateWithLifecycle()
    val validationMessage by viewModel.validationMessage.collectAsStateWithLifecycle()
    val visionApiKeySaved by viewModel.visionApiKeySaved.collectAsStateWithLifecycle()
    val visionServiceMode by viewModel.visionServiceMode.collectAsStateWithLifecycle()
    val isSelfHostedVisionPaired = cloud && viewModel.isSelfHostedVisionPaired.collectAsStateWithLifecycle().value
    val isPairingSelfHostedVision by viewModel.isPairingSelfHostedVision.collectAsStateWithLifecycle()
    val selfHostedVisionMessage by viewModel.selfHostedVisionMessage.collectAsStateWithLifecycle()
    val materialStyle = LocalSurfaceMaterial.current
    val catalog: CharacterCustomizationViewModel = hiltViewModel()
    val portraits: PortraitViewModel = hiltViewModel()
    val userId by portraits.userId.collectAsStateWithLifecycle()
    val characters by catalog.characters.collectAsStateWithLifecycle()
    val available = remember(userId, characters) {
        characters.orEmpty().filter { it !is ChatCharacter.Custom || it.userId == userId }
    }
    val selection = key(userId) { rememberSaveable { mutableStateOf<String?>(null) } }
    val character = available.firstOrNull { it.id == selection.value } ?: available.firstOrNull()
    val userAvatar by viewModel.userAvatar.collectAsStateWithLifecycle()
    val xiaoChanAvatar by viewModel.xiaoChanAvatar.collectAsStateWithLifecycle()
    val museAvatar by viewModel.museAvatar.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(viewModel, context) {
        viewModel.preferenceErrors.collect { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
    }
    // V9PM：触感通路（色点反馈/Switch 拨动共用）
    val tactilePref = com.companion.cc.ui.theme.LocalTactileIntensityPreference.current
    val effectTier = LocalVisualTheme.current.effectTier
    val tactile = remember(context) { com.companion.cc.ui.theme.TactileFeedbackController(context) }
    var notificationPermissionGranted by remember { mutableStateOf(NotificationHelper.areAllChannelsEnabled(context)) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) notificationPermissionGranted = NotificationHelper.areAllChannelsEnabled(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val permissionPrefs = remember(context) { context.getSharedPreferences("notification_access", android.content.Context.MODE_PRIVATE) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationPermissionGranted = NotificationHelper.areAllChannelsEnabled(context)
    }
    fun manageNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !NotificationHelper.canPostNotifications(context) &&
            !permissionPrefs.getBoolean("requested", false)) {
            permissionPrefs.edit().putBoolean("requested", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            NotificationHelper.openNotificationSettings(context)
        }
    }

    var apiKeyInput by remember { mutableStateOf("") }
    var baseUrlInput by remember { mutableStateOf(baseUrl) }
    var visionApiKeyInput by remember { mutableStateOf("") }
    var selfHostedPairingCode by remember { mutableStateOf("") }
    var selfHostedBaseUrl by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (selfHostedBaseUrl.isBlank()) selfHostedBaseUrl = viewModel.currentSelfHostedBaseUrl()
    }
    var showImages by rememberSaveable { mutableStateOf(false) }
    var choosingCharacter by rememberSaveable { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var avatarDialog by key(userId) { rememberSaveable { mutableStateOf<AvatarTarget?>(null) } }
    var showQuietHoursDialog by remember { mutableStateOf(false) }

    LaunchedEffect(apiKey) { apiKeyInput = "" }
    LaunchedEffect(baseUrl) { baseUrlInput = baseUrl }

    if (showImages) {
        ImageSettingsDialog(
            viewModel, portraits, available, character, onSelect = { selection.value = it },
            onDismiss = { showImages = false }
        ) {
            AvatarSettingItem("我的头像", userAvatar) { avatarDialog = AvatarTarget.USER }
            AvatarSettingItem("小璨的头像", xiaoChanAvatar) { avatarDialog = AvatarTarget.XIAO_CHAN }
            AvatarSettingItem("缪斯的头像", museAvatar) { avatarDialog = AvatarTarget.MUSE }
        }
    }

    if (choosingCharacter && character != null) {
        ChoiceDialog("选择角色", available.map { it.id to it.name }, character.id,
            onDismiss = { choosingCharacter = false }, onSelect = { selection.value = it })
    }
    val night = LocalVisualTheme.current.tokens.backdrop.isDark
    LaunchedEffect(pendingSetup) {
        val action = pendingSetup ?: return@LaunchedEffect
        expandedSection = if (action == SetupAction.CLOUD) "api" else "library"
        listState.scrollToItem(1) // services immediately follows the settings title
        if (action == SetupAction.CLOUD) pendingSetup = null
    }
    val scope = rememberCoroutineScope()
    val gutter = if (LocalConfiguration.current.screenWidthDp < 360) 16.dp else 24.dp
    Box(Modifier.fillMaxSize().padding(top = 48.dp).imePadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 16.dp)
        ) {
            item(key = "title") {
                Text("设置", Modifier.padding(top = 12.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge, color = LocalVisualTheme.current.tokens.contentPrimary)
                SettingsHeading("对话与模型")
            }
            item(key = "services") {
                LocalModelShortcut { pendingSetup = SetupAction.DOWNLOAD }
                Spacer(Modifier.height(8.dp))
                V7SGroupCard(night, materialStyle) {
                    V7SRow(
                        title = "对话模式与模型库",
                        subtitle = when {
                            library == null -> "正在读取设置…"
                            cloud && apiKey.isNullOrBlank() -> "尚未配置 · 下载或导入本地模型"
                            cloud -> "云端 · 本地模型下载、导入与性能测试"
                            else -> "本地 · ${library?.active?.displayName ?: "模型不可用"} · 仅文字"
                        },
                        expanded = expandedSection == "library",
                        night = night,
                        showDivider = cloud || expandedSection == "api",
                        onClick = { expandedSection = if (expandedSection == "library") null else "library" }
                    )
                    if (expandedSection == "library") {
                        val task by viewModel.libraryTask.collectAsStateWithLifecycle()
                        val transfer by viewModel.downloads.state.collectAsStateWithLifecycle()
                        Column {
                            ModelLibrarySection(
                                library = library,
                                task = task,
                                transfer = transfer,
                                onDownload = viewModel.downloads::start,
                                onStopDownload = viewModel.downloads::stop,
                                onImport = {
                                    try {
                                        modelPicker.launch(arrayOf("*/*"))
                                    } catch (_: ActivityNotFoundException) {
                                        viewModel.reportModelPickerUnavailable()
                                    }
                                },
                                onCancel = viewModel::cancelModelImport,
                                onSelect = viewModel::selectLocalModel,
                                onDelete = viewModel::deleteLocalModel,
                                onContextSizeChange = viewModel::setLocalContextSize,
                                setup = pendingSetup,
                                onSetupHandled = { pendingSetup = null }
                            )
                            LocalPerformanceSection(library?.active,
                                task is LibraryTask.Copying || task is LibraryTask.Saving || transfer?.busy == true)
                        }
                    }
                    if (!cloud && expandedSection == "api") {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (library == null) {
                                Text("正在读取对话模式…")
                            } else {
                                Text("当前使用本地模型。切换后，对话和相关历史会发送给所选云端服务。")
                                val task by viewModel.libraryTask.collectAsStateWithLifecycle()
                                if (task is LibraryTask.Notice) Text((task as LibraryTask.Notice).message)
                                com.companion.cc.ui.components.V9PMActionButton("切换到云端并配置",
                                    enabled = task !is LibraryTask.Saving && task !is LibraryTask.Copying,
                                    onClick = { viewModel.selectLocalModel(null) })
                                TextButton(onClick = { expandedSection = null }) { Text("保留本地模式") }
                            }
                        }
                    }
                    if (cloud) {
                        V7SRow(
                            title = "API 与连接",
                            subtitle = currentProvider?.displayName?.let { "已配置 · $it" } ?: "未配置 · 粘贴 Key 即可",
                            expanded = expandedSection == "api",
                            night = night,
                            onClick = { expandedSection = if (expandedSection == "api") null else "api" }
                        )
                        if (expandedSection == "api") {
                            Column {
                                ProviderStatusSection(
                                    provider = currentProvider,
                                    modelCount = availableModels.size,
                                    selectedModel = model,
                                    isValidating = isValidating,
                                    onTestConnection = viewModel::testConnection
                                )
                                ApiConfigSection(
                                    apiKey = apiKeyInput,
                                    onApiKeyChange = { apiKeyInput = it },
                                    isValidating = isValidating,
                                    validationMessage = validationMessage,
                                    baseUrl = baseUrlInput,
                                    onValidate = { viewModel.validateAndConfigureApiKey(apiKeyInput, baseUrlInput) }
                                )
                                AdvancedSettingsSection(baseUrlInput) {
                                    if (baseUrlInput != it) apiKeyInput = ""
                                    baseUrlInput = it
                                }
                            }
                        }
                        V7SRow(
                            title = "云端模型",
                            subtitle = if (apiKey.isNullOrBlank()) "验证 Key 后获取" else model,
                            expanded = expandedSection == "model",
                            night = night,
                            onClick = {
                                expandedSection = if (expandedSection == "model") null else "model"
                                if (expandedSection == "model" && availableModels.isEmpty()) {
                                    scope.launch { viewModel.loadCloudModels() }
                                }
                            }
                        )
                        if (expandedSection == "model") {
                            val modelError by viewModel.modelError.collectAsStateWithLifecycle()
                            modelError?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
                            if (availableModels.isEmpty()) {
                                val loading by viewModel.loadingModels.collectAsStateWithLifecycle()
                                Text(when {
                                    apiKey.isNullOrBlank() -> "请先在「API 与连接」验证密钥。"
                                    loading -> "正在读取云端模型列表…"
                                    else -> "未加载到模型，请重新展开或检查 API 配置。"
                                }, Modifier.padding(16.dp))
                            } else {
                                ModelSelectionSection(
                                    selectedModel = model,
                                    availableModels = availableModels,
                                    providerName = currentProvider?.displayName,
                                    onModelChange = viewModel::switchModel
                                )
                            }
                        }
                        V7SRow(
                            title = "图片理解",
                            subtitle = if (visionServiceMode == com.companion.cc.domain.model.VisionServiceMode.SELF_HOSTED) {
                                if (isSelfHostedVisionPaired) "自托管 · 已配对" else "自托管 · 未配对"
                            } else if (visionApiKeySaved) "Gemini · 已配置" else "Gemini · 未配置",
                            expanded = expandedSection == "vision",
                            night = night,
                            onClick = { expandedSection = if (expandedSection == "vision") null else "vision" },
                            showDivider = false
                        )
                        if (expandedSection == "vision") {
                            if (character != null) {
                                AppearanceLink(Icons.Outlined.ImageSearch, "图片理解角色", character.name) { choosingCharacter = true }
                            }
                            VisionApiConfigSection(
                                characterId = character?.id,
                                characterName = character?.name,
                                userId = userId,
                                viewModel = viewModel,
                                mode = visionServiceMode,
                                isSelfHostedPaired = isSelfHostedVisionPaired,
                                selfHostedBaseUrl = selfHostedBaseUrl,
                                onSelfHostedBaseUrlChange = { selfHostedBaseUrl = it },
                                pairingCode = selfHostedPairingCode,
                                onPairingCodeChange = { selfHostedPairingCode = it },
                                isPairing = isPairingSelfHostedVision,
                                message = selfHostedVisionMessage,
                                onModeChange = viewModel::selectVisionService,
                                onPair = { viewModel.pairSelfHostedVision(selfHostedPairingCode, selfHostedBaseUrl) },
                                onUnpair = viewModel::unpairSelfHostedVision,
                                visionApiKey = visionApiKeyInput,
                                onVisionApiKeyChange = { visionApiKeyInput = it },
                                onSaveGemini = {
                                    viewModel.saveVisionApiKey(visionApiKeyInput)
                                    visionApiKeyInput = ""
                                },
                                isGeminiKeySaved = visionApiKeySaved
                            )
                        }
                    }
                }
            }

            item(key = "interaction") {
                SettingsHeading("角色与互动")
                AppearanceLink(Icons.Outlined.Image, "角色图与背景", character?.name) { showImages = true }
                V7SGroupCard(night, materialStyle) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressableV5(::manageNotifications, isNight = night)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                when {
                                    !notificationsOn -> "已关闭"
                                    notificationPermissionGranted -> "已开启 · 系统通知正常"
                                    else -> "系统通知或渠道受限 · 点此设置"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        V9PMSwitch(
                            checked = notificationsOn,
                            onCheckedChange = { want ->
                                tactile.perform(com.companion.cc.ui.theme.TactileGesture.CLICK, tactilePref, effectTier)
                                viewModel.saveNotificationsEnabled(want)
                                if (want && !notificationPermissionGranted) manageNotifications()
                            },
                            enabled = true
                        )
                    }
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressableV5({ showQuietHoursDialog = true }, isNight = night)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "免打扰时段",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (quietHoursStart == quietHoursEnd) "已关闭" else
                                    "${hourLabel(quietHoursStart)} – ${hourLabel(quietHoursEnd)} · 暂停主动消息与记忆提醒",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item(key = "appearance") {
                SettingsHeading("外观与声音")
                com.companion.cc.ui.voice.VoiceServiceStatus()
                V7SGroupCard(night, materialStyle) {
                    V7SRow("主题与阅读", "${materialStyle.label.substringBefore(' ')} · 星核、配色、字号与触感", appearanceOpen, night,
                        showDivider = false, onClick = { appearanceOpen = !appearanceOpen })
                    ExpandableContent(appearanceOpen) {
                        Box(Modifier.padding(horizontal = 12.dp)) { AppearanceSettings(viewModel, materialStyle) }
                    }
                }
                AppearanceLink(Icons.Outlined.Notifications, "通知声音", "系统设置") {
                    NotificationHelper.openNotificationSettings(context, sound = true)
                }
            }
            item(key = "privacy") {
                SettingsHeading("记忆与隐私")
                if (character != null && userId != null) {
                    AppearanceLink(Icons.Outlined.PersonOutline, "当前角色", character.name) { choosingCharacter = true }
                    key(userId, character.id) { MemoryCaptureControl(character.id) }
                }
                Text("在「记忆」中按角色查看、确认或删除记忆。使用云端对话时，相关记忆可能随上下文发送。",
                    style = MaterialTheme.typography.bodySmall, color = LocalVisualTheme.current.tokens.contentSecondary)
            }
            item(key = "data") {
                SettingsHeading("数据与备份")
                V7SGroupCard(night, materialStyle) {
                    V7SRow("隐私保护与备份恢复", "应用锁、通知隐私、备份和回收站", privacyOpen, night,
                        showDivider = false, onClick = { privacyOpen = !privacyOpen })
                    ExpandableContent(privacyOpen) { com.companion.cc.ui.privacy.PrivacySettingsSection(Modifier.padding(14.dp)) }
                    com.companion.cc.ui.exchange.ContentExchangeEntry(modifier = Modifier.padding(14.dp))
                }
                Text("单个角色的记忆胶囊可在聊天菜单的「数据管理」中导入或导出。",
                    style = MaterialTheme.typography.bodySmall, color = LocalVisualTheme.current.tokens.contentSecondary)
            }
            item(key = "about") {
                SettingsHeading("关于软件")
                AppearanceLink(Icons.Outlined.Explore, "新手引导", "重新进入") { showGuide = true }
                AppUpdateSection()
            }
            item { Spacer(Modifier.height(16.dp)) }
        }

        if (showQuietHoursDialog) {
            var startHour by remember { mutableFloatStateOf(quietHoursStart.toFloat()) }
            var endHour by remember { mutableFloatStateOf(quietHoursEnd.toFloat()) }
            AlertDialog(
                onDismissRequest = { showQuietHoursDialog = false },
                title = { Text("免打扰时段") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("开始：${hourLabel(startHour.roundToInt())}")
                        Slider(
                            value = startHour,
                            onValueChange = { startHour = it },
                            valueRange = 0f..23f,
                            steps = 22
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("结束：${hourLabel(endHour.roundToInt())}")
                        Slider(
                            value = endHour,
                            onValueChange = { endHour = it },
                            valueRange = 0f..23f,
                            steps = 22
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (startHour.roundToInt() == endHour.roundToInt()) "开始和结束时间相同，保存后将关闭免打扰。"
                            else "这段时间暂停主动消息与记忆提醒，不影响你发起的对话。将起止时间设为相同即可关闭。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.saveQuietHours(startHour.roundToInt(), endHour.roundToInt())
                        showQuietHoursDialog = false
                    }) { Text("保存") }
                },
                dismissButton = {
                    TextButton(onClick = { showQuietHoursDialog = false }) { Text("取消") }
                }
            )
        }

        avatarDialog?.let { target ->
            val owner = userId ?: return@let
            AvatarSettingsDialog(
                currentAvatarUrl = when (target) {
                    AvatarTarget.USER -> userAvatar
                    AvatarTarget.XIAO_CHAN -> xiaoChanAvatar
                    AvatarTarget.MUSE -> museAvatar
                },
                title = when (target) {
                    AvatarTarget.USER -> "设置我的头像"
                    AvatarTarget.XIAO_CHAN -> "设置小璨的头像"
                    AvatarTarget.MUSE -> "设置缪斯的头像"
                },
                onDismiss = { avatarDialog = null },
                onAvatarSelected = { uri ->
                    when (target) {
                        AvatarTarget.USER -> viewModel.saveUserAvatar(uri?.toString())
                        AvatarTarget.XIAO_CHAN -> viewModel.saveCompanionAvatar(owner, "xiaocan", uri?.toString())
                        AvatarTarget.MUSE -> viewModel.saveCompanionAvatar(owner, "muse", uri?.toString())
                    }
                    avatarDialog = null
                },
                onClearAvatar = {
                    when (target) {
                        AvatarTarget.USER -> viewModel.saveUserAvatar(null)
                        AvatarTarget.XIAO_CHAN -> viewModel.saveCompanionAvatar(owner, "xiaocan", null)
                        AvatarTarget.MUSE -> viewModel.saveCompanionAvatar(owner, "muse", null)
                    }
                }
            )
        }
    }
}

private enum class AvatarTarget { USER, XIAO_CHAN, MUSE }
@Composable
private fun V7SGroupCard(
    night: Boolean,
    style: com.companion.cc.ui.designsystem.MaterialStyle,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.large
    val tokens = LocalVisualTheme.current.tokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .materialSurface(style, night, shape)
            .border(.5.dp, tokens.glass.border, shape)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        content = content
    )
}

@Composable
private fun SettingsDivider() {
    Divider(Modifier.padding(horizontal = 14.dp), thickness = .5.dp, color = LocalVisualTheme.current.tokens.glass.border)
}
@Composable
private fun V7SRow(
    title: String,
    subtitle: String,
    expanded: Boolean,
    night: Boolean,
    showDivider: Boolean = true,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val angle = if (expanded) 90f else 0f
    val rotation = selectionMotion(angle)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .pressableV5(onClick, isNight = night)
            .then(if (expanded) Modifier.background(colors.primaryContainer, MaterialTheme.shapes.medium) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    color = if (expanded) colors.onPrimaryContainer else colors.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp).graphicsLayer {
                rotationZ = rotation?.value ?: angle
            }, tint = colors.onSurfaceVariant)
        }
        if (showDivider && !expanded) SettingsDivider()
    }
}

private fun hourLabel(hour: Int): String = "%02d:00".format(hour.coerceIn(0, 23))
