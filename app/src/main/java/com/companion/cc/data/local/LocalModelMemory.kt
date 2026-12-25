package com.companion.cc.data.local

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import com.companion.cc.domain.model.compactModel
import com.companion.cc.domain.model.dailyModel
import com.companion.cc.domain.model.lightModel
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

    fun requiredBudget(bytes: Long, contextSize: Int) = bytes + overhead(contextSize)

    fun initialContext(bytes: Long): Int {
        val budget = budgetBytes ?: return 2048
        return localContextSizes.lastOrNull { it <= 4096 && bytes <= budget - overhead(it) } ?: localContextSizes.first()
    }

    fun suggestedModel() = when {
        budgetBytes == null -> lightModel
        dailyModel.bytes <= budgetBytes - overhead(4096) -> dailyModel
        lightModel.bytes <= budgetBytes - overhead(2048) -> lightModel
        else -> compactModel
    }

    fun recommendation(): String {
        if (!is64Bit) return "当前为 32 位进程，无法运行本地模型。请在 64 位系统上安装 64 位版。"
        val budget = budgetBytes ?: return "无法估算内存。建议先试 0.5B 的 Q4 量化对话模型。"
        val model = suggestedModel()
        val size = initialContext(model.bytes)
        if (model.bytes > budget - overhead(size)) return "可用内存偏低。请先关闭其他应用并刷新。"
        return "建议先试 ${model.name} · Q4_K_M，$size 词元。新模型按可用内存设置上下文，导入后可调整。"
    }

    companion object {
        fun read(context: Context): LocalModelMemory {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
            return LocalModelMemory(info.totalMem, info.availMem, info.threshold, info.lowMemory, Process.is64Bit())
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
