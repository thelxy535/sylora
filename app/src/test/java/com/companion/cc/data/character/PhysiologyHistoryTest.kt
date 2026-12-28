package com.companion.cc.data.character

import android.content.Context
import androidx.room.Room
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.CompanionConfigLoader
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.di.NetworkModule
import com.companion.cc.domain.character.BodyEvidence
import com.companion.cc.domain.character.CharacterPromptSource
import com.companion.cc.domain.character.ResolvedCharacterPrompt
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.CustomCharacterRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class PhysiologyHistoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-09-03T23:59:40Z"), ZoneOffset.UTC)
    private val owner = "synthetic-owner"
    private val a = CustomCharacter("fixture-A", owner, "同名", null, "物种：人类", PersonalityTraits.default(), "怕冷", "你好",
        emptyList(), null, null)

    @Test fun `bundled cards opt into daily needs and retain original food and routine details`() {
        val cards = File("src/main/assets/companions.json").reader().use { NetworkModule.provideGson().fromJson(it, CompanionsConfig::class.java) }
        for (card in cards.companions) {
            val body = ResolvedCharacterPrompt(card, CharacterPromptSource.BuiltIn).bodyProfile("")
            val cue = BodyEvidence(body).guidance(clock.millis(), clock.zone)
            assertTrue(card.name, "饥饱：" in cue && "口渴：" in cue && "疲劳与休息：" in cue)
            assertTrue(requireNotNull(card.personality.lifeDetails?.favoriteFood) in cue)
            assertTrue(requireNotNull(card.personality.lifeDetails?.dailyRoutine) in cue)
        }
    }

    @Test fun `reopen retains only permitted sources and current card governs prior evidence`() = runTest {
        val ctx = RuntimeEnvironment.getApplication() as Context
        val file = "body-${UUID.randomUUID()}.db"
        suspend fun <T> withDb(read: suspend (AppDatabase) -> T): T {
            val db = Room.databaseBuilder(ctx, AppDatabase::class.java, file).allowMainThreadQueries().build()
            return try { read(db) } finally { db.close() }
        }
        val users = object : CurrentUserProvider {
            override val userId = MutableStateFlow(owner)
            override suspend fun requireUserId() = owner
        }
        val loader = mock<CompanionConfigLoader>()
        val b = a.copy(id = "fixture-B", description = "远方来客")
        val now = clock.millis()
        try {
            val room = withDb { db ->
                val cards = CustomCharacterRepository(db.customCharacterDao())
                cards.saveCharacter(a); cards.saveCharacter(b)
                val groups = GroupStore(db, clock)
                val id = groups.create(owner, "合成房间", listOf(a.id, b.id), GroupMode.CHAT)
                groups.append(owner, id, b.id, b.name, "我休息了一会。")
                groups.append(owner, id, null, "用户", "我吃饱了。")
                val story = groups.create(owner, "虚构", listOf(a.id, b.id), GroupMode.STORY)
                groups.append(owner, story, a.id, a.name, "我睡醒了。")
                groups.append(owner, id, a.id, a.name, "一起吃饭吗？")
                val profile = DefaultCharacterPromptResolver(loader, users, cards).resolve(a.id).bodyProfile("")
                val history = PhysiologyHistory(db)
                assertFalse("还有饱意" in history.groupCue(owner, a.id, id, profile, now, clock.zone))
                groups.append(owner, id, a.id, a.name, "我吃完饭了。")
                for (row in listOf(
                    listOf("p", owner, a.id, "assistant", "chat", "我喝了水。密语-青石。"),
                    listOf("u", owner, a.id, "user", "chat", "我睡醒了。"),
                    listOf("hidden", owner, a.id, "assistant", "branch:test", "我睡醒了。"),
                    listOf("other", "another", a.id, "assistant", "chat", "我睡醒了。"))) {
                    val (key, uid, who, role, origin) = row
                    db.messageDao().insertMessage(MessageEntity(key, uid, who, role, row.last(), now, origin = origin))
                }
                id
            }
            withDb { db ->
                val cards = CustomCharacterRepository(db.customCharacterDao())
                val resolver = DefaultCharacterPromptResolver(loader, users, cards)
                val history = PhysiologyHistory(db)
                val after = Clock.offset(clock, java.time.Duration.ofSeconds(40))
                suspend fun public(id: String) = history.groupCue(owner, id, room, resolver.resolve(id).bodyProfile(""), after.millis(), after.zone)
                suspend fun personal(id: String) = history.privateCue(owner, id, resolver.resolve(id).bodyProfile(""), after.millis(), after.zone, null, false)
                assertTrue("还有饱意" in public(a.id) && "不太渴" !in public(a.id))
                assertTrue("还有饱意" in personal(a.id) && "不太渴" in personal(a.id) && "歇过后轻松一些" !in personal(a.id))
                assertFalse("密语" in public(a.id) || "密语" in personal(a.id))
                assertTrue("歇过后轻松一些" in public(b.id) && "还有饱意" !in personal(b.id) && "不太渴" !in personal(b.id))
                val profile = resolver.resolve(a.id).bodyProfile("")
                val panel = history.privateSnapshot(owner, a.id, profile, after.millis(), after.zone)
                val group = history.groupSnapshot(owner, a.id, room, profile, after.millis(), after.zone)
                fun com.companion.cc.domain.character.BodySnapshot.level(label: String) = metrics.single { it.label == label }.level!!
                assertTrue(panel.level("口渴感") < group.level("口渴感")) // private drink never enters group context
                assertEquals(panel.level("胰岛素"), group.level("胰岛素")) // witnessed group meal survives reopening
                assertTrue(panel.decision in personal(a.id) && group.decision in public(a.id))
                assertFalse(panel.toString().contains("密语"))
                val otherOwner = history.privateCue("another", a.id, profile, after.millis(), after.zone, null, false)
                assertTrue("歇过后轻松一些" in otherOwner && "不太渴" !in otherOwner && "还有饱意" !in otherOwner)
                cards.saveCharacter(a.copy(description = "机器人。无需进食。无需饮水。依靠充能。", backstory = "",
                    characterBook = listOf(CharacterBookEntry(listOf("薄雾"), "外壳纹路透蓝"))))
                assertTrue("饥饱：" !in personal(a.id) && "口渴：" !in personal(a.id) && "储能：" in public(a.id))
                assertFalse("外壳纹路透蓝" in public(a.id))
                assertTrue("外壳纹路透蓝" in BodyEvidence(resolver.resolve(a.id).bodyProfile("薄雾")).guidance(now, clock.zone))
            }
        } finally { ctx.deleteDatabase(file) }
    }
}
