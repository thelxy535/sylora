package com.companion.cc.data.story

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.story.StoryAction
import com.companion.cc.domain.story.StoryBeat
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryLore
import com.companion.cc.domain.story.StoryScene
import com.companion.cc.domain.story.StoryTurn
import com.companion.cc.domain.story.StoryWorld
import com.companion.cc.domain.story.storyFixture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StoryWorldStoreTest {
    @get:Rule val files = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var legacyScope: CoroutineScope
    private lateinit var legacy: DataStore<Preferences>
    private lateinit var store: StoryWorldStore

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context,
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        legacyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        legacy = PreferenceDataStoreFactory.create(scope = legacyScope) {
            File(files.root, "story_worlds.preferences_pb")
        }
        store = StoryWorldStore(database, legacy)
    }

    @After
    fun tearDown() = runBlocking {
        legacyScope.coroutineContext.job.cancelAndJoin()
        database.close()
    }

    @Test
    fun `staged action survives reopening and retry commits only once in the right account`() = runTest {
        val a = storyFixture()
        val b = storyFixture().copy(title = "另一人的故事")
        val action = StoryAction("pending", "guest", "我去看灯塔")
        val revised = action.copy(id = "revised", text = "我先看看台阶")
        store.create("owner-a", a)
        store.create("owner-b", b)
        assertEquals(action, store.update("owner-a", a.id) { it.stage(action, 1) }.pending)
        assertEquals(revised, store.update("owner-a", a.id) { it.revisePending(action, revised, 2) }.pending)

        val reopened = StoryWorldStore(database, legacy)
        val pending = reopened.observe("owner-a").first().single()
        assertEquals(revised, pending.pending)
        assertEquals(emptyList<Any>(), pending.turns)
        assertEquals(listOf(b), reopened.observe("owner-b").first())
        val stale = runCatching { reopened.update("owner-a", a.id) { it.finish(action, listOf(StoryBeat(null, "旧的续写")), 3) } }
        assertTrue(stale.isFailure)
        val invalid = runCatching { reopened.update("owner-a", a.id) { it.finish(revised, listOf(StoryBeat("guest", "代写")), 3) } }
        assertTrue(invalid.isFailure)
        assertEquals(revised, reopened.observe("owner-a").first().single().pending)
        val saved = reopened.update("owner-a", a.id) { it.finish(revised, listOf(StoryBeat("guide", "进来。")), 4) }
        assertNull(saved.pending)
        assertEquals(revised, saved.turns.single().action)
        val duplicate = runCatching { reopened.update("owner-a", a.id) { it.finish(revised, listOf(StoryBeat(null, "重复")), 5) } }
        assertTrue(duplicate.isFailure)
        assertEquals(listOf(saved), reopened.observe("owner-a").first())
        reopened.delete("owner-a", a.id)
        assertTrue(reopened.observe("owner-a").first().isEmpty())
        assertEquals(listOf(b), reopened.observe("owner-b").first())
    }

    @Test
    fun `every story field round-trips through room including pending scene and lore`() = runTest {
        val world = storyFixture().copy(
            pending = StoryAction("pending", "guest", "我点亮灯", com.companion.cc.domain.story.StoryIntent.SPEAK, "guide"),
            scene = StoryScene("灯塔", "落潮", listOf("guide", "guest")),
            lore = listOf(StoryLore("lore", listOf("灯塔"), "灯亮时潮水退去")),
            suggestions = listOf("先看清台阶")
        )
        store.create("owner", world)

        assertEquals(world, store.stories("owner").single())
        assertEquals(world, store.observe("owner").first().single())
    }

    @Test
    fun `capacity limit blocks extra stories without touching saved ones`() = runTest {
        repeat(StoryLimits.WORLDS) { index ->
            store.create("owner", storyFixture().copy(id = "w$index", updatedAt = index.toLong()))
        }
        val error = runCatching { store.create("owner", storyFixture().copy(id = "overflow")) }.exceptionOrNull()
        assertTrue(error is IllegalStateException && error.message.orEmpty().contains("最多保存"))
        assertEquals(StoryLimits.WORLDS, store.stories("owner").size)

        store.create("other", storyFixture())
        assertEquals(1, store.stories("other").size)
    }

    @Test
    fun `legacy datastore blob is imported once and a deleted story never comes back`() = runTest {
        val legacyWorld = storyFixture()
        seedLegacy("owner", listOf(legacyWorld))

        assertEquals(listOf(legacyWorld), store.observe("owner").first())

        store.delete("owner", legacyWorld.id)
        assertTrue(store.observe("owner").first().isEmpty())
        assertTrue(StoryWorldStore(database, legacy).observe("owner").first().isEmpty())
        assertNull(legacy.data.first()[stringPreferencesKey("worlds:owner")])
    }

    @Test
    fun `interrupted legacy import replays without duplicating or overwriting the local copy`() = runTest {
        // A crash between the row insert and the blob cleanup leaves both sides in place.
        val local = storyFixture().copy(title = "本机新标题", updatedAt = 99)
        database.storyWorldDao().insert(
            StoryWorldEntity("owner", local.id, local.updatedAt, local.favorite, json.encodeToString(local))
        )
        seedLegacy("owner", listOf(storyFixture().copy(title = "旧标题", updatedAt = 1)))

        assertEquals(listOf(local), store.observe("owner").first())

        // Replay: marker lost, blob still there, nothing new may appear.
        seedLegacy("owner", listOf(storyFixture().copy(title = "旧标题", updatedAt = 1)))
        legacy.edit { it.remove(booleanPreferencesKey("migrated:owner")) }
        assertEquals(listOf(local), StoryWorldStore(database, legacy).observe("owner").first())
    }

    @Test
    fun `legacy import leaves other accounts untouched`() = runTest {
        seedLegacy("neighbour", listOf(storyFixture().copy(id = "neighbour-world")))

        assertTrue(store.observe("owner").first().isEmpty())
        assertEquals(
            listOf(storyFixture().copy(id = "neighbour-world")),
            legacy.data.first()[stringPreferencesKey("worlds:neighbour")]?.let {
                json.decodeFromString<List<StoryWorld>>(it)
            }
        )
    }

    @Test
    fun `old saves without newer fields stay readable and playable`() = runTest {
        val oldSave = """
            [{"id":"old","title":"旧档","setting":"城只在落潮时露出","opening":"",
              "cast":[{"id":"guide","name":"阿棠","description":"看守灯塔"},
                      {"id":"guest","name":"小舟","description":""}],
              "protagonistId":"guide","playerId":"guest","updatedAt":5,
              "scene":{"location":"灯塔","time":"夜","present":["guide"]},
              "pending":{"id":"a","actorId":"guide","text":"先上台阶"}}]
        """.trimIndent()
        legacy.edit { it[stringPreferencesKey("worlds:owner")] = oldSave }

        val world = store.observe("owner").first().single()

        assertEquals("old", world.id)
        assertEquals(5L, world.updatedAt)
        assertEquals(emptyList<StoryTurn>(), world.turns)
        assertEquals(emptyList<StoryLore>(), world.lore)
        // Lost player presence and a pending action owned by another actor must not
        // drop the save; the read path normalizes it back into a playable state.
        assertTrue(world.isPresent(world.playerId))
        assertEquals("guide", world.playerId)
        assertEquals(StoryAction("a", "guide", "先上台阶"), world.pending)
    }

    @Test
    fun `restore keeps the local story on conflict and counts it as skipped`() = runTest {
        val local = storyFixture().copy(title = "本机标题", updatedAt = 3)
        store.create("owner", local)

        val report = store.restore(
            "owner",
            listOf(
                local.copy(title = "备份标题"),
                storyFixture().copy(id = "new-one", title = "备份新故事")
            )
        )

        assertEquals(1, report.imported)
        assertEquals(1, report.skippedLocal)
        assertEquals("本机标题", store.stories("owner").first { it.id == local.id }.title)
        assertEquals(2, store.stories("owner").size)
    }

    @Test
    fun `restore that would overflow capacity is refused instead of dropping stories`() = runTest {
        repeat(StoryLimits.WORLDS - 1) { index ->
            store.create("owner", storyFixture().copy(id = "saved$index", title = "已存$index"))
        }
        val before = store.stories("owner")

        val error = runCatching {
            store.restore(
                "owner",
                listOf(
                    storyFixture().copy(id = "new-one", title = "备份新故事"),
                    storyFixture().copy(id = "new-two", title = "又一个")
                )
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException && error.message.orEmpty().contains("上限"))
        assertEquals(before, store.stories("owner"))
    }

    @Test
    fun `legacy blob is kept when the account has no room for its remaining stories`() = runTest {
        val legacyWorlds = (0..StoryLimits.WORLDS).map { index ->
            storyFixture().copy(id = "a$index", title = "旧档$index", updatedAt = index.toLong())
        }
        seedLegacy("owner", legacyWorlds)

        // Only 12 fit; the blob must stay behind rather than be deleted as "imported".
        val shown = store.observe("owner").first()
        assertEquals(StoryLimits.WORLDS, shown.size)
        assertFalse(shown.any { it.id == "a0" })
        assertTrue(legacy.data.first().contains(stringPreferencesKey("worlds:owner")))

        // Backup export refuses instead of producing an archive that silently lacks it.
        val error = runCatching { store.stories("owner") }.exceptionOrNull()
        assertTrue(error is IllegalStateException && error.message.orEmpty().contains("旧版故事存档"))

        // Freeing one slot lets the waiting legacy story in on the next touch.
        store.delete("owner", "a${StoryLimits.WORLDS}")
        val after = store.stories("owner")
        assertEquals(StoryLimits.WORLDS, after.size)
        assertTrue(after.any { it.id == "a0" })
        assertFalse(after.any { it.id == "a${StoryLimits.WORLDS}" })
        assertNull(legacy.data.first()[stringPreferencesKey("worlds:owner")])
    }

    @Test
    fun `restore never reads or marks the legacy blob and keeps accounts separate`() = runTest {
        seedLegacy("owner", listOf(storyFixture().copy(id = "legacy-world")))
        val incoming = listOf(storyFixture().copy(id = "imported", title = "来自备份"))

        val report = store.restore("owner", incoming)

        assertEquals(1, report.imported)
        // The legacy blob stays a separate step: restore must not drain or mark it.
        assertTrue(legacy.data.first().contains(stringPreferencesKey("worlds:owner")))
        assertEquals(incoming, store.stories("owner").filter { it.id == "imported" })
        assertFalse(store.observe("other").first().any { it.id == "imported" })
    }

    @Test
    fun `update rejects unknown stories and identity changes`() = runTest {
        val world = storyFixture()
        store.create("owner", world)

        val missing = runCatching { store.update("other", world.id) { it } }.exceptionOrNull()
        assertTrue(missing is IllegalStateException && missing.message.orEmpty().contains("找不到"))

        val rekeyed = runCatching { store.update("owner", world.id) { it.copy(id = "other-id") } }.exceptionOrNull()
        assertTrue(rekeyed is IllegalStateException)
        assertEquals(listOf(world), store.stories("owner"))
    }

    @Test fun `an unreadable old save cannot be overwritten or exported as an empty account`() = runTest {
        val source = stringPreferencesKey("worlds:owner")
        legacy.edit { it[source] = "[{" }
        assertTrue(runCatching { store.stories("owner") }.exceptionOrNull() is kotlinx.serialization.SerializationException)
        assertTrue(runCatching { store.create("owner", storyFixture()) }.exceptionOrNull() is kotlinx.serialization.SerializationException)
        assertEquals("[{", legacy.data.first()[source])
        assertEquals(0, database.storyWorldDao().count("owner"))
        seedLegacy("owner", listOf(storyFixture()))
        assertEquals(listOf(storyFixture()), store.stories("owner"))
    }

    private suspend fun seedLegacy(owner: String, worlds: List<StoryWorld>) {
        val raw = json.encodeToString(worlds)
        legacy.edit { it[stringPreferencesKey("worlds:$owner")] = raw }
    }
}
