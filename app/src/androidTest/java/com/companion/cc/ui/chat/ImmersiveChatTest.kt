package com.companion.cc.ui.chat

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.data.theme.PortraitAlbum
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.domain.character.CompanionLife
import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.ResolvedCharacterAvatar
import com.companion.cc.domain.model.companions
import com.companion.cc.ui.theme.AppBackdropHost
import com.companion.cc.ui.theme.VisualRoute
import com.companion.cc.ui.theme.VisualScene
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ImmersiveChatTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val companion = companions.first()
    private val emotion = MutableStateFlow(EmotionalState(Mood.CALM, 1f, 0.5f, 0f))
    private var user by mutableStateOf("reader")
    private val question = message("question", "今晚去看星星吗？")
    private val reply = message("reply", "好呀，等最后一盏路灯熄灭，我们就出发。", MessageRole.ASSISTANT)
        .copy(action = "抬头望向窗外，轻轻笑了笑。")
    private var messages by mutableStateOf(listOf(question, reply))
    private var stream by mutableStateOf<ActiveStreamState?>(null)
    private var exits = 0
    private var openedFor: PortraitOwner? = null
    private var sent: String? = null
    private var voiceCalls = 0
    private var imageCalls = 0
    private var selected: Message? = null
    private var traces = 0

    @Test fun stageKeepsTheDraftAndPortraitSettingsAndReturnsToHistory() {
        show(draft = "我带上望远镜。")
        compose.onNodeWithText("熟悉", substring = true).assertDoesNotExist()
        compose.onNode(hasText(companion.name) and hasContentDescription("展开角色状态")).performClick()
        compose.onNodeWithText("熟悉", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("收起角色状态").performClick()
        compose.onNodeWithText(question.content).assertIsDisplayed()
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNodeWithText(question.content).assertDoesNotExist()
        compose.onNodeWithText(reply.content).assertIsDisplayed()
        compose.onNodeWithText(requireNotNull(reply.action)).assertIsDisplayed()
        compose.onNodeWithContentDescription("${companion.name} 的星核").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextEquals("我带上望远镜。")
        compose.onNodeWithContentDescription("${companion.name} 的星核").assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "等待发送"))
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.filesDir, "immersive.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.onNodeWithContentDescription("${companion.name} 的星核").performClick()
        compose.runOnIdle { assertEquals(PortraitOwner(user, companion.id), openedFor) }
        compose.onNodeWithContentDescription("退出沉浸模式").performClick()
        compose.onNodeWithText(question.content).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextEquals("我带上望远镜。")
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("带上热茶。")
        compose.onNodeWithContentDescription("发送").performClick()
        compose.runOnIdle { assertEquals("带上热茶。", sent) }
    }

    @Test fun smallViewportKeepsTheLocalBadgeAndControlsWhileReplyingAtLargeFontScale() {
        stream = ActiveStreamState(reply.id, companion.id, "晚安", 1)
        show(compact = true)
        compose.onNodeWithText("本机对话").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多输入方式").performClick()
        compose.onNodeWithText("选择图片").assertDoesNotExist()
        compose.onNodeWithText("语音输入").performClick()
        compose.runOnIdle { assertEquals(1, voiceCalls) }
        compose.onNodeWithContentDescription("展开角色状态").performClick()
        compose.onNodeWithContentDescription("角色形象").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(PortraitOwner(user, companion.id), openedFor) }
        compose.onNodeWithContentDescription("收起角色状态").performClick()
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNodeWithText("本机对话").assertIsDisplayed()
        compose.onNodeWithContentDescription("菜单").assertIsDisplayed()
        compose.onNodeWithContentDescription("正在发送").assertIsNotEnabled()
        compose.runOnIdle { stream = null }
        compose.onNode(hasSetTextAction()).performTextReplacement("晚安")
        compose.onNodeWithContentDescription("发送").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("晚安", sent) }
    }

    @Test fun traceAndMessageActionsRemainReachableWithoutAnAssistantBubble() {
        show(withTrace = true)
        compose.onNodeWithText("为什么记得？").performClick()
        compose.runOnIdle { assertEquals(1, traces) }
        compose.onNodeWithText(question.content).performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(question, selected) }
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNodeWithText(reply.content).performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(reply, selected) }
        compose.onNodeWithContentDescription("退出沉浸模式").performClick()
        compose.runOnIdle { user = "another-reader" }
        compose.onNodeWithText("为什么记得？").assertDoesNotExist()
        compose.onNodeWithText(reply.content).assertDoesNotExist()
    }

    @Test fun cloudComposerHasBothInputChoicesAndStopsRecordingWithoutOpeningTheMenu() {
        var listening by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ChatInputBar("", {}, {}, onImageClick = { imageCalls++ }, onVoiceClick = { listening = !listening },
                    isSending = false, showVoiceButton = true, isListening = listening)
            }
        }
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithContentDescription("更多输入方式").performClick()
        compose.onNodeWithText("选择图片").performClick()
        compose.runOnIdle { assertEquals(1, imageCalls) }
        compose.onNodeWithContentDescription("更多输入方式").performClick()
        compose.onNodeWithText("语音输入").performClick()
        compose.onNodeWithContentDescription("停止录音").performClick()
        compose.runOnIdle { assertTrue(!listening) }
    }

    @Test fun stageFollowsTheStreamEvenWithoutItsRowAndSystemBackClosesItFirst() {
        show(withPanel = false)
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNodeWithContentDescription("${companion.name} 的星核").assertIsDisplayed()
        compose.runOnIdle {
            messages = listOf(question, reply.copy(content = "", action = null))
            stream = ActiveStreamState(reply.id, companion.id, "好呀[动作:抬头", 1)
        }
        compose.onNodeWithText("好呀").assertIsDisplayed()
        compose.onNodeWithContentDescription("${companion.name} 的星核").assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "回复中"))
        compose.onNodeWithText("动作:", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            messages = listOf(question)
            stream = ActiveStreamState(reply.id, companion.id, "好呀，出发！", 2)
        }
        compose.onNodeWithText("好呀，出发！").assertIsDisplayed()
        compose.runOnIdle {
            messages = listOf(question, reply)
            stream = null
        }
        compose.onNodeWithText(reply.content).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(question.content).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, exits)
            compose.activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(1, exits)
        }
    }

    @Test fun modeIsScopedToTheAccountAndHeaderBackRestoresTheList() {
        show()
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.runOnIdle {
            user = "second-reader"
            messages = emptyList()
        }
        compose.onNodeWithContentDescription("进入沉浸模式").assertIsDisplayed().performClick()
        compose.onNodeWithText(reply.content).assertDoesNotExist()
        compose.onNodeWithText("在下方输入消息，开始对话").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回消息列表").performClick()
        compose.onNodeWithContentDescription("进入沉浸模式").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
    }

    @Test fun readingThePreviousLongMessageDoesNotJumpToAnIncomingStream() {
        val chapter = message("long", "前一条消息的内容。".repeat(110), MessageRole.ASSISTANT)
        messages = listOf(chapter, question)
        show(withPanel = false)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText("回到最新").assertIsDisplayed()
        compose.runOnIdle { stream = ActiveStreamState(reply.id, companion.id, "", 1) }
        compose.onNodeWithText("回到最新").assertIsDisplayed()
        compose.runOnIdle { stream = ActiveStreamState(reply.id, companion.id, "已经到码头了", 2) }
        compose.onNodeWithText("回到最新").performClick()
        compose.onNodeWithText("已经到码头了").assertIsDisplayed()
        compose.runOnIdle {
            messages = messages + reply.copy(content = "已经到码头了", action = null)
            stream = null
        }
        compose.onAllNodesWithText("已经到码头了").assertCountEquals(1)
        compose.onNodeWithText("回到最新").assertDoesNotExist()
    }

    @Test fun togglingPreservesHistoryPositionUntilANewTurnArrives() {
        messages = List(40) { message("m$it", "记录 $it") }
        show()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.onNodeWithText("记录 19").assertIsDisplayed()
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.onNodeWithText("记录 39").assertIsDisplayed()
        compose.onNodeWithContentDescription("退出沉浸模式").performClick()
        compose.onNodeWithText("记录 19").assertIsDisplayed()
        compose.onNodeWithContentDescription("进入沉浸模式").performClick()
        compose.runOnIdle { messages = messages + reply }
        compose.onNodeWithText(reply.content).assertIsDisplayed()
        compose.onNodeWithContentDescription("退出沉浸模式").performClick()
        compose.onNodeWithText(reply.content).assertIsDisplayed()
    }

    private fun message(id: String, text: String, role: MessageRole = MessageRole.USER) =
        Message(id, user, companion.id, role, text, timestamp = 1_700_000_000_000L)

    private fun show(draft: String = "", withPanel: Boolean = true, compact: Boolean = false, withTrace: Boolean = false) {
        compose.setContent {
            val density = LocalDensity.current
            val scaled = if (compact) Density(density.density, fontScale = 1.6f) else density
            CompositionLocalProvider(LocalDensity provides scaled) {
                Box(if (compact) Modifier.width(320.dp) else Modifier) {
                    Conversation(draft, withPanel, withTrace)
                }
            }
        }
    }

    @Composable
    private fun Conversation(draft: String, withPanel: Boolean, withTrace: Boolean) {
            MaterialTheme {
                AppBackdropHost(VisualRoute.CHAT, companion.id) {
                    VisualScene(VisualRoute.CHAT, companion.id) {
                        val owner = remember(user) { PortraitOwner(user, companion.id) }
                        val portrait = remember(owner) {
                            if (withPanel) PortraitPanel(
                                owner, PortraitAlbum(emptyMap(), false, 1L),
                                open = { openedFor = owner }, hide = { error("Already hidden") }
                            ) else null
                        }
                        var input by remember(user) { mutableStateOf(draft) }
                        ChatConversation(
                            userId = user,
                            companionId = companion.id,
                            name = companion.name,
                            avatar = ResolvedCharacterAvatar(null, companion.emoji),
                            userAvatar = null,
                            portrait = portrait,
                            emotion = emotion,
                            life = remember { MutableStateFlow(CompanionLife("熟悉", CompanionRhythm(), listOf("看星星"))) },
                            messages = messages,
                            activeStream = stream,
                            latestStreamingMessageId = stream?.assistantMessageId,
                            isLoading = stream != null,
                            shouldShowTyping = stream != null,
                            drafting = input.isNotBlank(),
                            isOffline = false,
                            isLocalModel = true,
                            onNavigateBack = { exits++ },
                            onMenuClick = { error("Unexpected menu") },
                            onAvatarLongPress = { error("Unexpected details") },
                            onEmotionsClick = { error("Unexpected timeline") },
                            onMessageLongPress = { selected = it },
                            onTraceClick = if (withTrace) ({ traces++ }) else null,
                            snackbarHostState = remember { SnackbarHostState() }
                        ) { immersive ->
                            ChatInputBar(
                                message = input,
                                onMessageChange = { input = it },
                                onSend = { sent = input },
                                isSending = stream != null,
                                showVoiceButton = true,
                                showImageButton = false,
                                onVoiceClick = { voiceCalls++ },
                                immersive = immersive
                            )
                        }
                    }
                }
            }
    }
}
