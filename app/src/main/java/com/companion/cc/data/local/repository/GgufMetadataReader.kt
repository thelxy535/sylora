package com.companion.cc.data.local.repository

import com.companion.cc.domain.repository.LocalModelException

private val splitSuffix = Regex("""(?:^|-)\d{1,5}-of-(\d{1,5})\.gguf$""", RegexOption.IGNORE_CASE)

internal fun rejectSplitFileName(name: String) {
    val parts = splitSuffix.find(name)?.groupValues?.get(1)?.toInt() ?: return
    if (parts > 1) rejectSplit()
}

private fun rejectSplit(): Nothing = throw LocalModelException(
    "这是分片 GGUF，单个分片无法运行。请选择完整的单文件版，或在电脑上合并所有分片后重新导入。"
)

private fun invalidMetadata(): Nothing = throw LocalModelException("GGUF 元数据损坏或不受支持，请重新下载完整的单文件模型。")

/** Forward-only GGUF v2/v3 metadata scan. Reuse the import buffer even for large tokenizer arrays. */
internal class GgufMetadataReader(private val buffer: ByteArray, private val refill: () -> Int) {
    private var position = 0
    private var limit = 0
    private var consumed = 0L
    private val text = ByteArray(32) // Only short identifiers matter; never allocate from a file length.

    fun inspect(fields: Int, tensors: Long): Long {
        repeat(fields) {
            val key = shortString()
            val type = number(4).toInt()
            when (key) {
                "" -> invalidMetadata()
                "split.count" -> if (integer(type) > 1) rejectSplit()
                "split.no" -> if (integer(type) > 0) rejectSplit()
                "split.tensors.count" -> if (integer(type) > tensors) rejectSplit()
                "general.type", "general.architecture" -> {
                    if (type != STRING) invalidMetadata()
                    when (shortString()) {
                        "adapter", "imatrix", "mmproj", "clip" -> throw LocalModelException(
                            "这是辅助文件，不能单独对话。请选择带完整权重的 GGUF 文本对话模型。"
                        )
                    }
                }
                else -> skipValue(type)
            }
        }
        return consumed + position
    }

    private fun available(): Int {
        if (position == limit) {
            consumed += limit
            limit = refill()
            if (limit <= 0) invalidMetadata()
            position = 0
        }
        return limit - position
    }

    private fun number(width: Int): Long {
        var result = 0L
        repeat(width) { i ->
            available()
            result = result or ((buffer[position++].toLong() and 255L) shl (8 * i))
        }
        if (result < 0) invalidMetadata()
        return result
    }

    private fun shortString(): String? {
        val length = number(8)
        if (length > text.size) {
            skip(length)
            return null
        }
        repeat(length.toInt()) { i ->
            available()
            text[i] = buffer[position++]
        }
        return String(text, 0, length.toInt(), Charsets.UTF_8)
    }

    private fun integer(type: Int): Long = when (type) {
        0, 1, 2, 3, 4, 5, 10, 11 -> number(width(type))
        else -> invalidMetadata()
    }

    private fun width(type: Int): Int = when (type) {
        0, 1, 7 -> 1 // uint8, int8, bool
        2, 3 -> 2 // uint16, int16
        4, 5, 6 -> 4 // uint32, int32, float32
        10, 11, 12 -> 8 // uint64, int64, float64
        else -> invalidMetadata()
    }

    private fun skipValue(type: Int) {
        val element = if (type == ARRAY) number(4).toInt() else type
        val count = if (type == ARRAY) number(8) else 1L
        if (element == STRING) {
            for (i in 0L until count) skip(number(8))
        } else {
            val size = width(element)
            if (count > Long.MAX_VALUE / size) invalidMetadata()
            skip(count * size)
        }
    }

    private fun skip(length: Long) {
        var remaining = length
        while (remaining > 0) {
            val step = minOf(remaining, available().toLong()).toInt()
            position += step
            remaining -= step
        }
    }

    private companion object {
        const val STRING = 8
        const val ARRAY = 9
    }
}
