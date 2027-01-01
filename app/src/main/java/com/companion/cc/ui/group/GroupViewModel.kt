package com.companion.cc.ui.group

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.group.GroupReplyRevoked
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.ActivityConflict
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupResponder
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal data class GroupState(
    val owner: String = "",
    val rooms: List<GroupRoom> = emptyList(),
    val characters: List<ChatCharacter> = emptyList(),
    val selected: String? = null,
    val lines: List<GroupLine> = emptyList(),
    val hasOlder: Boolean = false,
    val editing: Boolean = false,
    val saving: Boolean = false,
    val generating: Boolean = false,
    val speaker: String? = null,
    val partial: String = "",
    val draft: String = "",
    val target: String? = null,
    val error: String? = null,
    val model: String? = null,
    val ready: Boolean = false
) {
    val room get() = rooms.find { it.id == selected }
}

@HiltViewModel
internal class GroupViewModel @Inject constructor(
    private val users: CurrentUserProvider,
    private val store: GroupStore,
    catalog: CharacterCatalog,
    private val responder: GroupResponder,
    private val settings: SettingsManager
) : ViewModel() {
    private val state = MutableStateFlow(GroupState())
    val ui = state.asStateFlow()
    private var generation: Job? = null
    private var mutation: Job? = null
    private var history: Job? = null
    private var limit = PAGE
    private data class Draft(val text: String, val target: String?)
    private val drafts = mutableMapOf<String, Draft>()
    // A -> B -> A is still a different visit. A suspended confirmation belongs to its original visit.
    private var visit = 0L

    init {
        viewModelScope.launch {
            users.userId.collectLatest { owner ->
                visit++
                stop()
                mutation?.cancel()
                history?.cancel()
                drafts.clear()
                state.value = GroupState(owner = owner)
                combine(store.rooms(owner), catalog.observeCharacters(), settings.localModelIdFlow) { rooms, all, model ->
                    Triple(rooms, all.filter { it !is ChatCharacter.Custom || it.userId == owner }, model)
                }.catch { state.update { it.copy(error = "无法读取群聊，请返回后重试") } }
                    .collect { (rooms, characters, model) ->
                        val old = state.value
                        val active = rooms.find { it.id == old.selected }
                        if (old.selected != null && active == null && !old.saving) select(null)
                        drafts.keys.removeAll { id -> rooms.none { it.id == id } }
                        if (old.generating && (model != old.model || active?.memberIds != old.room?.memberIds ||
                                active?.memberIds?.any { id -> characters.none { it.id == id } } == true)) stop()
                        state.update { it.copy(rooms = rooms, characters = characters, model = model, ready = true) }
                    }
            }
        }
    }

    fun select(id: String?) {
        visit++
        stop()
        history?.cancel()
        limit = PAGE
        val current = state.value
        if (current.selected != null && current.draft.isNotEmpty()) drafts[current.selected] = Draft(current.draft, current.target)
        val saved = id?.let(drafts::remove)
        val members = current.rooms.find { it.id == id }?.memberIds.orEmpty()
        val target = saved?.target?.takeIf(members::contains)
        state.update { it.copy(selected = id, lines = emptyList(), hasOlder = false, editing = false,
            draft = saved?.text.orEmpty(), target = target,
            error = if (saved?.target != target) "原来点名的角色已离群，请重新选择" else null) }
        if (id != null) observeLines(id)
    }

    fun older() {
        val id = state.value.selected ?: return
        limit += PAGE
        observeLines(id)
    }

    private fun observeLines(id: String) {
        history?.cancel()
        val owner = state.value.owner
        val count = limit
        history = viewModelScope.launch {
            store.lines(owner, id, count + 1).catch {
                state.update { it.copy(error = "未能读取群消息") }
            }.collect { rows ->
                if (state.value.owner == owner && state.value.selected == id) {
                    state.update { it.copy(lines = rows.takeLast(count), hasOlder = rows.size > count) }
                }
            }
        }
    }

    fun edit(open: Boolean) {
        if (open != state.value.editing) visit++
        stop()
        state.update { it.copy(editing = open, error = null) }
    }

    fun draft(value: String) { state.update { it.copy(draft = value, error = null) } }
    fun target(id: String?) { state.update { it.copy(target = id) } }
    fun clearError() { state.update { it.copy(error = null) } }

    private fun change(
        failure: String = "未能保存，请检查角色是否仍可用后重试",
        action: suspend (GroupState, () -> Boolean) -> Unit
    ) {
        val entry = state.value
        if (!entry.ready || entry.saving || entry.generating) return
        val originalVisit = visit
        fun stillHere() = visit == originalVisit && state.value.owner == entry.owner && state.value.selected == entry.selected
        state.update { it.copy(saving = true, error = null) }
        mutation = viewModelScope.launch {
            try {
                if (users.requireUserId() == entry.owner && stillHere()) action(entry, ::stillHere)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state.update {
                    if (stillHere()) it.copy(error = failure) else it
                }
            } finally {
                if (state.value.owner == entry.owner) state.update { it.copy(saving = false) }
            }
        }
    }

    fun save(name: String, ids: List<String>, mode: GroupMode) = change { entry, stillHere ->
        val owner = entry.owner
        val current = entry.room
        if (current == null) {
            if (entry.selected != null) return@change
            val id = store.create(owner, name.trim(), ids, mode)
            if (!stillHere()) return@change
            val rooms = store.rooms(owner).first()
            currentCoroutineContext().ensureActive()
            if (!stillHere()) return@change
            state.update { it.copy(rooms = rooms) }
            select(id)
        } else {
            store.update(owner, current.id, name.trim(), ids, current.mode)
            if (stillHere()) state.update { it.copy(editing = false, target = it.target?.takeIf(ids::contains)) }
        }
    }

    fun delete() = change { entry, stillHere ->
        val id = entry.room?.id ?: return@change
        store.delete(entry.owner, id)
        if (stillHere()) select(null)
        if (state.value.owner == entry.owner) drafts.remove(id)
    }

    fun setAutonomous(expectedOwner: String, roomId: String, enabled: Boolean) {
        val entry = state.value
        val room = entry.room ?: return
        if (!entry.editing || entry.owner != expectedOwner || room.id != roomId ||
            room.mode != GroupMode.CHAT || room.autonomous == enabled) return
        change("未能保存本群的自主交流设置，请重试") { snapshot, _ ->
            val owner = snapshot.owner
            // The account lookup may suspend. Never redirect a confirmation to a different room.
            val current = state.value
            if (current.editing && current.owner == owner && current.room?.id == roomId) {
                store.setAutonomous(owner, roomId, enabled)
            }
        }
    }

    fun remember(line: GroupLine) = change { entry, _ ->
        store.remember(entry.owner, entry.room?.id ?: return@change, line.id, !line.remembered)
    }

    fun stop() {
        generation?.cancel()
        generation = null
        state.update { it.copy(generating = false, speaker = null, partial = "") }
    }

    fun send(continueOnly: Boolean = false) {
        val entry = state.value
        val room = entry.room ?: return
        if (!entry.ready || entry.generating || entry.saving || entry.editing) return
        val text = entry.draft.trim()
        if (continueOnly && entry.lines.isEmpty() || !continueOnly && text.isBlank()) return
        val members = room.memberIds.mapNotNull { id -> entry.characters.find { it.id == id } }
        if (members.size < 2 || members.size != room.memberIds.size) {
            state.update { it.copy(error = "有角色已不可用，请先编辑群成员") }
            return
        }
        state.update { it.copy(generating = true, error = null) }
        generation = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var posted = continueOnly
            try {
                suspend fun checkSession() {
                    currentCoroutineContext().ensureActive()
                    check(users.requireUserId() == entry.owner && state.value.selected == room.id &&
                        settings.localModelIdFlow.first() == entry.model)
                }
                checkSession()
                val recent = if (continueOnly) entry.lines else {
                    val addressed = members.find { it.id == entry.target }
                    val content = if (addressed == null) text else "@${addressed.name} $text"
                    val row = store.append(entry.owner, room.id, null, "我", content)
                    posted = true
                    currentCoroutineContext().ensureActive()
                    state.update { it.copy(draft = "", target = null) }
                    entry.lines.takeLast(24) + row
                }
                if (continueOnly) state.update { it.copy(target = null) }
                val speakers = responder.speakers(room, members, recent.takeLast(25), entry.target)
                if (speakers.isEmpty()) {
                    state.update { it.copy(error = "无法确定发言人，请点角色名后再继续") }
                    return@launch
                }
                for (person in speakers) {
                    checkSession()
                    state.update { it.copy(speaker = person.id, partial = "") }
                    // Query after each commit: the next speaker sees the previous reply, not a stale snapshot.
                    val context = store.context(entry.owner, room.id, person.id, members.associate { it.id to it.name })
                    if (context.lines.isEmpty()) {
                        state.update { it.copy(error = "新成员还没看到消息，先发一句话吧") }
                        break
                    }
                    checkSession()
                    val sourceId = context.lines.last().id
                    val output = StringBuilder()
                    responder.reply(entry.owner, room, members, person, context).collect { part ->
                        store.requireReplySource(entry.owner, room.id, person.id, sourceId)
                        currentCoroutineContext().ensureActive()
                        output.append(part)
                        state.update { it.copy(partial = output.toString()) }
                    }
                    checkSession()
                    check(output.isNotBlank())
                    store.appendReply(entry.owner, room.id, person.id, person.name, output.toString().trim(), sourceId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (state.value.owner == entry.owner && state.value.selected == room.id) {
                    state.update { it.copy(error = when {
                        e is GroupReplyRevoked -> e.message
                        e is ActivityConflict -> e.message + "可点继续。"
                        posted -> "回复中断，已保存的消息不会丢失。检查模型后可继续。"
                        else -> "未能发送，输入已保留"
                    }) }
                }
            } finally {
                if (generation === currentCoroutineContext()[Job]) {
                    generation = null
                    state.update { it.copy(generating = false, speaker = null, partial = "") }
                }
            }
        }
        generation?.start()
    }

    private companion object { const val PAGE = 60 }
}
