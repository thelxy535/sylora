package com.companion.cc.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.companion.cc.BuildConfig
import com.companion.cc.domain.update.ApkIdentity
import com.companion.cc.domain.update.AppRelease
import com.companion.cc.domain.update.compatibleUpdate
import com.companion.cc.domain.update.selectRelease
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Response
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal class UpdateRejected(val reason: String) : IOException(reason)

@Singleton
internal class GithubUpdates @Inject constructor(@ApplicationContext private val context: Context) {
    // Do not use the chat client: no credentials or user-configured host on update requests.
    private val client by lazy {
        OkHttpClient.Builder().followSslRedirects(false).callTimeout(5, TimeUnit.MINUTES)
            .addNetworkInterceptor { chain ->
                val url = chain.request().url
                if (!url.isHttps || url.port != 443 || url.host !in TRUSTED_HOSTS) {
                    throw UpdateRejected("更新地址异常，已停止请求。")
                }
                chain.proceed(chain.request())
            }.build()
    }

    // Closing the call also wakes a blocked connect/read; checking cancellation between chunks alone cannot.
    private suspend fun <T> Call.consume(block: suspend (Response) -> T): T = coroutineScope {
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!this@coroutineScope.isActive) this@consume.cancel()
            }
        }
        try {
            execute().use { block(it) }
        } catch (e: IOException) {
            ensureActive()
            throw e
        } finally {
            closer.cancel()
        }
    }

    suspend fun latest(previews: Boolean): AppRelease? = withContext(Dispatchers.IO) {
        val endpoint = "https://api.github.com/repos/thelxy535/sylora/releases?per_page=100"
        val call = client.newCall(Request.Builder().url(endpoint).build())
        call.timeout().timeout(30, TimeUnit.SECONDS)
        call.consume { response ->
            if (!response.isSuccessful) throw IOException()
            val source = response.body?.source() ?: throw IOException()
            if (source.request(4L * 1024 * 1024 + 1)) throw UpdateRejected("更新列表过大，请稍后重试。")
            selectRelease(source.readUtf8(), BuildConfig.VERSION_NAME, previews)
        }
    }

    private fun target(release: AppRelease) = File(context.cacheDir, "updates/${release.sha256}.apk")

    suspend fun download(release: AppRelease, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val apk = target(release)
        val folder = requireNotNull(apk.parentFile)
        folder.mkdirs()
        if (folder.usableSpace < release.size + 16L * 1024 * 1024) throw UpdateRejected("存储空间不足，请清理后重试。")
        val part = File.createTempFile("download-", ".part", folder)
        try {
            val call = client.newCall(Request.Builder().url(release.apkUrl).build())
            call.consume { response ->
                if (!response.isSuccessful) throw IOException()
                val input = response.body?.byteStream() ?: throw IOException()
                part.outputStream().use { out ->
                    verifyStream(input, release, out, progress)
                }
            }
            currentCoroutineContext().ensureActive()
            if (!part.renameTo(apk)) throw IOException()
            try {
                verifyIdentity(apk, release)
            } catch (rejected: UpdateRejected) {
                apk.delete()
                throw rejected
            }
            folder.listFiles()?.forEach { file ->
                if (file != apk && (file.extension == "apk" || file.lastModified() < System.currentTimeMillis() - 86_400_000L)) file.delete()
            }
        } finally {
            part.delete()
        }
    }

    suspend fun installer(release: AppRelease): Intent = withContext(Dispatchers.IO) {
        val apk = target(release)
        if (!apk.isFile) throw UpdateRejected("安装包已清理，请重新下载。")
        apk.inputStream().use { verifyStream(it, release) }
        verifyIdentity(apk, release)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Suppress("DEPRECATION")
    private fun verifyIdentity(apk: File, release: AppRelease) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val current = pm.getPackageInfo(context.packageName, flags).identity()
        val next = pm.getPackageArchiveInfo(apk.absolutePath, flags)?.identity()
        if (next == null || !compatibleUpdate(current, next, release.tag, Build.VERSION.SDK_INT)) {
            throw UpdateRejected("包名、签名、版本或设备要求不匹配，已阻止安装。请保留当前应用和数据。")
        }
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.identity(): ApkIdentity {
        val certs = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        val info = applicationInfo ?: throw UpdateRejected("无法读取安装包。")
        return ApkIdentity(packageName, versionName,
            if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong(),
            certs.orEmpty().mapTo(mutableSetOf()) { it.toCharsString() }, info.minSdkVersion,
            info.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    }

    private companion object {
        val TRUSTED_HOSTS = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    }
}

internal suspend fun verifyStream(
    input: InputStream,
    release: AppRelease,
    output: java.io.OutputStream? = null,
    onProgress: (Int) -> Unit = {}
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    var percent = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count == -1) break
        written += count
        if (written > release.size) throw UpdateRejected("安装包大小异常，已中止下载。")
        digest.update(buffer, 0, count)
        output?.write(buffer, 0, count)
        val next = (written * 100 / release.size).toInt()
        if (next != percent) {
            percent = next
            onProgress(next)
        }
    }
    if (written != release.size || digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
        throw UpdateRejected("安装包不完整或校验失败，请重新下载。")
    }
}
