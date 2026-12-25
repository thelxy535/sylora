package com.companion.cc.domain.memory

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.repository.MemoryCaptureResult
import com.companion.cc.data.local.repository.MemoryCaptureSettings
import com.companion.cc.data.local.CompanionConfigLoader
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.repository.CustomCharacterRepository
import dagger.Lazy
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemorySourceWriter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import kotlinx.coroutines.flow.first
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryRetrievalFeedbackEntity
import com.companion.cc.di.AppModule
import com.companion.cc.domain.character.CharacterBookEngine
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.engine.EmotionalEngine
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MemoryRecallRoomTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
        .allowMainThreadQueries().build()
    private val repository = AppModule.provideMemoryRepository(db)
    private val service = MemoryRetrievalService(repository, now = { 1000L })
    private val scope = MemoryScopeKey.forCharacter("u", "c")
    private fun node(id: String, content: String, updated: Long = 1L) = MemoryNodeEntity(
        id, scope, "fact", "user", "user", "个人资料", content, validFrom = 0, createdAt = 0, updatedAt = updated
    )

    @After fun close() = db.close()

    private suspend fun retain(message: Message): com.companion.cc.data.local.entity.MemorySourceEntity {
        com.companion.cc.data.repository.MessageRepositoryImpl(db.messageDao()).saveMessage(message)
        return MemorySourceWriter(db.memorySourceDao()).retain(message)
    }

    @Test fun detachedReviewCannotBeApprovedOrRecaptured() = runBlocking {
        val source = retain(Message("m", "u", "c", MessageRole.USER, "我喜欢看星星。", 1L))
        repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.ASK_FIRST)
        val review = repository.observePendingReviews(scope).first().single()
        db.messageDao().deleteMessage("m")
        assertEquals(0, repository.countPending(scope))
        assertTrue(repository.observePendingReviews(scope).first().isEmpty())
        assertTrue(repository.acceptReview(scope, review.id, "user", "user").isFailure)
        assertEquals(MemoryCaptureResult(0, 0), repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.AUTO_DAILY_PREFERENCES))
        assertTrue(service.retrieve("星星", scope).memories.isEmpty())
    }

    @Test fun hiddenBranchesLeaveNeitherPendingCountsNorDeferredPreviewsAndReturnOnRestore() = runBlocking {
        val tea = retain(Message("a", "u", "c", MessageRole.USER, "我喜欢喝绿茶。", 1L))
        val stars = retain(Message("b", "u", "c", MessageRole.USER, "我喜欢看星星。", 2L))
        repository.proposeFromMessage(scope, tea.id, MemoryCapturePreference.ASK_FIRST)
        val review = repository.observePendingReviews(scope).first().single()
        repository.resolveReview(scopeKey = scope, reviewId = review.id, status = "deferred").getOrThrow()
        repository.proposeFromMessage(scope, stars.id, MemoryCapturePreference.ASK_FIRST)
        assertEquals(1, repository.countPending(scope))
        val messages = db.messageDao()
        messages.archiveSuffix("u", "c", 1L, "a", "alt")
        assertEquals(0, repository.countPending(scope))
        assertTrue(repository.observePendingReviews(scope).first().isEmpty())
        assertTrue(repository.observeDeferredReviews(scope).first().isEmpty())
        messages.restoreSuffix("u", "c", "alt", "a")
        assertEquals(1, repository.countPending(scope))
        assertEquals(review.id, repository.observeDeferredReviews(scope).first().single().id)
    }

    @Test fun staleAccountCannotOverwriteOrClearCurrentAvatar() = runBlocking {
        val local = SettingsManager(RuntimeEnvironment.getApplication(), mock(), Lazy { db.localModelDao() }, Lazy { mock() })
        val owner = local.getOrCreateUserId()
        local.saveCompanionAvatar(owner, "muse", "content://mine")
        local.saveCompanionAvatar("other", "muse", "content://other")
        local.clearCharacterData("other", "muse")
        assertEquals("content://mine", local.getCompanionAvatarFlow("muse").first())
        local.clearCharacterData(owner, "muse")
        assertNull(local.companionAvatarOverridesFlow.first()["muse"])
    }

    @Test fun `memory hub count follows the selected character and excludes suppressed records`() = runBlocking {
        val dao = db.memoryNodeDao()
        val other = MemoryScopeKey.forCharacter("u", "other")
        dao.insert(node("a", "木棉花"))
        dao.insert(node("b", "雪松").copy(scopeKey = other))
        dao.insert(node("c", "迎春花").copy(scopeKey = other))
        assertEquals(1, dao.observeActiveCountInScope(scope).first())
        assertEquals(2, dao.observeActiveCountInScope(other).first())
        repository.suppressNode(scope, "a", 900L).getOrThrow()
        assertEquals(0, dao.observeActiveCountInScope(scope).first())
    }

    @Test fun `deferring a correction preserves its explanation and individual review on manual and timed restore`() = runBlocking {
        db.memoryNodeDao().insert(node("before", "我叫小林"))
        val source = retain(Message("m", "u", "c", MessageRole.USER, "我叫小苏", 1L))
        repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.AUTO_DAILY_PREFERENCES)
        val review = repository.observePendingReviews(scope).first().single()
        assertEquals("conflict", review.status)
        val groups = ReviewInboxPolicy.group(listOf(review, review.copy(id = "regular", status = "pending")))
        assertEquals(2, groups.size)
        val now = review.createdAt + 100_000L
        repository.resolveReview(scopeKey = scope, reviewId = review.id, status = "deferred", now = now).getOrThrow()
        assertEquals(review.id, repository.observeDeferredReviews(scope).first().single().id)
        assertEquals(0, repository.restoreDueDeferredReviews(scope, 100L, now + 99L))
        repository.restoreReview(scope, review.id).getOrThrow()
        assertEquals(review, repository.observePendingReviews(scope).first().single())
        repository.resolveReview(scopeKey = scope, reviewId = review.id, status = "deferred", now = now).getOrThrow()
        assertEquals(1, repository.restoreDueDeferredReviews(scope, 100L, now + 100L))
        assertEquals(review, repository.observePendingReviews(scope).first().single())
        repository.acceptReview(scope, review.id, "user", "user", now = 600L).getOrThrow()
        assertEquals("我叫小苏", service.retrieve("我叫什么？", scope).memories.single().node.content)
    }

    @Test fun `legacy resonance cannot reappear as a proactive cue but an independent concern survives`() = runBlocking {
        val settings = mock<SettingsManager>()
        val inner = InnerStateRepository(settings, Gson())
        val legacy = InnerState(lastMemoryResonance = "旧名字", caringAbout = "旧名字")
        whenever(settings.loadInnerState("u:c")).thenReturn(Gson().toJson(legacy), Gson().toJson(legacy.copy(caringAbout = "周末考试")))
        assertEquals("", inner.load("u", "c").caringAbout)
        assertEquals("周末考试", inner.load("u", "c").caringAbout)
    }

    @Test fun `drink question and long follow up find tea while pet names never pull in a personal name`() = runBlocking {
        val dao = db.memoryNodeDao()
        dao.insert(node("tea", "我喜欢喝茉莉花茶"))
        dao.insert(node("person", "我叫小苏"))
        dao.insert(node("cat", "我家猫叫团子"))
        assertEquals("cat", service.retrieve("我家猫叫什么名字？", scope).memories.single().node.id)
        assertEquals("tea", service.retrieve("你还记得我喜欢喝什么吗？", scope).memories.single().node.id)
        val result = service.retrieve("然后呢？", scope, previousUserText = "旅行".repeat(300) + "茉莉花茶")
        assertEquals("tea", result.memories.single().node.id)
        assertEquals("然后呢？", repository.getRetrievalTrace(scope, result.traceId)!!.query)
        repository.suppressNode(scope, "tea", 900L).getOrThrow()
        assertTrue(service.retrieve("茉莉花茶", scope).memories.isEmpty())
    }

    @Test fun `selected messages stay pending until reviewed and never duplicate or import questions`() = runBlocking {
        val user = Message("m", "u", "c", MessageRole.USER, "我喜欢看星星。你喜欢咖啡吗？", 1L)
        val source = retain(user)
        assertEquals(1, repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.ASK_FIRST).pending)
        assertEquals(MemoryCaptureResult(0, 0), repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.AUTO_DAILY_PREFERENCES))
        assertTrue(service.retrieve("星星", scope).memories.isEmpty())
        val review = repository.observePendingReviews(scope).first().single()
        assertEquals("我喜欢看星星。", review.content)
        assertEquals(listOf(source.id), MemoryRepository.parseSourceIds(review.sourceIdsJson))
        repository.acceptReview(scope, review.id, "user", "user", now = 10L).getOrThrow()
        assertEquals(review.content, service.retrieve("星星", scope).memories.single().node.content)
        val assistant = retain(user.copy(id = "a", role = MessageRole.ASSISTANT, content = "我喜欢咖啡"))
        assertEquals(MemoryCaptureResult(0, 0), repository.proposeFromMessage(scope, assistant.id, MemoryCapturePreference.AUTO_DAILY_PREFERENCES))
        assertEquals(MemoryCaptureResult(0, 0), repository.proposeFromMessage(scope, source.id, MemoryCapturePreference.AUTO_DAILY_PREFERENCES))
        assertTrue(service.retrieve("咖啡", scope).memories.isEmpty())
    }

    @Test fun `a mixed message saves only plain tastes and keeps private and contradictory statements for review`() = runBlocking {
        db.memoryNodeDao().insert(node("tea", "我喜欢红茶"))
        val source = retain(Message("m", "u", "c", MessageRole.USER,
            "我喜欢阅读。我喜欢喝绿茶。我不喜欢红茶。我的手机号是13800138000。我答应周末来。我住在杭州。你好吗？", 1L))
        val auto = MemoryCapturePreference.AUTO_DAILY_PREFERENCES
        assertEquals(MemoryCaptureResult(2, 4), repository.proposeFromMessage(scope, source.id, auto))
        val pending = repository.observePendingReviews(scope).first()
        assertEquals("我不喜欢红茶。", pending.single { it.status == "conflict" }.content)
        assertTrue(pending.none(ReviewInboxPolicy::isBatchable))
        val saved = db.memoryNodeDao().findAllInScope(scope).filter { it.id != "tea" }
        assertEquals(setOf("我喜欢阅读。", "我喜欢喝绿茶。"), saved.map { it.content }.toSet())
        saved.forEach {
            assertEquals(source.id, repository.getEvidence(scope, it.id).single().sourceId)
            assertEquals("policy:auto-capture", repository.getVersions(scope, it.id).single().actor)
        }
        assertEquals(MemoryCaptureResult(0, 0), repository.proposeFromMessage(scope, source.id, auto))
    }

    @Test fun `pinned and quiet conversations are scoped and removed on character deletion`() = runBlocking {
        val local = SettingsManager(RuntimeEnvironment.getApplication(), mock(), Lazy { db.localModelDao() }, Lazy { mock() })
        local.updateConversation("a", "muse", pinned = true, muted = true)
        local.updateConversation("b", "muse", muted = true)
        assertTrue(local.conversationPreferences("a", "muse").first().pinned)
        assertFalse(local.conversationPreferences("b", "muse").first().pinned)
        assertFalse(local.isConversationMuted("a", "other"))
        local.clearCharacterData("a", "muse")
        assertFalse(local.isConversationMuted("a", "muse"))
        assertFalse(local.conversationPreferences("a", "muse").first().pinned)
        assertTrue(local.isConversationMuted("b", "muse"))
        local.clearCharacterData("b", "muse")
    }
    @Test fun `capture preference is scoped and custom character edits remain the single source of truth`() = runBlocking {
        val configs = mock<CompanionConfigLoader>()
        val builtin = mock<com.companion.cc.domain.model.CompanionConfig>()
        whenever(configs.getCompanionConfig("built")).thenReturn(builtin)
        val profiles = CustomCharacterRepository(db.customCharacterDao())
        val local = SettingsManager(RuntimeEnvironment.getApplication(), mock(), Lazy { db.localModelDao() }, Lazy { mock() })
        val store = MemoryCaptureSettings(configs, local, profiles, db)
        val auto = MemoryCapturePreference.AUTO_DAILY_PREFERENCES
        val ask = MemoryCapturePreference.ASK_FIRST
        store.save("u", "built", auto)
        assertEquals(auto, store.observe("u", "built").first())
        assertEquals(ask, store.observe("other", "built").first())
        local.clearCharacterData("u", "built")
        assertEquals(ask, store.observe("u", "built").first())
        val traits = PersonalityTraits.default().copy(customTraits = mapOf("习惯" to "早起"))
        val character = CustomCharacter("c", "u", "小林", null, "", traits, "", "", emptyList(), null, null)
        profiles.saveCharacter(character)
        store.save("u", "c", auto)
        val edited = requireNotNull(profiles.getCharacterByIdForUser("c", "u"))
        assertEquals("早起", edited.personality.customTraits["习惯"])
        assertEquals(auto, MemoryCapturePreference.from(edited.personality.customTraits))
        assertEquals(ask, store.observe("other", "c").first())
        profiles.updateCharacter(character)
        assertEquals(ask, store.observe("u", "c").first())
    }

    @Test fun `find an older detail beyond the recent window and expose only valid scoped matches in the trace`() = runBlocking {
        val dao = db.memoryNodeDao()
        val old = node("old", "我的生日是三月初五")
        dao.insert(old)
        repeat(80) { dao.insert(node("recent$it", "今天散步去了公园", 100L + it)) }
        dao.insert(old.copy(id = "otherUser", scopeKey = MemoryScopeKey.forCharacter("other", "c")))
        dao.insert(old.copy(id = "otherCharacter", scopeKey = MemoryScopeKey.forCharacter("u", "other")))
        dao.insert(old.copy(id = "hidden", status = "do_not_recall"))
        dao.insert(old.copy(id = "expired", validUntil = 1000L))
        dao.insert(old.copy(id = "future", validFrom = 1001L))
        dao.insert(old.copy(id = "narrative", kind = NarrativeKinds.RELATIONSHIP))
        val result = service.retrieve("我前几天看到日历，突然想起来问一句，你还记得我的生日是哪天吗？", scope)
        assertEquals(listOf("old"), result.memories.map { it.node.id })
        val trace = repository.getRetrievalTrace(scope, result.traceId)!!
        assertEquals(listOf("old"), Gson().fromJson(trace.selectedNodeIdsJson, Array<String>::class.java).toList())
        assertTrue(trace.explanationJson.contains("生日"))
        assertTrue(service.retrieve("谢谢！", scope).memories.isEmpty())
    }

    @Test fun `newly approved correction wins even if old name was popular and duplicate wording is collapsed`() = runBlocking {
        val dao = db.memoryNodeDao()
        dao.insert(node("old", "我叫小林").copy(importance = 99, confidence = 1.0))
        dao.insert(node("correct", "我叫小苏", 500))
        dao.insert(node("duplicate", "我叫小苏。", 400))
        val found = service.retrieve("你还记得我叫什么吗？", scope)
        assertEquals(listOf("correct"), found.memories.map { it.node.id })
        assertTrue(service.retrieve("你记错了，我改名叫小南了", scope).memories.isEmpty())
    }

    @Test fun `feedback reranks the next limited lookup instead of filtering prematurely`() = runBlocking {
        val dao = db.memoryNodeDao()
        dao.insert(node("old", "喜欢花茶", 1))
        dao.insert(node("recent", "喝茶不放糖", 999))
        val first = service.retrieve("茶", scope, limit = 0)
        assertEquals("recent", first.memories.single().node.id)
        repository.recordFeedback(scope, MemoryRetrievalFeedbackEntity(first.traceId, "recent", "negative", createdAt = 1000L)).getOrThrow()
        assertEquals("old", service.retrieve("茶", scope, limit = 1).memories.single().node.id)
    }

    @Test fun `real reply prompt follows a fresh thread without caching suppressed facts or asking previous questions again`() = runBlocking {
        val memory = node("trip", "用户在星光天文馆看过月食")
        db.memoryNodeDao().insert(memory)
        val inner = mock<InnerStateRepository>()
        val now = System.currentTimeMillis()
        val state = InnerState(lastInteractionAt = now, lastInteractionMeaning = "天文馆", unfinishedThought = "你去的是哪一家？")
        whenever(inner.load("u", "c")).thenReturn(state)
        val assembler = CharacterReplyAssembler(service, EmotionalEngine(), mock(), CharacterBookEngine(), mock(), mock(), inner, mock(), mock())
        val prompt = assembler.assemble("角色", "u", "c", query = "后来呢？", local = true)
        assertTrue(prompt.contains("星光天文馆"))
        assertFalse(prompt.contains("哪一家"))
        verify(inner, never()).save(any(), any(), any())
        whenever(inner.load("u", "c")).thenReturn(state.copy(lastInteractionAt = now - 3_600_000))
        assertFalse(assembler.assemble("角色", "u", "c", query = "后来呢？").contains("星光天文馆"))
        db.memoryNodeDao().update(memory.copy(status = "do_not_recall"))
        assertFalse(assembler.assemble("角色", "u", "c", query = "天文馆").contains("星光天文馆"))
    }
}
