package com.companion.cc.ui.story

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.domain.story.*
import com.companion.cc.ui.theme.AppVisualTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StoryStageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var world by mutableStateOf(StoryWorld("sea", "潮下城", "城只在落潮时显现。", "灯塔亮起，旧船驶进内港。",
        listOf(StoryActor("guide", "阿棠", "守灯人"), StoryActor("guest", "小舟", "访客")),
        "guide", "guest", updatedAt = 1, scene = StoryScene("码头", "清晨")))
    private var submitted: Triple<StoryIntent, String, String?>? = null
    private var draft by mutableStateOf<StoryAction?>(null)
    private var count = 0

    private fun show(dark: Boolean = false) {
        val host = StoryStageHost(
            submit = { intent, line, target -> submitted = Triple(intent, line, target) },
            saveScene = { world = world.saveScene(it, 2); count++ },
            switchRole = { world = world.switchRole(it, 3) },
            addExisting = { error("unexpected import") }, addOriginal = { name, profile -> world = world.addActor(StoryActor("new", name, profile), 4) },
            consumeDraftAction = { draft = null },
            rewindBefore = { id -> val (past, action) = world.rewindBefore(id, 5); world = past; draft = action }
        )
        compose.setContent {
            AppVisualTheme(dark, "normal", VisualCustomization(fluxTheme = if (dark) "dark" else "normal")) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, if (dark) 1f else 1.6f)) {
                    Surface(Modifier.width(if (dark) 380.dp else 320.dp).height(570.dp)) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                            StoryStage(world, StoryWorldUi(ready = true, worlds = listOf(world), selected = world.id,
                                draftAction = draft, usingLocal = !dark), host)
                        }
                    }
                }
            }
        }
    }

    @Test fun largeTextKeepsRoleDraftAndEmptyPassSeparate() {
        show()
        compose.onNodeWithText("本机续写").assertIsDisplayed()
        capture("story-small")
        compose.onNode(hasSetTextAction()).performTextReplacement("留给小舟的话")
        compose.onNodeWithText("说").performClick()
        compose.onNodeWithText("旁观 · 让他们自己演").performClick()
        compose.onNodeWithContentDescription("继续").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(Triple(StoryIntent.PASS, "", null), submitted) }
        compose.onNodeWithText("旁观").performClick()
        compose.onNodeWithText("说 · 对在场的人说话").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("留给小舟的话")
        switchTo("阿棠 · 主角")
        compose.onNodeWithText("我演 · 阿棠").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString("")))
        switchTo("小舟")
        compose.onNode(hasSetTextAction()).assertTextContains("留给小舟的话")
    }

    @Test fun sceneIsSavedOnceAndInvalidatesAHiddenTargetOnlyAfterConfirmation() {
        show(dark = true)
        compose.onNodeWithText("云端续写").assertIsDisplayed()
        compose.onNodeWithText("对谁说").performClick()
        compose.onNodeWithText("小舟").assertDoesNotExist()
        compose.onNodeWithText("阿棠").performClick()
        compose.onNodeWithText("场面").performClick()
        compose.onNodeWithText("退场").performScrollTo().performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(0, count); assertTrue(world.isPresent("guide")) }
        compose.onNodeWithText("场面").performClick()
        compose.onNodeWithText("退场").performScrollTo().performClick()
        compose.onNodeWithText("保存场面").performClick()
        compose.onNodeWithText("对谁说").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("切换我扮演的角色").performScrollTo().performClick()
        compose.onNodeWithText("阿棠 · 主角 · 已离场").assertIsNotEnabled()
        compose.onNodeWithText("关闭").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("这里只有我")
        compose.onNodeWithContentDescription("继续").performClick()
        compose.runOnIdle {
            assertEquals(1, count)
            assertEquals(listOf("guest"), world.scene.present)
            assertEquals(Triple(StoryIntent.SPEAK, "这里只有我", null), submitted)
        }
    }

    @Test fun chapterAfterRecapAndLongReplyCanReachTheActualEndAndRestoreDirectedDraft() {
        val turns = (1..5).map { n -> StoryTurn(StoryAction("t$n", "guest", "第${n}次呼喊", StoryIntent.SPEAK, "guide"),
            listOf(StoryBeat("guide", "你听到了吗？"), StoryBeat(null, "海水漫过石阶。".repeat(36)), StoryBeat(null, "结尾$n")), world.scene) }
        world = world.copy(turns = turns)
        show(dark = true)
        compose.onNodeWithText("第 5 回").assertIsDisplayed()
        capture("story-dark")
        compose.onNodeWithText("回到最新").performClick()
        compose.onNodeWithText("结尾5").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("前情提要 · 前 1 回").assertIsDisplayed()
        compose.onNodeWithText("回到最新").performClick()
        compose.onNodeWithText("结尾5").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        compose.onNodeWithText("第 3 回").assertIsDisplayed()
        compose.onNodeWithContentDescription("改写第 3 回").assertIsDisplayed().performClick()
        compose.onNodeWithText("重写").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("第3次呼喊")
        compose.onNodeWithContentDescription("继续").performClick()
        compose.runOnIdle { assertEquals(Triple(StoryIntent.SPEAK, "第3次呼喊", "guide"), submitted) }
    }

    @Test fun pendingActionCannotChangeCastAndAdditionalRolesStayInTheStory() {
        show()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("切换我扮演的角色").performScrollTo().performClick()
        compose.onNodeWithText("创作新角色入场").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst().performTextInput("小雨")
        compose.onNodeWithText("加入故事").performClick()
        compose.runOnIdle {
            assertTrue(world.isPresent("new"))
            world = world.stage(StoryAction("p", "guest", "走向码头"), 6)
        }
        compose.onNodeWithText("改一下").assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsDisplayed()
        compose.onNodeWithText("场面").assertIsNotEnabled()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("切换我扮演的角色").assertIsNotEnabled()
        compose.onNodeWithText("复制全文").performScrollTo().assertIsDisplayed()
    }

    private fun switchTo(label: String) {
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("切换我扮演的角色").performScrollTo().performClick()
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.filesDir, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
