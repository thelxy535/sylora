package com.companion.cc.domain.inference

import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.inference.LlamaCppInferenceEngine
import com.companion.cc.data.local.repository.RoomLocalModelRepository
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.api.StreamChatService
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import com.companion.cc.util.EncryptionHelper
import com.google.gson.Gson
import dagger.Lazy
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class LocalRuntimeInstrumentedTest {
    @Test fun importGenerateStopResumeAndUnload() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val assets = instrumentation.context.assets
        val fixture = "stories260K.gguf"
        assumeTrue(assets.list("").orEmpty().contains(fixture))
        val source = File.createTempFile("llama", ".gguf", context.cacheDir)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val engine = LlamaCppInferenceEngine()
        val settings = SettingsManager(context, EncryptionHelper(), Lazy { db.localModelDao() }, Lazy { engine })
        val models = RoomLocalModelRepository(context, db.localModelDao(), settings)
        try {
            check(settings.localModelIdFlow.first() == null) { "Run on a clean emulator" }
            assets.open(fixture).use { input -> source.outputStream().use { input.copyTo(it) } }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", source)
            val model = models.importModel(uri)
            try {
                assertEquals("270cba1bd5109f42d03350f60406024560464db173c0e387d91f0426d3bd256d", model.sha256)
                settings.selectLocalModel(model.id)
                val http = OkHttpClient.Builder().addInterceptor { error("Unexpected network request") }.build()
                val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(http)
                    .addConverterFactory(GsonConverterFactory.create()).build().create(SiliconFlowApi::class.java)
                val chat = StreamSendMessageUseCase(TextGenerationRouter(settings, models, engine, StreamChatService(http, Gson()), api))
                val params = ApiParameters(0.0, 0.9, 24, 0.0, 0.0)
                suspend fun generate(text: String) = chat("Story", listOf(mapOf("role" to "user", "content" to text)), params)
                val start = generate("Once upon a time").first { it.isNotBlank() }
                val answer = generate("Once upon a time").toList().joinToString("")
                assertTrue(answer.contains(start) && answer.isNotBlank())
                val overflow = runCatching { generate("story ".repeat(5000)).toList() }.exceptionOrNull()
                assertTrue(overflow?.message.orEmpty().contains("上下文"))
                engine.unload()
                assertEquals(answer, generate("Once upon a time").toList().joinToString(""))
            } finally {
                settings.selectLocalModel(null)
                models.deleteModel(model.id)
            }
            assertFalse(File(model.filePath).exists())
        } finally {
            engine.unload()
            db.close()
            source.delete()
        }
    }
}
