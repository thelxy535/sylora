package com.companion.cc.ui.memory

import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.repository.MemoryStoryQuery
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.MemoryStory
import com.companion.cc.domain.memory.buildMemoryStory
import com.companion.cc.domain.memory.StoryMessage
import java.time.ZoneOffset
import com.companion.cc.domain.model.ChatCharacter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryHubViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val scope = MemoryScopeKey.forCharacter("a", "one")
    private val node = MemoryNodeEntity(
        "id", scope, "fact", "user", "topic", "title", "content", validFrom = 1, createdAt = 1, updatedAt = 1
    )

    @Test
    fun onlyEligiblePreviewsUseTheThreePlacesInRepositoryOrder() {
        val hidden = listOf(
            node.copy(scopeKey = MemoryScopeKey.forCharacter("b", "one")),
            node.copy(scopeKey = MemoryScopeKey.forCharacter("a", "two")),
            node.copy(status = "pending"), node.copy(status = "deleted"), node.copy(status = "do_not_recall"),
            node.copy(validFrom = 11), node.copy(validUntil = 10), node.copy(title = "", content = " "),
            node.copy(title = "电话"), node.copy(content = "密码"), node.copy(kind = "commitment")
        )
        val visible = (1..4).map { node.copy(id = "id-$it", validFrom = 10, validUntil = 11) }
        assertEquals(visible.take(3), memoryStars((hidden + visible).asSequence(), scope, now = 10))
        assertTrue(memoryStars(hidden.asSequence(), scope, now = 10).isEmpty())
    }

    @Test
    fun accountAndCharacterChangesClearThePreviousPreviewBeforeNewRowsArrive() = runTest(main.dispatcher) {
        val users = mock<CurrentUserProvider>()
        val user = MutableStateFlow("a")
        whenever(users.userId).thenReturn(user)
        val one = ChatCharacter.BuiltIn("one", "One", null, "")
        val two = ChatCharacter.Custom("two", "Two", null, "", "", "a")
        val roster = MutableStateFlow(emptyList<ChatCharacter>())
        val catalog = mock<CharacterCatalog>()
        whenever(catalog.observeCharacters()).thenReturn(roster)
        val settings = mock<SettingsManager>()
        whenever(settings.companionAvatarOverridesFlow).thenReturn(flowOf(emptyMap()))
        val stories = mock<MemoryStoryQuery>()
        val custom = MemoryScopeKey.forCharacter("a", "two")
        val customRows = MutableSharedFlow<MemoryStory>()
        val nextRows = MutableSharedFlow<MemoryStory>()
        val original = buildMemoryStory("a", "one", 10, ZoneOffset.UTC, listOf(node), emptyList(), emptySet(),
            emptyList(), sequenceOf(StoryMessage("photo", "a", "one", "user", 1, "", false, "content://photo")))
        val second = buildMemoryStory("a", "two", 10, ZoneOffset.UTC, listOf(node.copy(scopeKey = custom)),
            emptyList(), emptySet(), emptyList(), emptySequence())
        whenever(stories.observe("a", "one")).thenReturn(flowOf(original))
        whenever(stories.observe("a", "two")).thenReturn(customRows)
        whenever(stories.observe("b", "one")).thenReturn(nextRows)
        val vm = MemoryHubViewModel(catalog, settings, stories, mock(), users)
        var latest: MemoryHubState? = null
        val initial = vm.state.onEach { latest = it }.launchIn(backgroundScope)
        runCurrent()
        assertNull(requireNotNull(latest).selected)
        roster.value = listOf(one, two)
        runCurrent()
        assertEquals("photo", latest?.story?.days?.single()?.album?.single()?.id)
        assertEquals(listOf(node), latest?.stars)
        initial.cancel()
        advanceTimeBy(500)
        assertEquals(listOf(node), vm.state.value?.stars)
        val resumed = vm.state.onEach { latest = it }.launchIn(backgroundScope)
        runCurrent()
        vm.selectCharacter("a", two.id)
        runCurrent()
        assertEquals(two, latest?.selected)
        assertTrue(requireNotNull(latest).stars.isEmpty())
        assertNull(latest?.count)
        assertNull(latest?.story)
        customRows.emit(second)
        runCurrent()
        assertEquals(custom, latest?.stars?.single()?.scopeKey)
        resumed.cancel()
        runCurrent()
        user.value = "b"
        runCurrent()
        assertNull(vm.state.value?.story)
        val returned = vm.state.onEach { latest = it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(listOf(one), latest?.characters)
        assertNull(latest?.count)
        assertTrue(requireNotNull(latest).stars.isEmpty())
        assertNull(latest?.story)
        nextRows.emit(buildMemoryStory("b", "one", 10, ZoneOffset.UTC, emptyList(), emptyList(), emptySet(),
            emptyList(), emptySequence()))
        customRows.emit(second)
        runCurrent()
        assertEquals(0, latest?.count)
        assertTrue(requireNotNull(latest?.story).days.isEmpty())
        assertTrue(requireNotNull(latest).stars.isEmpty())
        roster.value = emptyList()
        runCurrent()
        assertNull(requireNotNull(latest).selected)
        returned.cancel()
        advanceTimeBy(5_001)
        assertNull(vm.state.value)
    }
}
