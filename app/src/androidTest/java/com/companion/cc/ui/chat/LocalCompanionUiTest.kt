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

    @Test fun changingDownloadSizeUpdatesBothSourcesWithoutSwitchingTheActiveModel() {
        val model = LocalModel("current", "current.gguf", "model.gguf", 1185376, "270cba1b", 4096, 1)
        val opened = mutableListOf<String>()
        val browser = object : UriHandler {
            override fun openUri(uri: String) { opened.add(uri) }
        }
        var importing = false
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides browser) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        ModelLibrarySection(ModelLibrary(model.id, listOf(model)), null,
                            transfer = null, onDownload = { _, _ -> fail() }, onStopDownload = { fail() },
                            onImport = { importing = true }, onCancel = {}, onSelect = { fail("模型不应自动切换") },
                            onDelete = {}, onContextSizeChange = { _, _ -> })
                    }
                }
            }
        }
        compose.onNodeWithText("推荐与下载").performScrollTo().performClick()
        for (scale in listOf("3B", "0.5B", "1.5B")) {
            compose.onNodeWithText("更换模型").performScrollTo().performClick()
            compose.onNodeWithText("Qwen2.5 $scale").performScrollTo().performClick()
            val file = "qwen2.5-${scale.lowercase()}-instruct-q4_k_m.gguf"
            compose.onNodeWithText(file).performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("浏览器打开魔搭下载").performScrollTo().performClick()
            compose.onNodeWithContentDescription("浏览器打开Hugging Face下载").performScrollTo().performClick()
            compose.runOnIdle {
                val repo = "Qwen/Qwen2.5-$scale-Instruct-GGUF"
                assertEquals(listOf("https://www.modelscope.cn/models/$repo/resolve/master/$file",
                    "https://huggingface.co/$repo/resolve/main/$file?download=true"), opened)
                opened.clear()
                assertFalse(importing)
            }
        }
        compose.onNodeWithText("导入下载的 GGUF").performScrollTo().performClick()
        compose.onNodeWithText("本地模型推荐").assertDoesNotExist()
        compose.runOnIdle { assertTrue(importing) }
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
