package com.companion.cc.data.exchange

import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.exchange.checkExchange
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal const val ZIP_LIMIT = 64L * 1024 * 1024
internal const val IMAGE_LIMIT = 12L * 1024 * 1024

/** No entry name is ever resolved against the filesystem. Repack without archive comments,
 * extra fields, unrelated attachments, absolute paths or unvalidated trailing bytes. */
internal object ExchangeArchive {
    private val slots = PortraitSlot.entries.associateBy { "${it.name}.png" }
    private val modelTypes = listOf(".model3.json", ".motion3.json", ".exp3.json", ".physics3.json",
        ".pose3.json", ".cdi3.json", ".userdata3.json", ".moc3", ".png")

    fun writePortraits(files: Map<PortraitSlot, File>, target: File) {
        require(PortraitSlot.NEUTRAL in files)
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            for ((slot, file) in files) {
                zip.putNextEntry(ZipEntry("${slot.name}.png"))
                file.inputStream().use { it.copyBounded(zip, IMAGE_LIMIT) }
                zip.closeEntry()
            }
        }
        checkExchange(target.length() <= ZIP_LIMIT, "形象包超过 64 MiB")
    }

    fun readPortraits(source: File, output: (PortraitSlot) -> OutputStream): List<PortraitSlot> {
        val found = mutableListOf<PortraitSlot>()
        read(source, slots.size, IMAGE_LIMIT) { name, stream, limit ->
            val slot = requireNotNull(slots[name])
            output(slot).use { stream.copyBounded(it, limit) }
            found += slot
        }
        checkExchange(PortraitSlot.NEUTRAL in found, "缺少日常立绘 NEUTRAL.png")
        return found.sortedBy { it.ordinal }
    }

    fun model(source: File, target: File): Int {
        var manifests = 0
        var binaries = 0
        var textures = 0
        var count = 0
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            read(source, 1024, 32L * 1024 * 1024) { name, stream, limit ->
                checkExchange(modelTypes.any { name.endsWith(it, true) }, "请移除模型以外的文件，仅保留模型配置、动作、贴图和 moc3")
                if (name.endsWith(".model3.json", true)) manifests++
                if (name.endsWith(".moc3", true)) binaries++
                if (name.endsWith(".png", true)) textures++
                zip.putNextEntry(ZipEntry(name))
                if (name.endsWith(".json", true)) {
                    checkExchange(limit <= JSON_LIMIT, "单个模型配置不能超过 2 MiB")
                    val bytes = java.io.ByteArrayOutputStream(limit.toInt())
                    stream.copyBounded(bytes, limit)
                    ExchangeCodec.inspect(bytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
                    bytes.writeTo(zip)
                } else stream.copyBounded(zip, limit)
                zip.closeEntry()
                count++
            }
        }
        checkExchange(manifests == 1 && binaries == 1 && textures > 0, "请提供一套完整的 Live2D 模型、配置和贴图")
        checkExchange(target.length() <= ZIP_LIMIT, "模型包超过 64 MiB")
        return count
    }

    private fun read(source: File, maxFiles: Int, maxEntry: Long, copy: (String, InputStream, Long) -> Unit) {
        checkExchange(source.length() in 1..ZIP_LIMIT, "形象包为空或超过 64 MiB")
        ZipFile(source).use { zip ->
            checkExchange(zip.size() in 1..maxFiles, "形象包内文件数量异常")
            val names = hashSetOf<String>()
            var remaining = 96L * 1024 * 1024
            for (entry in zip.entries()) {
                val name = entry.name
                checkExchange(name.length in 1..512 && name.none { it == '\\' || it == ':' || it.isISOControl() } &&
                    name.removeSuffix("/").split('/').none { it.isBlank() || it == "." || it == ".." } && names.add(name.lowercase()),
                    "形象包包含不安全或重复路径")
                if (entry.isDirectory) {
                    require(entry.size == 0L)
                    continue
                }
                checkExchange(entry.size in 1..minOf(remaining, maxEntry), "形象文件为空或展开后过大")
                remaining -= entry.size
                CheckedInputStream(zip.getInputStream(entry), CRC32()).use { input ->
                    copy(name, input, entry.size)
                    checkExchange(input.checksum.value == entry.crc, "形象包校验失败")
                }
            }
        }
    }
}
