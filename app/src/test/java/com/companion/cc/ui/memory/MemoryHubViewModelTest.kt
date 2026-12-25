package com.companion.cc.ui.memory

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.dao.MemoryNodeDao
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.ChatCharacter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryHubViewModelTest {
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
        assertEquals(visible.take(3), memoryStars(hidden + visible, scope, now = 10))
        assertTrue(memoryStars(hidden, scope, now = 10).isEmpty())
    }

    @Test
    fun accountAndCharacterChangesClearThePreviousPreviewBeforeNewRowsArrive() = runTest {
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
        val dao = mock<MemoryNodeDao>()
        val repo = mock<MemoryRepository>()
        val custom = MemoryScopeKey.forCharacter("a", "two")
        val next = MemoryScopeKey.forCharacter("b", "one")
        val customRows = MutableSharedFlow<List<MemoryNodeEntity>>()
        val nextRows = MutableSharedFlow<List<MemoryNodeEntity>>()
        whenever(dao.observeActiveCountInScope(scope)).thenReturn(flowOf(36))
        whenever(dao.observeActiveCountInScope(custom)).thenReturn(flowOf(1))
        whenever(dao.observeActiveCountInScope(next)).thenReturn(flowOf(0))
        whenever(repo.observeNodes(eq(scope), eq(""), eq(""), eq("active"), any())).thenReturn(flowOf(listOf(node)))
        whenever(repo.observeNodes(eq(custom), eq(""), eq(""), eq("active"), any())).thenReturn(customRows)
        whenever(repo.observeNodes(eq(next), eq(""), eq(""), eq("active"), any())).thenReturn(nextRows)
        val vm = MemoryHubViewModel(catalog, settings, dao, repo, users)
        var latest: MemoryHubState? = null
        vm.state.onEach { latest = it }.launchIn(backgroundScope)
        runCurrent()
        assertNull(requireNotNull(latest).selected)
        roster.value = listOf(one, two)
        runCurrent()
        assertEquals(36, latest?.count)
        assertEquals(listOf(node), latest?.stars)
        vm.selectCharacter("a", two.id)
        runCurrent()
        assertEquals(two, latest?.selected)
        assertTrue(requireNotNull(latest).stars.isEmpty())
        assertNull(latest?.count)
        customRows.emit(listOf(node.copy(scopeKey = custom)))
        runCurrent()
        assertEquals(custom, latest?.stars?.single()?.scopeKey)
        user.value = "b"
        runCurrent()
        assertEquals(listOf(one), latest?.characters)
        assertNull(latest?.count)
        assertTrue(requireNotNull(latest).stars.isEmpty())
        nextRows.emit(emptyList())
        customRows.emit(listOf(node.copy(scopeKey = custom)))
        runCurrent()
        assertEquals(0, latest?.count)
        assertTrue(requireNotNull(latest).stars.isEmpty())
        roster.value = emptyList()
        runCurrent()
        assertNull(requireNotNull(latest).selected)
    }
}
