package com.companion.cc.domain.inference

import android.os.SystemClock
import android.util.Log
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
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class LocalRuntimeInstrumentedTest {
    private val history = listOf(InferenceMessage("system", "Story"), InferenceMessage("user", "Once upon a time"))
    private val greedy = LocalGenerationOptions(512, 24, 0f, 0.9f, 0f, 0f)

    private fun withFixture(block: suspend (File, LlamaCppInferenceEngine) -> Unit) = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val fixture = "stories260K.gguf"
        assumeTrue(assets.list("").orEmpty().contains(fixture))
        val source = File.createTempFile("llama", ".gguf", instrumentation.targetContext.cacheDir)
        val engine = LlamaCppInferenceEngine()
        try {
            assets.open(fixture).use { input -> source.outputStream().use { input.copyTo(it) } }
            block(source, engine)
        } finally {
            engine.unload()
            source.delete()
        }
    }

    @Test fun importGenerateStopResumeAndUnload() = withFixture { source, engine ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val settings = SettingsManager(context, EncryptionHelper(), Lazy { db.localModelDao() }, Lazy { engine })
        val models = RoomLocalModelRepository(context, db.localModelDao(), settings)
        try {
            check(settings.localModelIdFlow.first() == null) { "Run on a clean emulator" }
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
                val result = engine.benchmark(model)
                assertTrue(result.firstTextMillis > 0 && result.processPssBytes > 0)
                assertTrue(result.tokensPerSecond.isFinite() && result.tokensPerSecond > 0)
                assertEquals(engine.lastTokenCounts().generated, result.generatedTokens)
                assertTrue(result.generatedTokens in 1..32)
                assertEquals(0, engine.lastTokenCounts().reused)
                assertTrue(answer == generate("Once upon a time").toList().joinToString(""))
                assertEquals(0, engine.lastTokenCounts().reused)
                val overflow = runCatching { generate("story ".repeat(5000)).toList() }.exceptionOrNull()
                assertTrue(overflow?.message.orEmpty().contains("上下文"))
                engine.unload()
                assertTrue(answer == generate("Once upon a time").toList().joinToString(""))
            } finally {
                settings.selectLocalModel(null)
                models.deleteModel(model.id)
            }
            assertFalse(File(model.filePath).exists())
        } finally {
            db.close()
        }
    }

    @Test fun coldWarmAndEditedHistoryMatchIndependentGeneration() = withFixture { source, engine ->
        suspend fun measure(phase: String, messages: List<InferenceMessage>): String {
            var first = 0L
            val started = SystemClock.elapsedRealtimeNanos()
            val answer = engine.stream(source.path, messages, greedy).onEach {
                if (first == 0L) first = SystemClock.elapsedRealtimeNanos()
            }.toList().joinToString("")
            val elapsed = SystemClock.elapsedRealtimeNanos() - started
            val counts = engine.lastTokenCounts()
            assertTrue(first >= started && elapsed > 0 && answer.isNotBlank())
            assertTrue(counts.generated in 1..greedy.maxTokens)
            // End-to-end throughput includes load, prefill and UTF-8 delivery. Do not
            // compare timings across CI hosts or print prompts, replies or file paths.
            Log.i("LocalRuntimePerf", String.format(Locale.ROOT,
                "phase=%s promptTokens=%d reusedTokens=%d generatedTokens=%d ttftMs=%.3f elapsedMs=%.3f tokensPerSecond=%.2f",
                phase, counts.prompt, counts.reused, counts.generated,
                (first - started) / 1e6, elapsed / 1e6, counts.generated * 1e9 / elapsed))
            return answer
        }

        val cold = measure("cold", history)
        val original = engine.lastTokenCounts()
        assertEquals(0, original.reused)
        assertTrue(cold == measure("warm", history))
        assertEquals(original.prompt - 1, engine.lastTokenCounts().reused)

        val continued = history + InferenceMessage("assistant", cold) + InferenceMessage("user", "What happened next?")
        val next = measure("continued", continued)
        val extended = engine.lastTokenCounts()
        assertTrue(extended.reused in 1..original.prompt && extended.reused < extended.prompt)
        val edited = continued.toMutableList().apply { this[1] = InferenceMessage("user", "The little cat") }
        val branch = measure("edited", edited)
        assertTrue(engine.lastTokenCounts().reused in 1 until original.prompt)
        engine.unload()
        assertTrue(branch == measure("editedCold", edited))
        assertEquals(0, engine.lastTokenCounts().reused)
        engine.unload()
        assertTrue(next == measure("continuedCold", continued))
        assertEquals(0, engine.lastTokenCounts().reused)
    }

    @Test fun cancellationOverflowAndModelSwitchInvalidateCachedPrompt() = withFixture { source, engine ->
        suspend fun generate(options: LocalGenerationOptions = greedy, file: File = source) =
            engine.stream(file.path, history, options).toList().joinToString("")

        val baseline = generate()
        val prompt = engine.lastTokenCounts().prompt
        assertTrue(baseline.isNotBlank())
        // Collect on the producer dispatcher so first() aborts at the emission, not
        // after a fast tiny model has already filled a flowOn buffer and completed.
        val first = withContext(Dispatchers.IO) { engine.stream(source.path, history, greedy).first() }
        assertTrue(baseline.startsWith(first) && baseline == generate())
        assertEquals(0, engine.lastTokenCounts().reused)

        val short = greedy.copy(maxTokens = 6, frequencyPenalty = 0.8f, presencePenalty = 0.5f)
        val penalized = generate(short)
        assertEquals(prompt - 1, engine.lastTokenCounts().reused)
        assertTrue(engine.lastTokenCounts().generated in 1..short.maxTokens)
        assertTrue(baseline == generate())
        engine.unload()
        assertTrue(penalized == generate(short))

        val exact = greedy.copy(contextSize = prompt + greedy.maxTokens)
        assertTrue(baseline == generate(exact))
        val overflow = runCatching { generate(exact.copy(maxTokens = greedy.maxTokens + 1)) }.exceptionOrNull()
        assertTrue(overflow?.message.orEmpty().contains("上下文"))
        assertTrue(baseline == generate(exact))
        assertEquals(0, engine.lastTokenCounts().reused)

        val other = File.createTempFile("other", ".gguf", source.parentFile)
        try {
            source.copyTo(other, overwrite = true)
            assertTrue(baseline == generate(exact, other))
            assertEquals(0, engine.lastTokenCounts().reused)
        } finally {
            engine.unload()
            other.delete()
        }
    }
}
