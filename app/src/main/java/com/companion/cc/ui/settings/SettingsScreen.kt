package com.companion.cc.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.character.CharacterCustomizationViewModel
import com.companion.cc.ui.chat.PortraitViewModel
import com.companion.cc.ui.components.UtilityDivider
import com.companion.cc.ui.components.V9PMSwitch
import com.companion.cc.ui.designsystem.materialSurface
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.designsystem.smoothCorner
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.util.NotificationHelper
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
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
    val currentProvider by viewModel.currentProvider.collectAsStateWithLifecycle()
    val isValidating by viewModel.isValidating.collectAsStateWithLifecycle()
    val validationMessage by viewModel.validationMessage.collectAsStateWithLifecycle()
    val visionApiKeySaved by viewModel.visionApiKeySaved.collectAsStateWithLifecycle()
    val visionServiceMode by viewModel.visionServiceMode.collectAsStateWithLifecycle()
    val isSelfHostedVisionPaired = cloud && viewModel.isSelfHostedVisionPaired.collectAsStateWithLifecycle().value
    val isPairingSelfHostedVision by viewModel.isPairingSelfHostedVision.collectAsStateWithLifecycle()
    val selfHostedVisionMessage by viewModel.selfHostedVisionMessage.collectAsStateWithLifecycle()
    val materialStyle by viewModel.materialStyle.collectAsStateWithLifecycle()
    val catalog: CharacterCustomizationViewModel = hiltViewModel()
    val portraits: PortraitViewModel = hiltViewModel()
    val userId by portraits.userId.collectAsStateWithLifecycle()
    val characters by catalog.characters.collectAsStateWithLifecycle()
    val available = remember(userId, characters) {
        characters.filter { it !is ChatCharacter.Custom || it.userId == userId }
    }
    val selection = key(userId) { rememberSaveable { mutableStateOf<String?>(null) } }
    val character = available.firstOrNull { it.id == selection.value } ?: available.firstOrNull()
    val userAvatar by viewModel.userAvatar.collectAsStateWithLifecycle()
    val xiaoChanAvatar by viewModel.xiaoChanAvatar.collectAsStateWithLifecycle()
    val museAvatar by viewModel.museAvatar.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    // V9PM：触感通路（色点反馈/Switch 拨动共用）
    val tactilePref = com.companion.cc.ui.theme.LocalTactileIntensityPreference.current
    val effectTier = LocalVisualTheme.current.effectTier
    val tactile = remember(context) { com.companion.cc.ui.theme.TactileFeedbackController(context) }
    var notificationPermissionGranted by remember {
        mutableStateOf(NotificationHelper.canPostNotifications(context))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionGranted = granted
    }

    var apiKeyInput by remember { mutableStateOf(apiKey.orEmpty()) }
    var baseUrlInput by remember { mutableStateOf(baseUrl) }
    var visionApiKeyInput by remember { mutableStateOf("") }
    var selfHostedPairingCode by remember { mutableStateOf("") }
    var showImages by rememberSaveable { mutableStateOf(false) }
    var avatarDialog by rememberSaveable { mutableStateOf<AvatarTarget?>(null) }
    var showQuietHoursDialog by remember { mutableStateOf(false) }

    LaunchedEffect(apiKey) { apiKeyInput = apiKey.orEmpty() }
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

    val night = LocalVisualTheme.current.tokens.backdrop.isDark
    var expandedSection by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(expandedSection) {
        if (expandedSection != null) {
            val service = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "services" }
            if (service != null) listState.scrollToItem(service.index)
        }
    }
    Box(Modifier.fillMaxSize().padding(top = 48.dp).imePadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)
        ) {
            item(key = "appearance") {
                AppearanceSettings(viewModel, materialStyle, character?.name) { showImages = true }
            }
            item { SettingsHeading("服务") }
            item(key = "services") {
                V7SGroupCard(night, materialStyle) {
                    V7SRow(
                        title = "对话模式与模型库",
                        subtitle = when {
                            library == null -> "正在读取设置…"
                            cloud -> "云端 · 本地模型下载、导入与性能测试"
                            else -> "本地 · ${library?.active?.displayName ?: "模型不可用"} · 仅文字"
                        },
                        expanded = expandedSection == "library",
                        night = night,
                        showDivider = cloud,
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
                                onContextSizeChange = viewModel::setLocalContextSize
                            )
                            LocalPerformanceSection(library?.active,
                                task is LibraryTask.Copying || task is LibraryTask.Saving || transfer?.busy == true)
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
                                    onTestConnection = viewModel::testConnection
                                )
                                ApiConfigSection(
                                    apiKey = apiKeyInput,
                                    onApiKeyChange = { apiKeyInput = it },
                                    isValidating = isValidating,
                                    validationMessage = validationMessage,
                                    currentProvider = currentProvider,
                                    onValidate = { viewModel.validateAndConfigureApiKey(apiKeyInput, baseUrlInput) }
                                )
                                AdvancedSettingsSection(baseUrlInput) { baseUrlInput = it }
                            }
                        }
                        V7SRow(
                            title = "云端模型",
                            subtitle = if (availableModels.isNotEmpty()) model else "验证 Key 后自动获取",
                            expanded = expandedSection == "model",
                            night = night,
                            onClick = { expandedSection = if (expandedSection == "model") null else "model" }
                        )
                        if (expandedSection == "model") {
                            if (availableModels.isEmpty()) {
                                Text("请先在「API 与连接」验证密钥。", Modifier.padding(16.dp))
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
                            subtitle = if (isSelfHostedVisionPaired) "自托管 · 已配对" else if (visionApiKeySaved) "云端 · 已配置" else "未配置",
                            expanded = expandedSection == "vision",
                            night = night,
                            onClick = { expandedSection = if (expandedSection == "vision") null else "vision" },
                            showDivider = false
                        )
                        if (expandedSection == "vision") {
                            VisionApiConfigSection(
                                mode = visionServiceMode,
                                isSelfHostedPaired = isSelfHostedVisionPaired,
                                pairingCode = selfHostedPairingCode,
                                onPairingCodeChange = { selfHostedPairingCode = it },
                                isPairing = isPairingSelfHostedVision,
                                message = selfHostedVisionMessage,
                                onModeChange = viewModel::selectVisionService,
                                onPair = { viewModel.pairSelfHostedVision(selfHostedPairingCode) },
                                onUnpair = viewModel::unpairSelfHostedVision,
                                visionApiKey = visionApiKeyInput,
                                onVisionApiKeyChange = { visionApiKeyInput = it },
                                onSaveGemini = { viewModel.saveVisionApiKey(visionApiKeyInput) },
                                isGeminiKeySaved = visionApiKeySaved
                            )
                        }
                    }
                }
            }

            item { SettingsHeading("通用") }
            item {
                V7SGroupCard(night, materialStyle) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressableV5({
                                if (!notificationPermissionGranted) {
                                    // 未授权：行点击触发系统授权
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                } else {
                                    // V9PM 修复6：已授权——行点击打开系统通知设置
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    )
                                }
                            }, isNight = night)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("通知", fontSize = (14.5f * com.companion.cc.ui.theme.LocalFontScale.current).sp, fontWeight = FontWeight.Medium, lineHeight = (19f * com.companion.cc.ui.theme.LocalFontScale.current).sp, color = MaterialTheme.colorScheme.onSurface)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (notificationPermissionGranted) "已开启 · 系统通知正常" else "需系统授权",
                                fontSize = (11.5f * com.companion.cc.ui.theme.LocalFontScale.current).sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        V9PMSwitch(
                            checked = notificationsOn,
                            onCheckedChange = { want ->
                                tactile.perform(com.companion.cc.ui.theme.TactileGesture.CLICK, tactilePref, effectTier)
                                viewModel.saveNotificationsEnabled(want)
                                if (want && !notificationPermissionGranted) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            enabled = true
                        )
                    }
                    UtilityDivider()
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
                                fontSize = (14.5f * com.companion.cc.ui.theme.LocalFontScale.current).sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = (19f * com.companion.cc.ui.theme.LocalFontScale.current).sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${hourLabel(quietHoursStart)} – ${hourLabel(quietHoursEnd)} · 这段时间 TA 不会主动开口",
                                fontSize = (11.5f * com.companion.cc.ui.theme.LocalFontScale.current).sp,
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
                            "这段时间内不会发送主动消息；你自己发起的对话不受影响。",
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
                        AvatarTarget.XIAO_CHAN -> viewModel.saveCompanionAvatar("xiaocan", uri?.toString())
                        AvatarTarget.MUSE -> viewModel.saveCompanionAvatar("muse", uri?.toString())
                    }
                    avatarDialog = null
                },
                onClearAvatar = {
                    when (target) {
                        AvatarTarget.USER -> viewModel.saveUserAvatar(null)
                        AvatarTarget.XIAO_CHAN -> viewModel.saveCompanionAvatar("xiaocan", null)
                        AvatarTarget.MUSE -> viewModel.saveCompanionAvatar("muse", null)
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
    materialStyle: String = "GLASS",
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val style = try {
        com.companion.cc.ui.designsystem.MaterialStyle.valueOf(materialStyle)
    } catch (e: IllegalArgumentException) {
        com.companion.cc.ui.designsystem.MaterialStyle.GLASS
    }
    val shape = smoothCorner(28.dp)   // V9PM 连续大圆角（原 20dp 圆角玻璃卡）
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .materialSurface(style, night, shape)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        content = content
    )
}

/**
 * V7 srow 行：16dp 圆角 + glass-t 底（无模糊）+ hairline 描边 + 右侧 chevron
 * 规格：标题 14.5sp/500/行高 19sp，副标题 11.5sp --ink-faint，内边距 13x14
 */
@Composable
private fun V7SRow(
    title: String,
    subtitle: String,
    expanded: Boolean,
    night: Boolean,
    showChevron: Boolean = true,
    showDivider: Boolean = true,
    onClick: () -> Unit
) {
    // V9PM：文字色直连 VisualTheme tokens（明暗切换即时跟随，不受 MaterialTheme 嵌套覆盖影响）
    val vTokens = com.companion.cc.ui.theme.LocalVisualTheme.current.tokens
    val ink = vTokens.contentPrimary
    val inkFaint = vTokens.contentSecondary
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // V7 设计稿：srow 无独立圆角底，扁平嵌在 sgroup 卡内
                .pressableV5(onClick, isNight = night)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                // V9PM 字体覆盖：硬编码 sp × LocalFontScale
                val fontScale = com.companion.cc.ui.theme.LocalFontScale.current
                Text(title, fontSize = (16f * fontScale).sp, fontWeight = FontWeight.Medium, lineHeight = (21f * fontScale).sp, color = ink)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = (12f * fontScale).sp, color = inkFaint)
            }
            if (showChevron) {
                Spacer(Modifier.width(12.dp))
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(if (expanded) 90f else 0f),
                    tint = inkFaint
                )
            }
        }
        // V7 hairline：行间分隔线（组内最后一行 showDivider=false）
        if (showDivider && !expanded) {
            Box(
                modifier = Modifier
                    .padding(start = 14.dp, end = 14.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (night) Color(0x14FFFFFF) else Color(0x0F1A2030))
            )
        }
    }
}

private fun hourLabel(hour: Int): String = "%02d:00".format(hour.coerceIn(0, 23))
