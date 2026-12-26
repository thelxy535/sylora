package com.companion.cc.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipFile

private object NativeAvatar {
    init { System.loadLibrary("sylora_avatar") }
    external fun open(archive: AvatarArchive, manifest: ByteArray): Long
    external fun frame(handle: Long, bitmap: Bitmap, dt: Double, slot: Int, x: Float, y: Float, tap: Boolean, mouth: Float): Boolean
    external fun close(handle: Long)
}

private fun checkModel(ok: Boolean, reason: String) {
    if (!ok) throw PortraitImportException(reason)
}

/** Virtual files only. No extraction, executable content, external URI or network resolver. */
private class AvatarArchive(private val zip: ZipFile) {
    private var texturePixels = 0L
    private var decoded: Bitmap? = null

    fun load(): Long {
        checkModel(zip.size() in 1..1024, "模型包须包含 1–1024 个条目")
        val names = HashSet<String>()
        var total = 0L
        var manifest: String? = null
        for (entry in zip.entries()) {
            val name = entry.name
            checkModel(name.length <= 1024 && name.none { it == '\\' || it == ':' || it.isISOControl() } &&
                name.removeSuffix("/").split('/').none { it.isEmpty() || it == ".." || it == "." } && names.add(name),
                "模型包内存在无效或重复的路径")
            checkModel(entry.size in 0L..MAX_ENTRY, "模型包内单个文件不能超过 32 MiB")
            total += entry.size
            checkModel(total <= MAX_TOTAL, "模型包展开后不能超过 96 MiB")
            if (!entry.isDirectory && name.endsWith(".model3.json", ignoreCase = true) &&
                !name.startsWith("__MACOSX/") && !name.substringAfterLast('/').startsWith("._")) {
                checkModel(manifest == null, "一个 ZIP 只能包含一个 Live2D 模型")
                manifest = name
            }
        }
        val path = manifest ?: throw PortraitImportException("ZIP 内缺少 .model3.json 模型配置")
        return try {
            NativeAvatar.open(this, path.encodeToByteArray())
        } finally {
            decoded?.recycle()
        }
    }

    // Called synchronously by native open. Read at most the declared, bounded size plus one byte.
    fun readEntry(path: ByteArray): ByteArray? {
        val name = path.decodeToString()
        if (!name.endsWith(".json", true) && !name.endsWith(".moc3", true) && !name.endsWith(".png", true)) return null
        val entry = zip.getEntry(name) ?: return null
        if (entry.isDirectory || entry.size !in 1L..MAX_ENTRY) return null
        val data = ByteArray(entry.size.toInt())
        DataInputStream(zip.getInputStream(entry)).use {
            it.readFully(data)
            checkModel(it.read() == -1 && CRC32().apply { update(data) }.value == entry.crc, "模型包文件损坏")
        }
        return data
    }

    fun decodeTexture(path: ByteArray): Bitmap? {
        decoded?.recycle() // The preceding texture has already been copied to its mip chain.
        val bytes = readEntry(path) ?: return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        checkModel(options.outMimeType == "image/png" && options.outWidth in 1..8192 && options.outHeight in 1..8192,
            "贴图须为有效 PNG，长边不超过 8192 像素")
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 2048) sample *= 2
        texturePixels += ((options.outWidth + sample - 1) / sample).toLong() * ((options.outHeight + sample - 1) / sample)
        checkModel(texturePixels <= 16L * 1024 * 1024, "模型贴图过多，请使用精简贴图包")
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        options.inPremultiplied = false
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return decoded
    }

    private companion object {
        const val MAX_ENTRY = 32L * 1024 * 1024
        const val MAX_TOTAL = 96L * 1024 * 1024
    }
}

/** Confined to one rendering coroutine. The ZIP is closed before the first frame. */
internal class AvatarSession private constructor(private var handle: Long) : Closeable {
    fun draw(bitmap: Bitmap, dt: Double, slot: PortraitSlot, x: Float = 0f, y: Float = 0f, tap: Boolean = false, mouth: Float = 0f) {
        check(handle != 0L)
        checkModel(NativeAvatar.frame(handle, bitmap, dt, slot.ordinal, x, y, tap, mouth), "无法渲染动态形象，请切换立绘或更换模型包")
    }

    override fun close() {
        if (handle != 0L) NativeAvatar.close(handle)
        handle = 0L
    }

    companion object {
        const val MAX_BYTES = 64L * 1024 * 1024

        fun open(file: File): AvatarSession {
            checkModel(Process.is64Bit(), "动态形象需要 64 位应用环境")
            val handle = try {
                ZipFile(file).use { AvatarArchive(it).load() }
            } catch (_: IOException) {
                throw PortraitImportException("无法读取 ZIP，请选择完整、未加密的 Live2D 模型包")
            } catch (e: IllegalArgumentException) {
                if (e is PortraitImportException) throw e
                throw PortraitImportException("模型包格式无效，请使用 UTF-8 文件名")
            }
            checkModel(handle != 0L, "请检查 .model3.json、.moc3 和 PNG 贴图是否完整、兼容且路径正确")
            return AvatarSession(handle)
        }
    }
}
