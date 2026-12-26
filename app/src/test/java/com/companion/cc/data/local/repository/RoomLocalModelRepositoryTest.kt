package com.companion.cc.data.local.repository

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Room
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.dao.LocalModelDao
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.LocalModelEntity
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.domain.model.dailyModel
import com.companion.cc.domain.repository.LocalModelException
import dagger.Lazy
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoomLocalModelRepositoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val uri = Uri.parse("content://test.models/document/1")
    private val directory = File(context.filesDir, "models")
    private val engine = mock<LocalInferenceEngine>()
    private lateinit var database: AppDatabase
    private lateinit var settings: SettingsManager
    private lateinit var repository: RoomLocalModelRepository
    private lateinit var provider: ModelDocumentProvider

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val dao = database.localModelDao()
        settings = SettingsManager(context, mock(), Lazy { dao }, Lazy { engine })
        repository = RoomLocalModelRepository(context, dao, settings)
        provider = Robolectric.setupContentProvider(ModelDocumentProvider::class.java, "test.models")
        provider.file = File(context.cacheDir, "source.gguf")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { provider.file.inputStream() }
    }

    @After
    fun tearDown() {
        database.close()
        directory.deleteRecursively()
        provider.file.delete()
    }

    @Test
    fun `only explicit selection changes routing and the active copy cannot be removed`() = runTest {
        val bytes = gguf()
        provider.file.writeBytes(bytes)
        provider.size = bytes.size.toLong()
        var progress = 0L
        val model = repository.importModel(uri) { copied, total ->
            assertEquals(provider.size, total)
            progress = copied
        }
        assertEquals(bytes.size.toLong(), progress)
        val copy = File(model.filePath)
        assertArrayEquals(bytes, copy.readBytes())
        assertEquals(directory, copy.parentFile)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, model.sha256)
        assertNull(settings.localModelIdFlow.first())
        settings.selectLocalModel(model.id)
        try {
            assertRejected { repository.deleteModel(model.id) }
            assertRejected { repository.importModel(uri) }
            assertEquals(model, repository.observeModels().first().single())
            assertEquals(listOf(copy), directory.listFiles().orEmpty().toList())
            assertTrue(copy.delete())
            assertRejected { settings.selectLocalModel("missing") }
            assertEquals(model.id, settings.localModelIdFlow.first())
            assertEquals(model.id, repository.importModel(uri).id)
            assertArrayEquals(bytes, copy.readBytes())
            provider.file.writeBytes(bytes.apply { this[lastIndex] = 1 })
            val second = repository.importModel(uri)
            settings.selectLocalModel(second.id)
            repository.deleteModel(model.id)
            assertFalse(copy.exists())
            assertEquals(second.id, settings.localModelIdFlow.first())
        } finally {
            settings.selectLocalModel(null)
        }
        assertNull(settings.localModelIdFlow.first())
        verify(engine, times(3)).unload()
        assertTrue(provider.file.isFile)
    }

    @Test
    fun `context is scoped to one model and survives repair without changing routing`() = runTest {
        provider.file.writeBytes(gguf())
        val active = repository.importModel(uri)
        provider.file.writeBytes(gguf(version = 2))
        val other = repository.importModel(uri)
        settings.selectLocalModel(active.id)
        try {
            repository.setContextSize(other.id, 8192)
            assertEquals(active, repository.getModel(active.id))
            repository.setContextSize(active.id, 2048)
            assertRejected { repository.setContextSize(active.id, 2049) }
            assertRejected { repository.setContextSize("missing", 4096) }
            val updated = active.copy(contextSize = 2048)
            assertEquals(updated, repository.getModel(active.id))
            assertEquals(other.copy(contextSize = 8192), repository.getModel(other.id))
            assertTrue(File(active.filePath).delete())
            provider.file.writeBytes(gguf())
            assertEquals(updated, repository.importModel(uri))
            assertEquals(active.id, settings.localModelIdFlow.first())
        } finally {
            settings.selectLocalModel(null)
        }
    }

    @Test
    fun `named and renamed shards are rejected even after a large tokenizer array`() = runTest {
        provider.displayName = "chat-00001-of-00002.GGUF"
        provider.file.writeBytes(gguf())
        val named = assertRejected { repository.importModel(uri) { _, _ -> error("copy began") } }
        assertTrue(named.contains("合并"))
        provider.displayName = "renamed.gguf"
        provider.file.writeBytes(gguf(fields = 2, capacity = 300_000) {
            putString("tokenizer.ggml.tokens")
            putInt(9).putInt(8).putLong(2)
            putString("split.count")
            putLong(265_000)
            position(position() + 265_000)
            putString("split.count")
            putInt(2).putShort(2)
        })
        assertTrue(assertRejected { repository.importModel(uri) }.contains("分片"))
        provider.file.writeBytes(gguf { putString("split.no"); putInt(4).putInt(1) })
        assertTrue(assertRejected { repository.importModel(uri) }.contains("分片"))
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertTrue(repository.observeModels().first().isEmpty())
        assertNull(settings.localModelIdFlow.first())
    }

    @Test
    fun `metadata values resembling split markers do not reject a single file`() = runTest {
        val bytes = gguf(fields = 3) {
            putString("general.name")
            putInt(8)
            putString("split.count")
            putString("tokenizer.ggml.scores")
            putInt(9).putInt(6).putLong(2).putFloat(1f).putFloat(0f)
            putString("split.count")
            putInt(2).putShort(1)
        }
        provider.file.writeBytes(bytes)
        assertArrayEquals(bytes, File(repository.importModel(uri).filePath).readBytes())
    }

    @Test
    fun `reject auxiliary and corrupt metadata without retaining a model or allocating from lengths`() = runTest {
        provider.file.writeBytes(gguf { putString("general.type"); putInt(8); putString("adapter") })
        assertTrue(assertRejected { repository.importModel(uri) }.contains("辅助文件"))
        for (bytes in listOf(
            gguf { putLong(-1) },
            gguf { putString("general.name"); putInt(8).putLong(8000) },
            gguf { putString("weights"); putInt(9).putInt(12).putLong(Long.MAX_VALUE) },
            gguf { putString("split.count"); putInt(9) }
        )) {
            provider.file.writeBytes(bytes)
            assertRejected { repository.importModel(uri) }
        }
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertTrue(repository.observeModels().first().isEmpty())
    }

    @Test
    fun `reject invalid header and impossible advertised sizes before copying`() = runTest {
        val invalid = listOf(
            byteArrayOf(71, 71, 85, 70),
            gguf().apply { this[0] = 0 },
            gguf(version = 9),
            gguf(tensors = 0),
            gguf(tensors = Long.MAX_VALUE)
        )
        for (bytes in invalid) {
            provider.file.writeBytes(bytes)
            assertRejected { repository.importModel(uri) { _, _ -> error("copy began") } }
        }
        provider.file.writeBytes(gguf())
        for (size in listOf(0L, 24L, Long.MAX_VALUE)) {
            provider.size = size
            assertRejected { repository.importModel(uri) { _, _ -> error("copy began") } }
        }
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertTrue(repository.observeModels().first().isEmpty())
    }

    @Test
    fun `early EOF excess bytes and cancellation of unknown length leave no partial model`() = runTest {
        provider.file.writeBytes(gguf().copyOf(2 * 1024 * 1024))
        for (size in listOf(provider.file.length() - 1, provider.file.length() + 1)) {
            provider.size = size
            assertRejected { repository.importModel(uri) }
        }
        provider.size = null
        val importing = launch {
            repository.importModel(uri) { copied, total ->
                assertNull(total)
                if (copied > 0) cancel()
            }
        }
        importing.join()
        assertTrue(importing.isCancelled)
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertTrue(repository.observeModels().first().isEmpty())
        val imported = repository.importModel(uri)
        assertEquals(provider.file.length(), imported.sizeBytes)
    }

    @Test
    fun `download must match its digest and GGUF before promotion and preserve the selected model`() = runTest {
        provider.file.writeBytes(gguf(version = 2))
        val active = repository.importModel(uri)
        settings.selectLocalModel(active.id)
        val bytes = gguf()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = CatalogModel("test", "", "", "", "", "new.gguf", bytes.size.toLong(), sha)
        val partial = model.partialFile(context)
        try {
            val prefix = bytes.copyOf(512)
            partial.writeBytes(prefix)
            assertTrue(assertRejected { repository.importDownload(model) }.contains("继续下载"))
            assertArrayEquals(prefix, partial.readBytes())
            partial.writeBytes(bytes.copyOf().apply { this[lastIndex] = 1 })
            assertTrue(assertRejected { repository.importDownload(model) }.contains("SHA-256"))
            assertFalse(partial.exists())
            partial.writeBytes(bytes.copyOf().apply { this[0] = 0 })
            assertTrue(assertRejected { repository.importDownload(model) }.contains("GGUF"))
            assertFalse(partial.exists())
            assertEquals(active, repository.observeModels().first().single())
            partial.writeBytes(bytes)
            val added = repository.importDownload(model)
            assertArrayEquals(bytes, File(added.filePath).readBytes())
            assertFalse(partial.exists())
            assertEquals(active.id, settings.localModelIdFlow.first())
            partial.writeBytes(bytes)
            assertRejected { repository.importDownload(model) }
            assertFalse(partial.exists())
            assertEquals(2, repository.observeModels().first().size)
        } finally {
            settings.selectLocalModel(null)
            partial.delete()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `restore waits for consent and discard never imports the checkpoint`() = runBlocking {
        val file = dailyModel.partialFile(context)
        file.writeBytes(gguf())
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val downloads = ModelDownloads(context, repository)
                val restored = downloads.state.first { it != null }
                assertEquals(TransferPhase.PAUSED, restored?.phase)
                assertEquals(file.length(), restored?.bytes)
                downloads.stop(discard = true)
                downloads.state.first { it == null }
                assertFalse(file.exists())
                assertTrue(repository.observeModels().first().isEmpty())
            }
        } finally {
            Dispatchers.resetMain()
            file.delete()
        }
    }

    @Test
    fun `failed database insert restores a verified download for offline import`() = runTest {
        val full = object : LocalModelDao by database.localModelDao() {
            override suspend fun insert(model: LocalModelEntity) = throw SQLiteFullException()
        }
        val bytes = gguf()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = CatalogModel("test", "", "", "", "", "new.gguf", bytes.size.toLong(), sha)
        val partial = model.partialFile(context)
        try {
            partial.writeBytes(bytes)
            val failure = runCatching { RoomLocalModelRepository(context, full, settings).importDownload(model) }
            assertTrue(failure.exceptionOrNull() is SQLiteFullException)
            assertArrayEquals(bytes, partial.readBytes())
            assertTrue(repository.observeModels().first().isEmpty())
            assertTrue(directory.listFiles().isNullOrEmpty())
            val added = repository.importDownload(model)
            assertArrayEquals(bytes, File(added.filePath).readBytes())
            assertFalse(partial.exists())
        } finally {
            partial.delete()
        }
    }

    private suspend fun assertRejected(action: suspend () -> Unit): String {
        val failure = runCatching { action() }.exceptionOrNull()
        assertTrue("Expected a model error, got $failure", failure is LocalModelException)
        return failure?.message.orEmpty()
    }

    private fun ByteBuffer.putString(value: String) {
        val bytes = value.toByteArray()
        putLong(bytes.size.toLong()).put(bytes)
    }

    private fun gguf(
        version: Int = 3,
        tensors: Long = 1,
        fields: Long = 1,
        capacity: Int = 4096,
        metadata: ByteBuffer.() -> Unit = { putString("general.architecture"); putInt(8); putString("llama") }
    ) = ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN)
        .put("GGUF".toByteArray()).putInt(version).putLong(tensors).putLong(fields).apply(metadata).array()

    class ModelDocumentProvider : ContentProvider() {
        lateinit var file: File
        var size: Long? = null
        var displayName = "../other.gguf"

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf(displayName, this@ModelDocumentProvider.size))
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri = error("read only")
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?): Int = error("read only")
        override fun delete(uri: Uri, where: String?, args: Array<out String>?): Int = error("read only")
    }
}
