package com.companion.cc.ui.screens

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.ui.group.GroupBubble
import com.companion.cc.ui.home.ChatListItem
import com.companion.cc.ui.home.HomeCharacterItem
import com.companion.cc.ui.home.HomeConversations
import com.companion.cc.ui.memory.MemoryOrbit
import com.companion.cc.ui.theme.AppVisualTheme
import java.io.File
import org.junit.Rule
import org.junit.Test

/** Render-only evidence with synthetic rows; no repository, model, or user state is used. */
class VisualRenderScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val companion = ChatCharacter.BuiltIn("synthetic-x", "小璨", null, "夜航与星图")
    private val other = ChatCharacter.BuiltIn("synthetic-y", "白夜", null, "安静的记录者")
    private val message = Message("synthetic-message", "synthetic-user", companion.id, MessageRole.ASSISTANT,
        "今晚沿着弦光走到湖边。", timestamp = 1_700_000_000_000L)

    @Test fun homeOriginalCompositionLightNarrowLargeText() {
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                    Surface(Modifier.width(320.dp).fillMaxHeight()) {
                        HomeConversations(
                            conversations = listOf(HomeCharacterItem(companion, message, true, hasUnreadMessage = true),
                                HomeCharacterItem(other, message.copy(companionId = other.id), false)),
                            avatarOverrides = emptyMap(), localModel = true, query = null, onNewChat = {},
                            latest = HomeCharacterItem(companion, message, true, hasUnreadMessage = true), summary = null,
                            matches = null, searchFailed = false, onMessageSelected = { _, _ -> },
                            onPin = {}, onMute = {}, onOpenModels = {}, onOpen = {}
                        )
                    }
                }
            }
        }
        save("home-light-narrow-large")
    }

    @Test fun homeIdentityBloomDarkWide() {
        compose.setContent {
            AppVisualTheme(true, "glacier", VisualCustomization(fluxTheme = "glacier")) {
                Surface(Modifier.width(400.dp).fillMaxHeight()) {
                    HomeConversations(
                        conversations = listOf(HomeCharacterItem(companion, message, true, hasUnreadMessage = true)),
                        avatarOverrides = emptyMap(), localModel = true, query = null, onNewChat = {},
                        latest = HomeCharacterItem(companion, message, true, hasUnreadMessage = true), summary = null,
                        matches = null, searchFailed = false, onMessageSelected = { _, _ -> },
                        onPin = {}, onMute = {}, onOpenModels = {}, onOpen = {}
                    )
                }
            }
        }
        save("home-identity-dark-wide")
    }

    @Test fun groupSpeechRelayDark() {
        compose.setContent {
            AppVisualTheme(true, "normal", VisualCustomization(fluxTheme = "dark")) {
                Surface(Modifier.width(360.dp).fillMaxHeight()) {
                    Column {
                        GroupBubble(GroupLine("synthetic-line", companion.id, companion.name, "（挥了挥手）我正准备去食堂吃饭。", 1),
                            companion, GroupMode.CHAT, true, {}, {})
                        GroupBubble(GroupLine("synthetic-user-line", null, "我", "那就现在出发。", 2),
                            null, GroupMode.CHAT, true, {}, {})
                    }
                }
            }
        }
        save("group-speech-dark")
    }

    @Test fun memoryConstellationLight() {
        val now = 1_700_000_000_000L
        val nodes = listOf(
            MemoryNodeEntity("synthetic-a", "synthetic-scope", "fact", "user", "synthetic-user", "湖边的夜航",
                "沿着弦光走到湖边", 80, .9, now, null, "active", now, now),
            MemoryNodeEntity("synthetic-b", "synthetic-scope", "preference", "user", "synthetic-user", "喜欢安静的路",
                "不喜欢拥挤的地方", 60, .8, now, null, "active", now, now)
        )
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                Surface(Modifier.width(360.dp).fillMaxHeight()) {
                    MemoryOrbit(nodes, nodes.first(), nodes.size, {}, {}, {}, {}) {}
                }
            }
        }
        save("memory-constellation-light")
    }

    private fun save(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = InstrumentationRegistry.getInstrumentation().targetContext
            .getExternalFilesDir("sylora-screenshots") ?: error("external screenshot directory unavailable")
        directory.mkdirs()
        File(directory, "$name.png").outputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    }
}
