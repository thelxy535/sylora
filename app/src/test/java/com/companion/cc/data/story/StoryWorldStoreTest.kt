package com.companion.cc.data.story

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.companion.cc.domain.story.StoryAction
import com.companion.cc.domain.story.StoryBeat
import com.companion.cc.domain.story.storyFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoryWorldStoreTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun `staged action survives reopening and retry commits only once in the right account`() = runBlocking {
        val file = File(files.newFolder(), "story.preferences_pb")
        val first = SupervisorJob()
        val second = SupervisorJob()
        val a = storyFixture()
        val b = storyFixture().copy(title = "另一人的故事")
        val action = StoryAction("pending", "guest", "我去看灯塔")
        val revised = action.copy(id = "revised", text = "我先看看台阶")
        try {
            val initial = StoryWorldStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(first + Dispatchers.IO)) { file })
            initial.create("owner-a", a)
            initial.create("owner-b", b)
            assertEquals(action, initial.update("owner-a", a.id) { it.stage(action, 1) }.pending)
            assertEquals(revised, initial.update("owner-a", a.id) { it.revisePending(action, revised, 2) }.pending)
            first.cancelAndJoin()

            val reopened = StoryWorldStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(second + Dispatchers.IO)) { file })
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
        } finally {
            first.cancelAndJoin()
            second.cancelAndJoin()
        }
    }
}
