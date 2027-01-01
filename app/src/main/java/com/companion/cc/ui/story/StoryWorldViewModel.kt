package com.companion.cc.ui.story

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.chat.safePrefix
import com.companion.cc.domain.story.StoryScene
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.story.StoryAction
import com.companion.cc.domain.story.StoryActor
import com.companion.cc.domain.story.StoryDirective
import com.companion.cc.domain.story.StoryIntent
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryLore
import com.companion.cc.domain.story.StoryPace
import com.companion.cc.domain.story.StoryPov
import com.companion.cc.domain.story.StoryNarration
import com.companion.cc.domain.story.StoryTemplate
import com.companion.cc.domain.story.StoryTemplates
import com.companion.cc.domain.story.StoryWorld
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun storyLoreKeys(keys: String) = keys.split('，', ',', '、', ' ').map { it.trim() }
    .filter { it.isNotEmpty() }.distinct().take(StoryLimits.LORE_KEYS)

internal data class StoryWorldDraft(
    val title: String = "", val setting: String = "", val opening: String = "",
    val cast: List<StoryActor> = emptyList(), val protagonistId: String? = null, val playerId: String? = null,
    val fromTemplate: String? = null
) {
    fun withCast(next: List<StoryActor>) = copy(cast = next,
        protagonistId = protagonistId?.takeIf { id -> next.any { it.id == id } } ?: next.firstOrNull()?.id,
        playerId = playerId?.takeIf { id -> next.any { it.id == id } } ?: next.firstOrNull()?.id)
}

internal data class StoryWorldUi(
    val ready: Boolean = false, val worlds: List<StoryWorld> = emptyList(), val characters: List<ChatCharacter> = emptyList(),
    val selected: String? = null, val draft: StoryWorldDraft? = null, val busy: Boolean = false,
    val error: String? = null, val notice: String? = null, val draftAction: StoryAction? = null,
    val templates: List<StoryTemplate> = StoryTemplates.all(),
    val usingLocal: Boolean = false, val visit: Long = 0
) {
    val world get() = worlds.firstOrNull { it.id == selected }
    val canCreate get() = ready && !busy && worlds.size < StoryLimits.WORLDS
}

@HiltViewModel
internal class StoryWorldViewModel @Inject constructor(
    private val users: CurrentUserProvider,
    private val store: StoryWorldStore,
    private val router: TextGenerationRouter,
    catalog: CharacterCatalog,
    settings: SettingsManager
) : ViewModel() {
    private val state = MutableStateFlow(StoryWorldUi())
    val ui = state.asStateFlow()
    private var owner: String? = null
    private var operation: Job? = null

    init {
        viewModelScope.launch {
            users.userId.distinctUntilChanged().collectLatest { id ->
                operation?.cancel()
                owner = id
                state.value = StoryWorldUi(visit = state.value.visit + 1)
                combine(store.observe(id), catalog.observeCharacters(), settings.localModelIdFlow) { worlds, characters, model ->
                    Triple(worlds, characters.filter { it !is ChatCharacter.Custom || it.userId == id }, model != null)
                }.catch { state.update { it.copy(error = "无法读取故事存档，请返回后重开。存档未被覆盖。") } }
                    .collect { (worlds, characters, local) ->
                        state.update { it.copy(ready = true, worlds = worlds, characters = characters, usingLocal = local) }
                    }
            }
        }
    }

    fun begin() {
        if (state.value.canCreate) state.update { it.copy(draft = StoryWorldDraft(), error = null, notice = null) }
    }

    /** 一键套用模板：世界、开场与两位角色都已写好，进来只需按「保存并进入」。 */
    fun useTemplate(id: String) {
        val template = StoryTemplates.byId(id) ?: return
        if (!state.value.canCreate) return
        val cast = template.cast.map { StoryActor(newId(), it.name, it.description) }
        if (cast.isEmpty()) return
        state.update {
            it.copy(draft = StoryWorldDraft(
                title = template.title, setting = template.setting, opening = template.opening,
                cast = cast, protagonistId = cast.first().id, playerId = cast.first().id, fromTemplate = template.id
            ), error = null, notice = null)
        }
    }

    /** 直接用模板开一部新故事，跳过编辑器，适合「只想先试试」。 */
    fun quickStart() {
        if (!state.value.canCreate) return
        val template = state.value.templates.randomOrNull() ?: return
        val cast = template.cast.map { StoryActor(newId(), it.name, it.description) }
        if (cast.isEmpty()) return
        createWorld(StoryWorld(newId(), template.title, template.setting, template.opening, cast,
            cast.first().id, cast.first().id, updatedAt = now()))
    }

    fun closeEditor() { if (!state.value.busy) state.update { it.copy(draft = null, error = null) } }
    fun clearError() { state.update { it.copy(error = null) } }
    fun clearNotice() { state.update { it.copy(notice = null) } }
    fun consumeDraftAction() { state.update { it.copy(draftAction = null) } }
    private fun draft(edit: (StoryWorldDraft) -> StoryWorldDraft) {
        state.update { current -> if (current.busy) current else current.copy(draft = current.draft?.let(edit), error = null) }
    }
    fun setTitle(value: String) = draft { it.copy(title = value.safePrefix(StoryLimits.TITLE)) }
    fun setSetting(value: String) = draft { it.copy(setting = value.safePrefix(StoryLimits.SETTING)) }
    fun setOpening(value: String) = draft { it.copy(opening = value.safePrefix(StoryLimits.OPENING)) }
    fun setDraftProtagonist(id: String) = draft { if (it.cast.any { actor -> actor.id == id }) it.copy(protagonistId = id) else it }
    fun setDraftPlayer(id: String) = draft { if (it.cast.any { actor -> actor.id == id }) it.copy(playerId = id) else it }
    fun removeActor(id: String) = draft { it.withCast(it.cast.filterNot { actor -> actor.id == id }) }

    fun addExisting(character: ChatCharacter) {
        val profile = state.value.characters.firstOrNull { it.id == character.id } ?: return
        val description = listOf(profile.description, (profile as? ChatCharacter.Custom)?.personality.orEmpty())
            .filter { it.isNotBlank() }.distinct().joinToString("；")
        val actor = StoryActor(newId(), profile.name.trim().safePrefix(StoryLimits.NAME).ifBlank { "未命名角色" },
            description.safePrefix(StoryLimits.ROLE), profile.id)
        addActor(actor)
    }

    fun addOriginal(name: String, description: String) {
        if (name.isBlank()) return
        addActor(StoryActor(newId(), name.trim().safePrefix(StoryLimits.NAME), description.trim().safePrefix(StoryLimits.ROLE)))
    }

    private fun addActor(actor: StoryActor) {
        if (state.value.draft != null) draft { d ->
            if (d.cast.size >= StoryLimits.CAST || (actor.sourceCharacterId != null && d.cast.any { it.sourceCharacterId == actor.sourceCharacterId })) d
            else d.withCast(d.cast + actor)
        } else withWorld { user, world ->
            reflect(user, store.update(user, world.id) { it.addActor(actor, now()) })
            state.update { it.copy(notice = "${actor.name} 已入场") }
        }
    }

    fun openWorld(id: String?) {
        if (!state.value.busy && (id == null || state.value.worlds.any { it.id == id })) {
            state.update { it.copy(selected = id, draft = null, error = null, notice = null, draftAction = null) }
        }
    }

    fun saveWorld() {
        val d = state.value.draft ?: return
        if (!state.value.canCreate || d.title.isBlank() || d.setting.isBlank()) return
        // 没有加角色也能开写：自动补一个「我」作为主角兼玩家，之后再改设定。
        val cast = d.cast.ifEmpty { listOf(StoryActor(newId(), "我", "故事开始时只有你一个人在场。")) }
        val protagonist = d.protagonistId?.takeIf { id -> cast.any { it.id == id } } ?: cast.first().id
        val player = d.playerId?.takeIf { id -> cast.any { it.id == id } } ?: cast.first().id
        createWorld(StoryWorld(newId(), d.title.trim(), d.setting.trim(), d.opening.trim(), cast,
            protagonist, player, updatedAt = now()))
    }

    private fun createWorld(world: StoryWorld) = perform { id ->
        store.create(id, world)
        reflect(id, world)
        state.update { it.copy(selected = world.id, draft = null) }
    }

    fun deleteWorld(id: String) = perform { user ->
        store.delete(user, id)
        ensureOwner(user)
        state.update { it.copy(worlds = it.worlds.filterNot { world -> world.id == id }, selected = it.selected.takeUnless { selected -> selected == id }) }
    }

    fun switchRole(actorId: String) = withWorld { user, world ->
        reflect(user, store.update(user, world.id) { it.switchRole(actorId, now()) })
    }

    fun undoLastTurn() = withWorld { user, world ->
        val updated = store.update(user, world.id) { it.undoLastTurn(now()) }
        reflect(user, updated)
        state.update { it.copy(notice = "上一回合已撤回，行动可在下方修改或重试") }
    }

    fun rewindBefore(actionId: String) = withWorld { user, world ->
        val index = world.turns.indexOfFirst { it.action.id == actionId }
        if (index < 0) return@withWorld
        var removed: StoryAction? = null
        val updated = store.update(user, world.id) { current ->
            val (trimmed, action) = current.rewindBefore(actionId, now())
            removed = action
            trimmed
        }
        reflect(user, updated)
        state.update {
            it.copy(draftAction = removed,
                notice = if (index == 0) "已回到开场，原来的行动留在输入框里" else "已回到第 $index 回之后，原来的行动留在输入框里")
        }
    }

    fun saveDetails(title: String, setting: String, opening: String) {
        val world = state.value.world ?: return
        val nextTitle = title.trim()
        val nextSetting = setting.trim()
        val nextOpening = opening.trim()
        val problem = when {
            nextTitle.isEmpty() -> "故事名不能为空"
            nextSetting.isEmpty() -> "世界设定不能为空"
            nextTitle.length > StoryLimits.TITLE -> "故事名不能超过 ${StoryLimits.TITLE} 字"
            nextSetting.length > StoryLimits.SETTING -> "世界设定不能超过 ${StoryLimits.SETTING} 字"
            nextOpening.length > StoryLimits.OPENING -> "开场一幕不能超过 ${StoryLimits.OPENING} 字"
            else -> null
        }
        if (problem != null) {
            state.update { it.copy(error = problem) }
            return
        }
        if (nextTitle == world.title && nextSetting == world.setting && nextOpening == world.opening) return
        perform { user ->
            val updated = store.update(user, world.id) { it.reviseDetails(nextTitle, nextSetting, nextOpening, now()) }
            reflect(user, updated)
            state.update { it.copy(notice = "世界设定已更新，之后的续写会沿用新设定") }
        }
    }

    /** 当前打开故事的纯文本全文；由界面负责复制到剪贴板。 */
    fun transcript(): String? = state.value.world?.transcript()

    fun markExported() { state.update { it.copy(notice = "故事全文已复制到剪贴板") } }

    fun submit(intent: StoryIntent, text: String, targetId: String? = null): Boolean {
        val world = state.value.world ?: return false
        val line = text.trim().ifEmpty { if (intent == StoryIntent.PASS) "（旁观）" else return false }
        if (intent == StoryIntent.SPEAK && targetId != null && !world.maySpeak(targetId)) {
            state.update { it.copy(error = "说话对象已不在场，请重新选择") }
            return false
        }
        val action = StoryAction(newId(), world.playerId, line, intent,
            if (intent == StoryIntent.SPEAK) targetId else null)
        if (line.length > StoryLimits.ACTION || world.pending != null) return false
        if (world.turns.size >= StoryLimits.TURNS) {
            state.update { it.copy(error = "这部故事已达到存档上限，无法继续添加新回合") }
            return false
        }
        return perform { user ->
            val staged = try {
                store.update(user, world.id) { it.stage(action, now()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the UI copy editable if the initial persistent write failed.
                ensureOwner(user)
                state.update { it.copy(error = "未能保存行动，请保留文字并重试") }
                return@perform
            }
            reflect(user, staged)
            generate(user, staged, action)
        }
    }

    fun retry() = withWorld { user, world -> world.pending?.let { generate(user, world, it) } }

    fun reviseAndRetry(text: String) = withWorld { user, world ->
        val pending = world.pending ?: return@withWorld
        val line = text.trim()
        if (line == pending.text) {
            generate(user, world, pending)
            return@withWorld
        }
        val replacement = pending.copy(id = newId(), text = line)
        val revised = store.update(user, world.id) { it.revisePending(pending, replacement, now()) }
        reflect(user, revised)
        generate(user, revised, replacement)
    }

    fun discardPending() = withWorld { user, world ->
        val pending = world.pending ?: return@withWorld
        reflect(user, store.update(user, world.id) {
            check(it.pending == pending) { "这条待续写行动已经变化" }
            it.copy(pending = null, updatedAt = now())
        })
    }


    fun toggleFavorite(id: String) = perform { user ->
        val updated = store.update(user, id) { it.toggleFavorite(now()) }
        reflect(user, updated)
    }

    fun branchFrom(actionId: String?) = withWorld { user, world ->
        val suffix = " · 分支"
        val title = world.title.safePrefix(StoryLimits.TITLE - suffix.length) + suffix
        val copy = world.branch(actionId, newId(), title, now())
        store.create(user, copy)
        reflect(user, copy)
        state.update { it.copy(selected = copy.id, notice = "已分出新故事，原故事保持不变") }
    }

    fun saveDirective(pov: StoryPov, pace: StoryPace, tone: String, mature: Boolean) = withWorld { user, world ->
        val updated = store.update(user, world.id) { it.reviseDirective(StoryDirective(pov, pace, tone, mature), now()) }
        reflect(user, updated)
        state.update { it.copy(notice = "写作设置已保存") }
    }

    fun addLore(keys: String, text: String) = withWorld { user, world ->
        val parsed = storyLoreKeys(keys)
        if (parsed.isEmpty() || text.isBlank()) return@withWorld
        val entry = StoryLore(newId(), parsed, text.trim().safePrefix(StoryLimits.LORE_TEXT))
        val updated = store.update(user, world.id) { it.withLore(it.lore + entry, now()) }
        reflect(user, updated)
    }

    fun removeLore(id: String) = withWorld { user, world ->
        reflect(user, store.update(user, world.id) { it.withLore(it.lore.filterNot { entry -> entry.id == id }, now()) })
    }

    fun toggleLore(id: String) = withWorld { user, world ->
        reflect(user, store.update(user, world.id) {
            it.withLore(it.lore.map { entry -> if (entry.id == id) entry.copy(enabled = !entry.enabled) else entry }, now())
        })
    }


    fun saveScene(scene: StoryScene) = withWorld { user, world ->
        reflect(user, store.update(user, world.id) { it.saveScene(scene, now()) })
    }

    fun stop() { operation?.cancel() }

    private suspend fun generate(user: String, world: StoryWorld, action: StoryAction) {
        ensureOwner(user)
        val output = router.complete(StoryNarration.messages(world, action),
            ApiParameters(temperature = 0.72, topP = 0.9, maxTokens = 720, frequencyPenalty = 0.0, presencePenalty = 0.0))
        ensureOwner(user)
        val parsed = try { StoryNarration.parseDetailed(world, output) }
        catch (_: IllegalArgumentException) { error("续写格式不正确，行动已保留，请重试") }
        reflect(user, store.update(user, world.id) { it.finish(action, parsed.beats, now(), parsed.suggestions) })
    }

    private suspend fun ensureOwner(user: String) {
        currentCoroutineContext().ensureActive()
        if (owner != user || users.requireUserId() != user) throw CancellationException("Story owner changed")
        currentCoroutineContext().ensureActive()
    }

    private suspend fun reflect(user: String, world: StoryWorld) {
        ensureOwner(user)
        state.update { current ->
            if (current.worlds.firstOrNull() == world) current
            else current.copy(worlds = buildList {
                add(world)
                current.worlds.filterTo(this) { it.id != world.id }
            })
        }
    }

    private fun withWorld(block: suspend (String, StoryWorld) -> Unit) {
        val world = state.value.world ?: return
        perform { block(it, world) }
    }

    private fun perform(block: suspend (String) -> Unit): Boolean {
        val user = owner ?: return false
        val snapshot = state.value
        if (!snapshot.ready || snapshot.busy) return false
        state.update { it.copy(busy = true, error = null, notice = null) }
        operation = viewModelScope.launch {
            try {
                if (users.requireUserId() == user && state.value.visit == snapshot.visit) block(user)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is IllegalStateException && e.message?.none { it == '\n' } == true)
                    e.message?.takeIf { it.length <= 80 && it.firstOrNull()?.let { c -> c in '一'..'龥' } == true } else null
                state.update { if (it.visit == snapshot.visit) it.copy(error = message ?: "操作没有完成，请检查模型设置或网络后重试") else it }
            } finally {
                state.update { if (it.visit == snapshot.visit) it.copy(busy = false) else it }
            }
        }
        return true
    }

    private fun newId() = UUID.randomUUID().toString()
    private fun now() = System.currentTimeMillis()
}
