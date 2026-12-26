package com.companion.cc.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.data.theme.PortraitAlbum
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.data.theme.avatarFixture
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.data.local.repository.ModelTransfer
import com.companion.cc.data.local.repository.TransferPhase
import com.companion.cc.domain.model.dailyModel
import com.companion.cc.domain.model.lightModel
import com.companion.cc.ui.onboarding.LocalModelShortcut
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.settings.ModelDownloadsDialog
import com.companion.cc.ui.settings.ModelLibrary
import com.companion.cc.ui.settings.ModelLibrarySection
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LocalCompanionUiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun currentModelIsProtectedAndCloudRequiresConsent() {
        val selected = mutableStateOf<String?>("model")
        val model = mutableStateOf(LocalModel("model", "stories260K.gguf", "model.gguf", 1185376, "270cba1b", 4096, 1))
        compose.setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ModelLibrarySection(ModelLibrary(selected.value, listOf(model.value)), null,
                            transfer = null, onDownload = { _, _ -> fail() }, onStopDownload = { fail() },
                            onImport = {}, onCancel = {}, onSelect = { selected.value = it }, onDelete = {},
                            onContextSizeChange = { id, size ->
                                assertEquals(model.value.id, id)
                                model.value = model.value.copy(contextSize = size)
                            })
                    }
                }
            }
        }
        compose.onNodeWithText("导入 GGUF").assertIsDisplayed()
        compose.onNodeWithContentDescription("删除 stories260K.gguf").assertDoesNotExist()
        capture("library")
        compose.onNodeWithText("上下文 · 4096 词元").performScrollTo().performClick()
        compose.onNodeWithText("2048 词元").performClick()
        compose.onNodeWithText("上下文 · 2048 词元").assertExists()
        compose.onNodeWithText("云端服务").performScrollTo().performClick()
        compose.onNodeWithText("切换到云端？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals("model", selected.value) }
        compose.onNodeWithText("云端服务").performClick()
        compose.onNodeWithText("切换到云端").performClick()
        compose.onNodeWithContentDescription("删除 stories260K.gguf").assertExists()
    }

    private val roomy = LocalModelMemory(8L shl 30, 6L shl 30, 256L shl 20, false, true)
    private val installedDaily = LocalModel("installed", dailyModel.fileName, "model.gguf", dailyModel.bytes, dailyModel.sha256, 4096, 1)

    @Test fun shortcutWaitsForTheLibraryAndDoesNotStartADownloadOnOpen() {
        val setup = mutableStateOf<SetupAction?>(null)
        val library = mutableStateOf<ModelLibrary?>(null)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LocalModelShortcut { setup.value = SetupAction.DOWNLOAD }
                    ModelLibrarySection(library.value, null, null, onDownload = { _, _ -> fail() },
                        onStopDownload = { fail() }, onImport = { fail() }, onCancel = { fail() },
                        onSelect = { fail() }, onDelete = { fail() }, onContextSizeChange = { _, _ -> fail() },
                        setup = setup.value, onSetupHandled = { setup.value = null })
                }
            }
        }
        compose.onNodeWithContentDescription("本地模型推荐与下载").performClick()
        compose.onNodeWithText("正在读取模型库…").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(SetupAction.DOWNLOAD, setup.value)
            library.value = ModelLibrary(null, emptyList())
        }
        if (android.os.Process.is64Bit()) {
            compose.onNodeWithContentDescription("应用内下载").assertIsDisplayed()
            compose.onNodeWithText("浏览器下载").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("关闭推荐").performClick()
        } else {
            compose.onNodeWithText("当前为 32 位进程", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("导入 GGUF").assertIsNotEnabled()
        }
        compose.onNodeWithContentDescription("应用内下载").assertDoesNotExist()
        compose.runOnIdle { assertNull(setup.value); assertNull(library.value?.activeId) }
    }

    @Test fun selectedSourceDrivesBrowserClipboardAndAppDownload() {
        val opened = mutableListOf<String>()
        val downloads = mutableListOf<Pair<String, String>>()
        var copied: AnnotatedString? = null
        var importing = false
        var rejectBrowser = false
        val clipboard = object : ClipboardManager {
            override fun getText() = copied
            override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
        }
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                if (rejectBrowser) throw IllegalArgumentException("No browser")
                opened += uri
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides browser, LocalClipboardManager provides clipboard) {
                MaterialTheme {
                    ModelDownloadsDialog(roomy, ModelLibrary(null, emptyList()), null,
                        onDownload = { model, source -> downloads += model.sha256 to source }, onStop = { fail() },
                        onDismiss = { fail() }, onImport = { importing = true }, onSelect = { fail() })
                }
            }
        }
        compose.onNodeWithText(dailyModel.fileName).assertDoesNotExist()
        compose.onNodeWithContentDescription("应用内下载").assertIsDisplayed()
        compose.onNodeWithText("更换模型").performScrollTo().performClick()
        compose.onNodeWithText(lightModel.name).performScrollTo().performClick()
        compose.onNodeWithText("推荐理由与模型详情").performScrollTo().performClick()
        compose.onNodeWithText(lightModel.fileName).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回推荐").performClick()
        for ((name, url) in lightModel.sources) {
            compose.onNodeWithText("更换来源").performScrollTo().performClick()
            compose.onNodeWithText(name).performScrollTo().performClick()
            compose.onNodeWithText("浏览器下载").performScrollTo().performClick()
            compose.onNodeWithText("复制链接").performScrollTo().performClick()
            compose.onNodeWithContentDescription("应用内下载").performScrollTo().performClick()
            compose.runOnIdle {
                assertEquals(url, opened.single())
                assertEquals(url, copied?.text)
                assertEquals(lightModel.sha256 to name, downloads.single())
                opened.clear(); downloads.clear()
            }
        }
        compose.runOnIdle { rejectBrowser = true; copied = null }
        compose.onNodeWithText("浏览器下载").performScrollTo().performClick()
        compose.onNodeWithText("无法打开浏览器", substring = true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertNull(copied); assertFalse(importing) }
        compose.onNodeWithText("复制链接").performScrollTo().performClick()
        compose.onNodeWithContentDescription("导入 GGUF").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(lightModel.sources.getValue("Hugging Face"), copied?.text); assertTrue(importing) }
    }

    @Test fun completedDownloadOffersActivationOnlyAfterLibraryPublishesTheFile() {
        val library = mutableStateOf(ModelLibrary(null, emptyList()))
        val transfer = mutableStateOf<ModelTransfer?>(null)
        compose.setContent {
            MaterialTheme {
                ModelDownloadsDialog(roomy, library.value, transfer.value,
                    onDownload = { model, source -> transfer.value = ModelTransfer(model, source, TransferPhase.DOWNLOADING) },
                    onStop = { fail() }, onDismiss = { fail() }, onImport = { fail() },
                    onSelect = { library.value = library.value.copy(activeId = it) })
            }
        }
        compose.onNodeWithContentDescription("应用内下载").performClick()
        compose.onNodeWithText("暂停").assertExists()
        compose.runOnIdle { transfer.value = transfer.value!!.copy(phase = TransferPhase.COMPLETE, bytes = dailyModel.bytes) }
        compose.onNodeWithContentDescription("启用本地模型").assertDoesNotExist()
        compose.runOnIdle { library.value = ModelLibrary(null, listOf(installedDaily)) }
        compose.onNodeWithContentDescription("应用内下载").assertDoesNotExist()
        compose.runOnIdle { assertNull(library.value.activeId) }
        compose.onNodeWithContentDescription("启用本地模型").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(installedDaily.id, library.value.activeId) }
        compose.onNodeWithText("当前正在使用此模型").assertExists()
        compose.onNodeWithContentDescription("启用本地模型").assertDoesNotExist()
    }

    @Test fun restoredTransferLocksModelUntilDiscardAndRetriesSelectedMirror() {
        val transfer = mutableStateOf<ModelTransfer?>(null)
        val starts = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ModelDownloadsDialog(roomy, ModelLibrary(null, emptyList()), transfer.value,
                    onDownload = { model, source ->
                        assertEquals(lightModel.sha256, model.sha256)
                        starts += source
                        transfer.value = transfer.value!!.copy(source = source, phase = TransferPhase.DOWNLOADING)
                    }, onStop = { discard -> transfer.value = if (discard) null else transfer.value!!.copy(phase = TransferPhase.PAUSED) },
                    onDismiss = { fail() }, onImport = { fail() }, onSelect = { fail() })
            }
        }
        compose.runOnIdle { transfer.value = ModelTransfer(lightModel, "Hugging Face", TransferPhase.PAUSED, 1024) }
        compose.onNodeWithText("更换模型").assertIsNotEnabled()
        compose.onNodeWithText("继续或换源").assertDoesNotExist()
        compose.onNodeWithContentDescription("继续下载").performClick()
        compose.onNodeWithText("暂停").performScrollTo().performClick()
        compose.onNodeWithContentDescription("继续下载").assertExists()
        compose.runOnIdle { transfer.value = transfer.value!!.copy(phase = TransferPhase.FAILED) }
        compose.onNodeWithText("更换模型").assertIsNotEnabled()
        compose.onNodeWithText("更换来源").performScrollTo().performClick()
        compose.onNodeWithText("魔搭").performScrollTo().performClick()
        compose.onNodeWithContentDescription("重试下载").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("Hugging Face", "魔搭"), starts) }
        compose.onNodeWithText("取消并清除").performScrollTo().performClick()
        compose.onNodeWithText("更换模型").assertIsEnabled().performScrollTo().performClick()
        compose.onNodeWithText(dailyModel.name).performScrollTo().performClick()
        compose.onNodeWithContentDescription("应用内下载").assertExists()
    }

    @Test fun reopenedCompletedModelWithMemoryWarningNeedsSeparateConfirmation() {
        val tight = LocalModelMemory(2L shl 30, 512L shl 20, 256L shl 20, true, true)
        val selections = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ModelDownloadsDialog(tight, ModelLibrary(null, listOf(installedDaily)),
                    ModelTransfer(dailyModel, "魔搭", TransferPhase.COMPLETE, dailyModel.bytes),
                    onDownload = { _, _ -> fail() }, onStop = { fail() }, onDismiss = { fail() },
                    onImport = { fail() }, onSelect = { selections += it })
            }
        }
        compose.onNodeWithContentDescription("启用本地模型").performScrollTo().performClick()
        compose.onNodeWithText("暂不启用").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(selections.isEmpty()) }
        compose.onNodeWithContentDescription("启用本地模型").performScrollTo().performClick()
        compose.onNodeWithContentDescription("仍然启用").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(installedDaily.id), selections) }
    }

    @Test fun portraitSwitchesOnReplyAndCanBeHidden() {
        val neutral = picture(false)
        val reply = picture(true)
        try {
            val visible = mutableStateOf(true)
            val replying = mutableStateOf(false)
            val emotion = MutableStateFlow(EmotionalState(Mood.CALM, 1f, 0.5f, 0f))
            val files = mapOf(PortraitSlot.NEUTRAL to neutral, PortraitSlot.REPLYING to reply, PortraitSlot.HAPPY to reply)
            val latest = mutableStateOf<Message?>(null)
            compose.setContent {
                MaterialTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Column {
                            PortraitStage(PortraitPanel(PortraitOwner("test", "character"),
                                PortraitAlbum(files, visible.value, 1L), {}, { visible.value = false }), emotion, replying.value, latest.value)
                        }
                    }
                }
            }
            compose.onNodeWithContentDescription("角色立绘 · 日常").assertIsDisplayed()
            compose.runOnIdle { replying.value = true }
            compose.onNodeWithContentDescription("角色立绘 · 回复中").assertIsDisplayed()
            compose.waitUntil(10000) {
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                val pixel = image.getPixel(image.width / 2, (image.height * 0.17f).toInt())
                Color.blue(pixel) - Color.red(pixel) > 60
            }
            capture("portrait")
            compose.runOnIdle {
                replying.value = false
                latest.value = Message("answer", "test", "character", MessageRole.ASSISTANT, "好呀", System.currentTimeMillis(), action = "轻轻笑了笑")
            }
            compose.onNodeWithContentDescription("角色立绘 · 开心").assertIsDisplayed()
            compose.mainClock.advanceTimeBy(3500)
            compose.onNodeWithContentDescription("角色立绘 · 日常").assertIsDisplayed()
            compose.onNodeWithContentDescription("隐藏角色立绘").performClick()
            compose.onNodeWithContentDescription("角色立绘 · 日常").assertDoesNotExist()
        } finally {
            neutral.delete()
            reply.delete()
        }
    }

    @Test fun liveAvatarRendersInsideStageAndCanBeHidden() {
        val zip = File.createTempFile("dynamic", ".zip", context.cacheDir)
        try {
            avatarFixture(zip)
            val visible = mutableStateOf(true)
            val emotion = MutableStateFlow(EmotionalState(Mood.CALM, 1f, 0.5f, 0f))
            compose.setContent {
                MaterialTheme {
                    Surface(Modifier.fillMaxSize()) {
                        val panel = PortraitPanel(PortraitOwner("test", "mesh"),
                            PortraitAlbum(emptyMap(), visible.value, 1L, zip, true), {}, { visible.value = false })
                        ImmersivePortrait(panel, emotion, false, Modifier.fillMaxSize(), null)
                    }
                }
            }
            val avatar = hasContentDescription("Live2D 动态形象")
            compose.waitUntil(10000) { compose.onAllNodes(avatar).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(avatar).assertIsDisplayed().performClick()
            capture("dynamic")
            compose.onNodeWithContentDescription("隐藏动态形象").performClick()
            compose.onNode(avatar).assertDoesNotExist()
        } finally {
            zip.delete()
        }
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.filesDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // Two original geometric test images; compare rendered pixels, not just Compose semantics.
    private fun picture(reply: Boolean): File {
        val bitmap = Bitmap.createBitmap(240, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (reply) 0xff5686eb.toInt() else 0xffc76c57.toInt() }
        canvas.drawPath(Path().apply {
            moveTo(30f, 153f); lineTo(32f, 40f); lineTo(117f, 106f); lineTo(208f, 40f); lineTo(210f, 153f); close()
        }, paint)
        canvas.drawOval(19f, 83f, 221f, 250f, paint)
        paint.color = Color.WHITE
        for (x in listOf(79f, 161f)) canvas.drawCircle(x, 152f, 10f, paint)
        if (reply) canvas.drawCircle(120f, 193f, 13f, paint)
        val file = File.createTempFile("portrait", ".png", context.cacheDir)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }
}
