package com.companion.cc.data.local.repository

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Room
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.repository.LocalModelException
import dagger.Lazy
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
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

    private suspend fun assertRejected(action: suspend () -> Unit) {
        val failure = runCatching { action() }.exceptionOrNull()
        assertTrue("Expected a model error, got $failure", failure is LocalModelException)
    }

    private fun gguf(version: Int = 3, tensors: Long = 1) = ByteBuffer.allocate(4096)
        .order(ByteOrder.LITTLE_ENDIAN)
        .put("GGUF".toByteArray()).putInt(version).putLong(tensors).putLong(1).array()

    class ModelDocumentProvider : ContentProvider() {
        lateinit var file: File
        var size: Long? = null

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf("../other.gguf", this@ModelDocumentProvider.size))
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri = error("read only")
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?): Int = error("read only")
        override fun delete(uri: Uri, where: String?, args: Array<out String>?): Int = error("read only")
    }
}
