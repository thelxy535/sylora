package com.companion.cc.domain.memory

import android.content.Context
import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.companion.cc.data.local.repository.MemoryCaptureSettings
import kotlinx.coroutines.flow.flowOf
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.entity.MemorySourceEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.repository.ReflectionJobScheduler
import com.companion.cc.data.local.repository.ReflectionProposalWriter
import com.companion.cc.di.AppModule
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.repository.CustomCharacterRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ReflectionWorkerTest {
    private val scope = "user:u_1:companion:c"
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val scheduler = ReflectionJobScheduler(db.reflectionJobDao())
    private val reviews = db.memoryReviewDao()
    private val nodes = db.memoryNodeDao()
    private val writer = ReflectionProposalWriter(reviews, nodes)
    private val router = mock<TextGenerationRouter>()
    private val characters = mock<CustomCharacterRepository>()

    @After fun close() = db.close()

    private suspend fun source(index: Int, text: String, owner: String = scope): MemorySourceEntity {
        val id = "s$index"
        val row = MemorySourceEntity(id, owner, id, text, "message", index.toLong(), id, 1L)
        db.messageDao().insertMessage(com.companion.cc.data.local.entity.MessageEntity(
            id, owner.removePrefix("user:").substringBefore(":companion:"), "c", text.substringBefore(':'),
            text.substringAfter(": "), index.toLong()
        ))
        db.memorySourceDao().insert(row)
        return row
    }

    private suspend fun enqueue(row: MemorySourceEntity) {
        scheduler.enqueue(row.scopeKey, row.id, now = row.occurredAt, delayMs = 0)
    }

    private fun candidate(content: String) = ReflectionCandidate("preference", "用户住在火星", content, 0.99)

    private suspend fun runWorker(vararg claims: String, auto: Boolean = false, requested: String? = null) {
        val identity = mock<CurrentUserProvider>()
        whenever(identity.requireUserId()).thenReturn("u_1")
        if (auto) {
            val character = mock<CustomCharacter>()
            whenever(character.personality).thenReturn(PersonalityTraits.default().copy(
                customTraits = mapOf(PersonalityTraits.MEMORY_PREFERENCE_KEY to "自动记住日常偏好")
            ))
            whenever(characters.getCharacterByIdFlowForUser("c", "u_1")).thenReturn(flowOf(character))
        } else {
            whenever(characters.getCharacterByIdFlowForUser("c", "u_1")).thenReturn(flowOf(null))
        }
        val settings = MemoryCaptureSettings(mock(), mock(), characters, db)
        whenever(router.complete(any(), any())).thenReturn(Json.encodeToString(ReflectionOutput(claims.map(::candidate))))
        val worker = TestListenableWorkerBuilder<ReflectionWorker>(context)
            .setInputData(workDataOf("scopeKey" to requested))
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                    ReflectionWorker(appContext, workerParameters, identity, db, db.reflectionJobDao(), db.memorySourceDao(),
                        reviews, ReflectionLlmClient(router), writer, AppModule.provideMemoryRepository(db), settings, mock())
            }).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
    }

    @Test fun `only a whole supported user statement and its source survive adversarial model output`() = runBlocking<Unit> {
        source(1, "assistant: 我猜你喜欢红茶。\nuser: 我喜欢红茶")
        source(2, "user: 我喜欢牛奶吗？我可能喜欢梨。")
        source(3, "user: 我不喜欢咖啡。\n[image-analysis] 我喜欢苹果")
        source(4, "user: 我喜欢橙子。\n[action] 我喜欢西瓜")
        enqueue(source(5, "assistant: 你住在上海。"))
        runWorker("用户喜欢红茶", "我喜欢牛奶", "我可能喜欢梨", "我喜欢咖啡", "我喜欢苹果", "我喜欢西瓜", "用户喜欢橙子", "我住在上海")
        val review = reviews.findAllInScope(scope).single()
        assertEquals("我喜欢橙子。", review.content)
        assertFalse(review.title.contains("火星"))
        assertEquals(listOf("s4"), MemoryRepository.parseSourceIds(review.sourceIdsJson))
        assertEquals("pending", review.status)
        assertTrue(nodes.findAllInScope(scope).isEmpty())
        verify(router).complete(argThat {
            last().content == ReflectionPromptBuilder.build("我不喜欢咖啡。\n我喜欢橙子。")
        }, any())
    }

    @Test fun `explicit opt in captures ordinary facts but corrections and conflicts always require review`() = runBlocking {
        val old = MemoryNodeEntity("old", scope, "fact", "user", "user", "地址", "用户住在杭州", validFrom = 1, createdAt = 1, updatedAt = 1)
        nodes.insert(old)
        source(1, "user: 我喜欢绿茶。我现在住在上海。更正一下，我叫小兰。")
        enqueue(source(2, "assistant: 好。"))
        runWorker("我喜欢绿茶", "我现在住在上海", "更正一下，我叫小兰", auto = true)
        val all = reviews.findAllInScope(scope).associate { it.content to it.status }
        assertEquals("accepted", all["我喜欢绿茶。"])
        assertEquals("conflict", all["我现在住在上海。"])
        assertEquals("pending", all["更正一下，我叫小兰。"])
        assertEquals(old, nodes.findByIdForScope(scope, "old"))
        assertEquals(listOf("s1"), db.memoryEvidenceDao().findAllInScope(scope).map { it.sourceId })
    }

    @Test fun `rejected deferred accepted and confirmed claims stay out despite relabeling or a new window`() = runBlocking {
        val sources = listOf(source(1, "user: 我喜欢茶。我喜欢咖啡。我喜欢牛奶。我喜欢水果。"))
        listOf("rejected" to "茶", "deferred" to "咖啡", "accepted" to "牛奶").forEach { (status, food) ->
            reviews.insert(MemoryReviewEntity(status, scope, "fact", "旧标题", "用户喜欢$food", 0.8, status, proposalHash = status, createdAt = 1))
        }
        nodes.insert(MemoryNodeEntity("n", scope, "fact", "user", "user", "饮食", "用户喜欢水果", validFrom = 1, createdAt = 1, updatedAt = 1))
        val retry = listOf("茶", "咖啡", "牛奶", "水果").map { candidate("我喜欢$it") }
        assertTrue(writer.write(scope, sources, retry).isEmpty())
        assertEquals(3, reviews.findAllInScope(scope).size)
    }

    @Test fun `only covered jobs coalesce and wildcard lookalike users never enter the prompt`() = runBlocking {
        source(1, "user: 我喜欢茶。")
        enqueue(source(2, "assistant: 好。"))
        for (i in 3..12) source(i, "assistant: 过渡")
        source(13, "user: 我喜欢咖啡。")
        enqueue(source(14, "assistant: 收到。"))
        enqueue(source(15, "assistant: 再见。"))
        val other = "user:ux1:companion:c"
        enqueue(source(16, "user: 我喜欢牛奶。", other))
        runWorker("我喜欢茶", "我喜欢咖啡", "我喜欢牛奶")
        verify(router, times(2)).complete(any(), any())
        assertEquals(setOf("我喜欢茶。", "我喜欢咖啡。"), reviews.findAllInScope(scope).map { it.content }.toSet())
        assertTrue(reviews.findAllInScope(other).isEmpty())
        assertEquals(1, db.reflectionJobDao().findDue(other, Long.MAX_VALUE, 4).size)
    }

    @Test fun `a request not to remember excludes the entire message before inference`() = runBlocking {
        source(1, "user: 我喜欢茉莉花茶。这条不要记住。")
        source(2, "user: 我喜欢绿茶。别把这条消息保存。")
        source(3, "user: 我喜欢红茶。请别记。")
        source(4, "user: I like tea! Don’t remember this.")
        enqueue(source(5, "assistant: 好。"))
        runWorker("我喜欢茉莉花茶", auto = true)
        verifyNoInteractions(router)
        assertTrue(reviews.findAllInScope(scope).isEmpty())
        assertTrue(nodes.findAllInScope(scope).isEmpty())
    }

    @Test fun `removed sources never reach reflection even when a later cursor survives`() = runBlocking {
        val deleted = source(1, "user: 我喜欢茉莉花茶。")
        enqueue(source(2, "assistant: 收到。"))
        db.messageDao().deleteMessage(deleted.id)
        runWorker("我喜欢茉莉花茶", auto = true)
        verifyNoInteractions(router)
        assertTrue(reviews.findAllInScope(scope).isEmpty())
    }

    @Test fun `assistant questions and guesses alone never invoke inference`() = runBlocking {
        source(1, "user: 我是不是喜欢绿茶？")
        enqueue(source(2, "assistant: 我觉得你喜欢绿茶。"))
        runWorker("我喜欢绿茶", auto = true)
        verifyNoInteractions(router)
        assertTrue(reviews.findAllInScope(scope).isEmpty())
    }
}
