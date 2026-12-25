package com.companion.cc.data.local.repository

import com.companion.cc.domain.repository.LocalModelException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelDownloadsTest {
    @get:Rule val temp = TemporaryFolder()
    private val url = "https://example.org/model"
    private val content = ByteArray(524288) { (it % 251).toByte() }
    private val file get() = temp.root.resolve("model.part")
    private var range: String? = null
    private var ignoreRange = false
    private var wrongRange = false
    private var truncate = false
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val header = chain.request().header("Range")
        range = header
        val start = if (ignoreRange || header == null) 0 else header.removePrefix("bytes=").removeSuffix("-").toInt()
        val length = content.size - start
        val data = Buffer().write(content, start, if (truncate) length / 2 else length)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK")
            .code(if (start == 0) 200 else 206)
            .apply {
                if (start > 0) header("Content-Range", "bytes ${if (wrongRange) 0 else start}-${content.lastIndex}/${content.size}")
            }
            .body(data.asResponseBody()).build()
    }.build()

    private suspend fun download(progress: (Long) -> Unit = {}) =
        fetchModel(client, url, file, content.size.toLong(), progress)

    @Test fun `resumes the saved prefix after an incomplete body`() = runBlocking {
        truncate = true
        assertTrue(runCatching { download() }.exceptionOrNull() is IOException)
        assertEquals(content.size / 2L, file.length())
        truncate = false
        download()
        assertEquals("bytes=${content.size / 2}-", range)
        assertArrayEquals(content, file.readBytes())
    }

    @Test fun `wrong offset leaves the prefix intact and a full response replaces it`() = runBlocking {
        val prefix = content.copyOf(131)
        file.writeBytes(prefix)
        wrongRange = true
        assertTrue(runCatching { download() }.exceptionOrNull() is LocalModelException)
        assertArrayEquals(prefix, file.readBytes())
        ignoreRange = true
        download()
        assertArrayEquals(content, file.readBytes())
    }

    @Test fun `pausing while receiving leaves a resumable prefix`() = runBlocking {
        val job = launch(Dispatchers.IO) { download { if (it > 0) cancel() } }
        job.join()
        assertTrue(job.isCancelled)
        val start = file.length()
        assertTrue(start in 1 until content.size.toLong())
        download()
        assertEquals("bytes=$start-", range)
        assertArrayEquals(content, file.readBytes())
    }
}
