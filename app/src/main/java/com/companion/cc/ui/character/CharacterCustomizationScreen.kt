package com.companion.cc.ui.character

import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.character.CharacterNuanceKeys
import com.companion.cc.ui.memory.MemoryCapturePicker
import com.companion.cc.ui.designsystem.auroraScreenBackground
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMChoiceRow
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMTextField
import com.companion.cc.ui.components.V9PMTopBar
import com.companion.cc.ui.theme.LocalVisualTheme
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme

/**
 * 自定义步骤枚举
 */
enum class CustomizationStep(val title: String) {
    BASIC_INFO("基本信息"),
    PERSONALITY("人格设定"),
    BEHAVIOR("行为风格"),
    EXAMPLES("示例对话")
}

/**
 * 角色自定义主界面
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterCustomizationScreen(
    characterId: String? = null,
    onNavigateBack: () -> Unit,
    onTestChat: () -> Unit = {},
    viewModel: CharacterCustomizationViewModel = hiltViewModel()
) {
    var currentStep by rememberSaveable { mutableStateOf(CustomizationStep.BASIC_INFO) }

    // 实时获取表单字段以验证
    val name by viewModel.name.collectAsState()
    val description by viewModel.description.collectAsState()
    val backstory by viewModel.backstory.collectAsState()
    val saveState by viewModel.saveState.collectAsState()
    val isSaving = saveState is CharacterSaveState.Saving
    val navigationEnabled = canNavigateWhileSaving(isSaving)
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }

    val isFormValid = name.isNotBlank() && description.isNotBlank() && backstory.isNotBlank()
    val requestBack = {
        if (shouldConfirmDiscard(viewModel.hasUnsavedChanges(), isSaving)) {
            showDiscardDialog = true
        } else {
            onNavigateBack()
        }
    }
    val goBack = rememberTactileAction(enabled = navigationEnabled) { requestBack() }
    val previousStep = rememberTactileAction(enabled = navigationEnabled) {
        currentStep = CustomizationStep.values()[currentStep.ordinal - 1]
    }
    val nextStep = rememberTactileAction(enabled = !isSaving) {
        if (currentStep == CustomizationStep.EXAMPLES) {
            viewModel.saveCharacter()
        } else {
            currentStep = CustomizationStep.values()[currentStep.ordinal + 1]
        }
    }

    // Each create route owns its ViewModel. Do not erase the draft when returning from a test chat.
    LaunchedEffect(characterId) {
        if (characterId != null) viewModel.loadCharacterForEdit(characterId)
    }

    // 监听保存成功后返回
    LaunchedEffect(saveState) {
        if (saveState is CharacterSaveState.Success) {
            viewModel.consumeSaveResult()
            onNavigateBack()
        }
    }

    BackHandler {
        if (navigationEnabled) requestBack()
    }

    if (showDiscardDialog) {
        V9PMDialogSurface(onDismissRequest = { showDiscardDialog = false }) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("放弃未保存修改？", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("离开后，当前修改将不会保存。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    V9PMActionButton(
                        label = "继续编辑",
                        onClick = { showDiscardDialog = false },
                        modifier = Modifier.weight(1f),
                        height = 40.dp
                    )
                    V9PMActionButton(
                        label = "放弃",
                        onClick = onNavigateBack,
                        destructive = true,
                        modifier = Modifier.weight(1f),
                        height = 40.dp
                    )
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.auroraScreenBackground(LocalVisualTheme.current.tokens.backdrop.isDark),
        topBar = {
            V9PMTopBar(
                title = { Text(if (characterId != null) "编辑角色" else "创建角色", color = MaterialTheme.colorScheme.onSurface) },
                onNavigateBack = goBack,
                actions = emptyList(),
                modifier = Modifier.padding(top = 44.dp)
            )
        },
        containerColor = Color.Transparent,
        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 步骤指示器
            StepIndicator(
                steps = CustomizationStep.values().map { it.title },
                currentStep = currentStep.ordinal,
                onStepClick = { index ->
                    if (navigationEnabled) currentStep = CustomizationStep.values()[index]
                },
                modifier = Modifier.padding(16.dp)
            )

            Divider()

            // 内容区域
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (isSaving) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else when (currentStep) {
                    CustomizationStep.BASIC_INFO -> BasicInfoStep(viewModel, creating = characterId == null)
                    CustomizationStep.PERSONALITY -> PersonalityStep(viewModel)
                    CustomizationStep.BEHAVIOR -> BehaviorStep(viewModel)
                    CustomizationStep.EXAMPLES -> ExamplesStep(viewModel)
                }
            }

            if (saveState is CharacterSaveState.Failure) {
                Text(
                    text = (saveState as CharacterSaveState.Failure).message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            Divider()

            if (!isFormValid && currentStep == CustomizationStep.BASIC_INFO) {
                val missing = listOfNotNull("名称".takeIf { name.isBlank() }, "简介".takeIf { description.isBlank() },
                    "背景".takeIf { backstory.isBlank() })
                Text("还需填写：${missing.joinToString("、")}", Modifier.padding(start = 16.dp, top = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 导航按钮
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .imePadding(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 上一步按钮
                if (currentStep.ordinal > 0) {
                    V9PMActionButton(
                        label = "上一步",
                        onClick = previousStep,
                        enabled = navigationEnabled,
                        modifier = Modifier.weight(1f),
                        height = 48.dp
                    )
                } else if (characterId == null) {
                    V9PMActionButton(
                        label = "创建",
                        onClick = viewModel::saveCharacter,
                        enabled = isFormValid && !isSaving,
                        height = 48.dp,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    V9PMActionButton("保存", viewModel::saveCharacter, enabled = isFormValid && !isSaving,
                        modifier = Modifier.weight(1f), height = 48.dp)
                }

                // V9PM：试聊——创建前测试对话（草稿不入库，可感受脾气后返回调整）
                    V9PMActionButton(
                        label = "试聊",
                        onClick = {
                            viewModel.buildDraft()?.let { draft ->
                                com.companion.cc.ui.character.CharacterPreviewStore.put(draft)
                                onTestChat()
                            }
                        },
                        enabled = navigationEnabled && isFormValid,
                        modifier = Modifier.weight(1f),
                        height = 48.dp
                    )

                // 下一步/完成按钮
                V9PMActionButton(
                    label = if (currentStep == CustomizationStep.EXAMPLES) "完成" else "下一步",
                    onClick = nextStep,
                    enabled = isFormValid && !isSaving,
                    modifier = Modifier.weight(1f),
                    height = 48.dp
                )
            }
        }
    }
}

/**
 * 步骤指示器
 */
@Composable
fun StepIndicator(
    steps: List<String>,
    currentStep: Int,
    onStepClick: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        steps.forEachIndexed { index, title ->
            val status = when {
                index < currentStep -> "已完成"
                index == currentStep -> "当前步骤"
                else -> "未开始"
            }
            val foreground = when {
                index <= currentStep -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val stepModifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = "$title，第 ${index + 1} 步，共 ${steps.size} 步，$status"
                    if (index <= currentStep) role = Role.Button
                }
                .then(
                    if (index <= currentStep) {
                        Modifier.clickable { onStepClick(index) }
                    } else {
                        Modifier
                    }
                )
                .padding(vertical = 4.dp)

            Column(
                modifier = stepModifier,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (index < currentStep) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = foreground
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = foreground,
                            fontWeight = if (index == currentStep) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Medium
                            }
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = foreground,
                        fontWeight = if (index == currentStep) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        },
                        maxLines = 1
                    )
                }

                Divider(
                    modifier = Modifier.width(28.dp),
                    thickness = if (index == currentStep) 2.dp else 1.dp,
                    color = when {
                        index == currentStep -> MaterialTheme.colorScheme.primary
                        index < currentStep -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                )
            }
        }
    }
}

/**
 * 基本信息步骤
 */
@Composable
private fun BasicInfoStep(viewModel: CharacterCustomizationViewModel, creating: Boolean) {
    val name by viewModel.name.collectAsState()
    val description by viewModel.description.collectAsState()
    val backstory by viewModel.backstory.collectAsState()
    val greetingMessage by viewModel.greetingMessage.collectAsState()
    val scenario by viewModel.scenario.collectAsState()
    val alternateGreetings by viewModel.alternateGreetings.collectAsState()
    val creator by viewModel.creator.collectAsState()
    val characterVersion by viewModel.characterVersion.collectAsState()
    val tags by viewModel.tags.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (creating) {
            val template by viewModel.template.collectAsState()
            var choosing by rememberSaveable { mutableStateOf(false) }
            V9PMActionButton(template?.let { "更换模板 · ${it.title}" } ?: "选择角色模板", { choosing = true })
            Text("选模板后只需取名，就能直接创建。也可以自己填完三项必填内容，点「下一步」细调性格、声音与对话。",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (choosing) {
                V9PMDialogSurface(onDismissRequest = { choosing = false }) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("选择角色模板", style = MaterialTheme.typography.titleLarge)
                        Text("填写介绍、背景、问候和相处风格。切换时保留你改写过的内容。",
                            style = MaterialTheme.typography.bodyMedium)
                        for (option in CharacterTemplate.entries) {
                            V9PMChoiceRow(option.title, option.fields.description,
                                selected = template == option,
                                onClick = { viewModel.applyTemplate(option); choosing = false })
                        }
                        V9PMActionButton("取消", { choosing = false })
                    }
                }
            }
        }

            V9PMTextField(
                value = name,
                onValueChange = viewModel::updateName,
                label = "角色名称 *",
                placeholder = "给你的角色起个名字",
                modifier = Modifier.fillMaxWidth()
            )

            V9PMTextField(
                value = description,
                onValueChange = viewModel::updateDescription,
                label = "简短描述 *",
                placeholder = "例如：白天修相机，晚上给街坊放老电影",
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 2
            )

            V9PMTextField(
                value = backstory,
                onValueChange = viewModel::updateBackstory,
                label = "背景故事 *",
                placeholder = "TA 怎么走到今天？在意谁？比如：接了父亲的店，嘴上嫌麻烦，却一直给老客人留着底片。",
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                singleLine = false,
                maxLines = 10
            )

            V9PMTextField(
                value = greetingMessage,
                onValueChange = viewModel::updateGreetingMessage,
                label = "问候语",
                placeholder = "角色见到你时的第一句话",
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 2
            )

            V9PMTextField(
                value = scenario,
                onValueChange = viewModel::updateScenario,
                label = "当前场景",
                placeholder = "你们正在什么地方、处于什么情境？",
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 4
            )

            CharacterListField(alternateGreetings, "备用问候语（可选）", "每行一条，最多 5 条", 5,
                lines = true, onChange = viewModel::updateAlternateGreetings)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                V9PMTextField(
                    value = creator,
                    onValueChange = viewModel::updateCreator,
                    label = "作者（可选）",
                    placeholder = "你的名字或昵称",
                    modifier = Modifier.weight(1f)
                )
                V9PMTextField(
                    value = characterVersion,
                    onValueChange = viewModel::updateCharacterVersion,
                    label = "版本",
                    placeholder = "1.0",
                    modifier = Modifier.weight(1f)
                )
            }

            CharacterListField(tags, "标签（可选）", "例如：科幻、温柔、冒险", 12, onChange = viewModel::updateTags)

        Text(
            "* 为必填项",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 人格设定步骤
 */
@Composable
fun PersonalityStep(viewModel: CharacterCustomizationViewModel) {
    val personality by viewModel.personality.collectAsState()
    val naturalDescription by viewModel.naturalPersonalityDescription.collectAsState()
    val rhythm by viewModel.rhythm.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Text(
            "这个人是什么样的？",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )

        Text(
            "填好基本信息后，可以先写一句人格底色，再去试聊。下面的细节都选填，收起会保留内容。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )

        OutlinedTextField(
            value = naturalDescription,
            onValueChange = viewModel::updateNaturalPersonalityDescription,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("人格底色（用你自己的话描述）") },
            placeholder = { Text("例如：慢热，熟悉以后会主动分享小事，嘴硬但很在意对方") },
            minLines = 3,
            maxLines = 6,
            supportingText = { Text("这段话会影响表达和相处方式，不会把角色锁死成固定台词。") }
        )

        MemoryCapturePicker(MemoryCapturePreference.from(personality.customTraits)) { preference ->
            viewModel.updateCustomPersonalityTrait(
                com.companion.cc.domain.model.PersonalityTraits.MEMORY_PREFERENCE_KEY, preference.label
            )
        }

        val traits = personality.customTraits
        TraitSection("偏好与短板", traits, listOf(
            CharacterNuanceKeys.PREFERENCE to "宁愿早起坐慢车，也想一路看窗外",
            CharacterNuanceKeys.LIMITS to "能背下很多菜谱，但总掌握不好火候",
            CharacterNuanceKeys.CONTRADICTION to "很会照顾别人，自己却不愿意开口求助"
        ), viewModel::updateCustomPersonalityTrait)
        TraitSection("相处与表达", traits, listOf(
            CharacterNuanceKeys.RELATIONSHIP_DISTANCE to "慢慢靠近，不会刚认识就过分亲密",
            CharacterNuanceKeys.EXPRESSION_BOUNDARIES to "不用亲昵称呼，不连续追问",
            CharacterNuanceKeys.CONFLICT_STYLE to "先听清分歧，说错了就直说哪里错了",
            CharacterNuanceKeys.LANGUAGE_HABITS to "偶尔省略主语，熟悉后会轻轻吐槽",
            CharacterNuanceKeys.PROACTIVE_HABITS to "聊到散步时，会提起路过的小店"
        ), viewModel::updateCustomPersonalityTrait)
        TraitSection("不聊天时的生活", traits, listOf(
            CharacterNuanceKeys.DAILY_LIFE to "每周三帮奶奶看店，怕她又一个人抬货",
            CharacterNuanceKeys.LONG_GOAL to "想修好一台老放映机，还在找合适的皮带",
            CharacterNuanceKeys.OFF_DUTY to "回家先在楼下坐一会，听完一首歌再上楼"
        ), viewModel::updateCustomPersonalityTrait)
        PersonalitySection("五大人格", "微调开放性、尽责性、外向性、宜人性和情绪稳定性") {
            PersonalitySlider(
                label = "开放性",
                description = "对新体验和想法的接受程度",
                value = personality.openness,
                onValueChange = { viewModel.updatePersonalityTrait("openness", it) }
            )

            PersonalitySlider(
                label = "尽责性",
                description = "负责任和自律程度",
                value = personality.conscientiousness,
                onValueChange = { viewModel.updatePersonalityTrait("conscientiousness", it) }
            )

            PersonalitySlider(
                label = "外向性",
                description = "社交活跃度和表达热情",
                value = personality.extraversion,
                onValueChange = { viewModel.updatePersonalityTrait("extraversion", it) }
            )

            PersonalitySlider(
                label = "宜人性",
                description = "友好、合作和同理心程度",
                value = personality.agreeableness,
                onValueChange = { viewModel.updatePersonalityTrait("agreeableness", it) }
            )

            PersonalitySlider(
                label = "情绪稳定性",
                description = "情绪稳定和抗压能力",
                value = 1f - personality.neuroticism,
                onValueChange = { viewModel.updatePersonalityTrait("neuroticism", 1f - it) }
            )
        }
        PersonalitySection("生活节奏与相处方式", "调整作息、社交电量、记忆眷恋和情绪恢复") {
            HourSlider("通常起床", rhythm.wakeHour) { viewModel.updateRhythm(rhythm.copy(wakeHour = it)) }
            HourSlider("通常入睡", rhythm.sleepHour) { viewModel.updateRhythm(rhythm.copy(sleepHour = it)) }
            val restHours = (rhythm.wakeHour - rhythm.sleepHour + 24f) % 24f
            Text(if (restHours == 0f) "起睡时间相同，不设置固定休息时段" else "通常休息 $restHours 小时，支持跨夜",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PersonalitySlider("社交电量", "影响主动开口的底气，不是固定提醒", rhythm.socialBattery) {
                viewModel.updateRhythm(rhythm.copy(socialBattery = it))
            }
            PersonalitySlider("记忆眷恋", "旧事停留多久，只在相关时自然想起", rhythm.memoryStickiness) {
                viewModel.updateRhythm(rhythm.copy(memoryStickiness = it))
            }
            PersonalitySlider("情绪恢复", "从疲惫或不愉快中缓过来的速度", rhythm.recoverySpeed) {
                viewModel.updateRhythm(rhythm.copy(recoverySpeed = it))
            }
        }
    }
}

@Composable
private fun PersonalitySection(title: String, summary: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val action = if (expanded) "收起" else "展开"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                stateDescription = if (expanded) "已展开" else "已收起"
            }) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(action)
        }
        if (expanded) content() else Text(summary, style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TraitSection(title: String, traits: Map<String, String>, fields: List<Pair<String, String>>,
                         change: (String, String) -> Unit) {
    val filled = fields.mapNotNull { (key, _) -> traits[key]?.takeIf(String::isNotBlank) }
    val summary = if (filled.isEmpty()) fields.joinToString("、") { it.first }
        else "已填 ${filled.size}/${fields.size} · ${filled.first()}"
    PersonalitySection(title, summary) {
        fields.forEach { (key, hint) ->
            OutlinedTextField(value = traits[key].orEmpty(), onValueChange = { change(key, it) },
                modifier = Modifier.fillMaxWidth(), label = { Text(key) }, placeholder = { Text(hint) },
                minLines = 2, maxLines = 4)
        }
    }
}

@Composable
private fun HourSlider(label: String, hour: Float, onChange: (Float) -> Unit) {
    val time = "%02d:%02d".format(java.util.Locale.ROOT, hour.toInt(), (hour * 60).toInt() % 60)
    Column {
        Text("$label · $time", style = MaterialTheme.typography.titleSmall)
        Slider(value = hour.coerceIn(0f, 23.5f), onValueChange = onChange, valueRange = 0f..23.5f, steps = 46,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = time })
    }
}

internal fun parseCharacterList(text: String, lines: Boolean): List<String> =
    (if (lines) text.lines() else text.split(',', '，', '、', ';', '；', '\n'))
        .map(String::trim).filter(String::isNotEmpty).distinct()

@Composable
internal fun CharacterListField(items: List<String>, label: String, hint: String, limit: Int,
    lines: Boolean = false, onChange: (List<String>) -> Unit) {
    // Keep the IME's separators and trailing spaces even when the parsed list hasn't changed.
    var raw by rememberSaveable { mutableStateOf<String?>(null) }
    val edit = raw?.takeIf { parseCharacterList(it, lines).take(limit) == items }
    val overflow = edit != null && parseCharacterList(edit, lines).size > limit
    V9PMTextField(value = edit ?: items.joinToString(if (lines) "\n" else "、"), onValueChange = {
        raw = it
        onChange(parseCharacterList(it, lines).take(limit))
    }, label = label, placeholder = hint, modifier = Modifier.fillMaxWidth(), singleLine = !lines,
        maxLines = if (lines) 5 else 1, isError = overflow,
        supportingText = if (overflow) "超出上限，仅保留前 $limit 条" else "${items.size} / $limit")
}

/** 人格滑块组件 */
@Composable
fun PersonalitySlider(
    label: String,
    description: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
            Text(
                text = "${(value * 100).toInt()}%",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "$label：${(value * 100).toInt()}%"
                    stateDescription = "当前值 ${(value * 100).toInt()}%"
                },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            )
        )
    }
}
