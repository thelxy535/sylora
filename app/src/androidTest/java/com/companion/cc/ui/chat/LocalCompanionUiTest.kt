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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.data.theme.PortraitAlbum
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.Mood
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
        val model = LocalModel("model", "stories260K.gguf", "model.gguf", 1185376, "270cba1b", 4096, 1)
        compose.setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ModelLibrarySection(ModelLibrary(selected.value, listOf(model)), null,
                            onImport = {}, onCancel = {}, onSelect = { selected.value = it }, onDelete = {})
                    }
                }
            }
        }
        compose.onNodeWithText("导入 GGUF").assertIsDisplayed()
        compose.onNodeWithContentDescription("删除 stories260K.gguf").assertDoesNotExist()
        capture("library")
        compose.onNodeWithText("云端服务").performClick()
        compose.onNodeWithText("切换到云端？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals("model", selected.value) }
        compose.onNodeWithText("云端服务").performClick()
        compose.onNodeWithText("切换到云端").performClick()
        compose.onNodeWithContentDescription("删除 stories260K.gguf").assertExists()
    }

    @Test fun portraitSwitchesOnReplyAndCanBeHidden() {
        val neutral = picture(false)
        val reply = picture(true)
        try {
            val visible = mutableStateOf(true)
            val replying = mutableStateOf(false)
            val emotion = MutableStateFlow(EmotionalState(Mood.CALM, 1f, 0.5f, 0f))
            val files = mapOf(PortraitSlot.NEUTRAL to neutral, PortraitSlot.REPLYING to reply)
            compose.setContent {
                MaterialTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Column {
                            PortraitStage(PortraitPanel(PortraitOwner("test", "character"),
                                PortraitAlbum(files, visible.value, 1L), {}, { visible.value = false }), emotion, replying.value)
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
            compose.onNodeWithContentDescription("隐藏角色立绘").performClick()
            compose.onNodeWithContentDescription("角色立绘 · 回复中").assertDoesNotExist()
        } finally {
            neutral.delete()
            reply.delete()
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
