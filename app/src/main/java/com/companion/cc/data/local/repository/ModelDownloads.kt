package com.companion.cc.data.local.repository

import android.content.Context
import android.database.sqlite.SQLiteException
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.domain.model.modelCatalog
import com.companion.cc.domain.repository.LocalModelException
import com.companion.cc.domain.repository.LocalModelRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8

internal fun CatalogModel.partialFile(context: Context) = File(context.filesDir, "$sha256.part")

internal enum class TransferPhase { DOWNLOADING, VERIFYING, PAUSED, FAILED, COMPLETE, STOPPING }

internal data class ModelTransfer(
    val model: CatalogModel,
    val source: String,
    val phase: TransferPhase,
    val bytes: Long = 0,
    val message: String? = null
) {
    val busy get() = phase == TransferPhase.DOWNLOADING || phase == TransferPhase.VERIFYING ||
        phase == TransferPhase.STOPPING
}

/** One private transfer survives navigation. After process death only an explicit resume uses the network. */
@Singleton
class ModelDownloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: LocalModelRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Never use the chat client's authentication interceptor for public model hosts or their CDNs.
    private val client by lazy { OkHttpClient.Builder().followSslRedirects(false).readTimeout(30, TimeUnit.SECONDS).build() }
    private val current = MutableStateFlow<ModelTransfer?>(null)
    internal val state = current.asStateFlow()
    private var job: Job? = null

    private val restore = scope.launch {
        current.value = withContext(Dispatchers.IO) {
            val model = modelCatalog.firstOrNull { it.partialFile(context).isFile } ?: return@withContext null
            ModelTransfer(model, model.sources.keys.first(), TransferPhase.PAUSED, model.partialFile(context).length())
        }
    }

    internal fun start(model: CatalogModel, source: String) {
        if (!restore.isCompleted) {
            scope.launch { restore.join(); start(model, source) }
            return
        }
        if (job?.isCompleted == false) return
        val previous = current.value
        if (previous != null && previous.model != model && previous.phase != TransferPhase.COMPLETE) return
        val url = model.sources.getValue(source)
        val transfer = ModelTransfer(model, source, TransferPhase.DOWNLOADING,
            previous?.takeIf { it.model == model && it.phase != TransferPhase.COMPLETE }?.bytes ?: 0)
        current.value = transfer
        job = scope.launch {
            val file = model.partialFile(context)
            try {
                withContext(Dispatchers.IO) {
                    fetchModel(client, url, file, model.bytes) { bytes ->
                        current.update { if (it?.phase == TransferPhase.DOWNLOADING) it.copy(bytes = bytes) else it }
                    }
                }
                current.value = transfer.copy(phase = TransferPhase.VERIFYING, bytes = model.bytes)
                val imported = repository.importDownload(model)
                current.value = transfer.copy(phase = TransferPhase.COMPLETE, bytes = model.bytes,
                    message = "已校验并导入 ${model.name} · ${imported.contextSize} 词元。当前对话模式未改变。")
            } catch (error: CancellationException) {
                throw error
            } catch (error: LocalModelException) {
                failed(transfer, error.message.orEmpty())
            } catch (_: UnknownHostException) {
                failed(transfer, "无法连接 $source，请检查网络或更换来源。")
            } catch (_: SocketTimeoutException) {
                failed(transfer, "$source 响应超时，请重试或更换来源。")
            } catch (_: IOException) {
                failed(transfer, "下载或写入中断，请检查网络与存储空间，可重试或更换来源。")
            } catch (_: SQLiteException) {
                failed(transfer, "模型库写入失败，请检查剩余空间后重试。")
            }
        }
    }

    private suspend fun failed(transfer: ModelTransfer, message: String) {
        val bytes = withContext(Dispatchers.IO) { transfer.model.partialFile(context).length() }
        current.value = transfer.copy(phase = TransferPhase.FAILED, bytes = bytes, message = message)
    }

    internal fun stop(discard: Boolean) {
        val transfer = current.value ?: return
        if (transfer.phase != TransferPhase.DOWNLOADING && transfer.phase != TransferPhase.PAUSED &&
            transfer.phase != TransferPhase.FAILED) return
        val previous = job
        current.value = transfer.copy(phase = TransferPhase.STOPPING)
        job = scope.launch {
            previous?.cancelAndJoin()
            current.value = withContext(Dispatchers.IO) {
                val file = transfer.model.partialFile(context)
                when {
                    !discard -> transfer.copy(phase = TransferPhase.PAUSED, bytes = file.length())
                    !file.exists() || file.delete() -> null
                    else -> transfer.copy(phase = TransferPhase.FAILED, message = "未能清除下载文件，请重试。")
                }
            }
        }
    }
}

private val ggufMagic = "GGUF".encodeUtf8()

/** If Range was ignored, consume the redundant bytes without truncating the saved prefix. */
internal suspend fun fetchModel(client: OkHttpClient, url: String, file: File, total: Long, progress: (Long) -> Unit) = coroutineScope {
    val directory = checkNotNull(file.parentFile)
    val offset = file.length()
    if (offset > total) throw LocalModelException("临时文件过大，请取消下载后重试。")
    directory.requireSpace(total - offset)
    if (offset == total) return@coroutineScope
    progress(offset)
    val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
        if (offset > 0) header("Range", "bytes=$offset-")
    }.build()
    val call = client.newCall(request)
    val cancel = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        call.execute().use { response ->
            val ranges = response.headers("Content-Range")
            val start = when (response.code) {
                200 -> {
                    if (ranges.isNotEmpty()) throw LocalModelException("下载源返回的文件范围异常，请更换来源。")
                    0L
                }
                206 -> {
                    if (ranges.singleOrNull() != "bytes $offset-${total - 1}/$total") {
                        throw LocalModelException("下载源返回的续传位置不符，请更换来源或取消后重试。")
                    }
                    offset
                }
                else -> throw LocalModelException("下载源返回 HTTP ${response.code}，请更换来源或稍后重试。")
            }
            val body = response.body ?: throw IOException("Missing body")
            val type = body.contentType()
            if (body.contentLength() != -1L && body.contentLength() != total - start ||
                response.headers("Content-Encoding").any { !it.equals("identity", ignoreCase = true) } ||
                type?.type == "text" || type?.subtype?.let { it.endsWith("json") || it.endsWith("xml") } == true) {
                throw LocalModelException("下载内容与目录不符，请换一个来源。")
            }
            ensureActive()
            val source = body.source()
            if (start == 0L && !source.rangeEquals(0, ggufMagic)) {
                throw LocalModelException("下载源未返回 GGUF 模型，请更换来源。")
            }
            if (start < offset) source.skip(offset)
            ensureActive()
            var written = offset
            FileOutputStream(file, true).use { output ->
                val buffer = ByteArray(256 * 1024)
                val stream = body.byteStream()
                var next = written
                while (true) {
                    ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    ensureActive()
                    if (count > total - written) {
                        output.channel.truncate(offset)
                        throw LocalModelException("下载内容超出文件大小，请更换来源。")
                    }
                    output.write(buffer, 0, count)
                    written += count
                    if (written >= next) {
                        directory.requireSpace(total - written)
                        progress(written)
                        next = written + 2 * 1024 * 1024
                    }
                }
                if (written != total) throw LocalModelException("下载提前中断，已保留进度，请继续下载或更换来源。")
                ensureActive()
                output.fd.sync()
                progress(written)
            }
        }
    } finally {
        cancel.cancel()
    }
}
