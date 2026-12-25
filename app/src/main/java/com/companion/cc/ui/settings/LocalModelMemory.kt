package com.companion.cc.ui.settings

import com.companion.cc.domain.model.localContextSizes

private const val MIB = 1024L * 1024

/** A snapshot, not an allocation guarantee. Keep system headroom and use at most half of RAM. */
internal class LocalModelMemory(
    val totalBytes: Long,
    val availableBytes: Long,
    systemThresholdBytes: Long,
    lowMemory: Boolean,
    val is64Bit: Boolean
) {
    val budgetBytes: Long? = when {
        !is64Bit || totalBytes <= 0 -> null
        lowMemory -> 0L
        else -> {
            val reserve = maxOf(systemThresholdBytes, totalBytes / 8, 384 * MIB)
            minOf(totalBytes / 2, (availableBytes - reserve).coerceAtLeast(0))
        }
    }

    // Allow for the runtime plus a full KV cache at an estimated 128 KiB per token.
    // Actual use varies with model architecture, prompt length, and memory mapping.
    private fun overhead(contextSize: Int) = 256 * MIB + contextSize * 128L * 1024

    fun fileBudget(contextSize: Int): Long? = budgetBytes?.let { (it - overhead(contextSize)).coerceAtLeast(0) }

    fun recommendation(): String {
        if (!is64Bit) return "当前为 32 位进程，无法运行本地模型。请在 64 位系统上安装 64 位版。"
        val budget = budgetBytes ?: return "无法估算内存。建议先试 0.5B 的 Q4 量化对话模型。"
        val standard = budget - overhead(4096)
        return when {
            standard >= 2304 * MIB -> "建议先试 1–3B 的 Q4_K_M 对话模型，4096 词元。"
            standard >= 1280 * MIB -> "建议先试 1–1.5B 的 Q4_K_M 对话模型，4096 词元。"
            standard >= 512 * MIB -> "建议先试 0.5B 的 Q4 量化对话模型，4096 词元。"
            budget - overhead(2048) >= 512 * MIB -> "建议先试 0.5B 的 Q4 量化对话模型，改用 2048 词元。"
            else -> "可用内存偏低。请先关闭其他应用并刷新，再尝试小于 0.5B 的 Q4 模型。"
        }
    }

    fun warning(sizeBytes: Long, contextSize: Int): String? {
        val remaining = (budgetBytes ?: return null) - sizeBytes
        if (remaining >= overhead(contextSize)) return null
        val shorter = localContextSizes.lastOrNull { it < contextSize && remaining >= overhead(it) }
        return if (shorter != null) "预计超出内存预算，建议缩短至 $shorter 词元。"
        else "预计超出内存预算，可能加载失败。请释放内存或换用更小的量化模型。"
    }
}
