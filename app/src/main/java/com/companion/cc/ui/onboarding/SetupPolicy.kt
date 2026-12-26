package com.companion.cc.ui.onboarding

import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.domain.model.CatalogModel

internal enum class SetupAction { DOWNLOAD, IMPORT, CLOUD }

// No previous marker exists on upgrades from versions predating the guide.
internal fun shouldOfferGuide(
    completed: Boolean,
    firstInstallTime: Long,
    lastUpdateTime: Long,
    hasDeepLink: Boolean
): Boolean = !completed && !hasDeepLink && firstInstallTime > 0 && firstInstallTime == lastUpdateTime

internal data class DeviceAdvice(val memory: LocalModelMemory, val freeStorage: Long) {
    private val candidate = memory.suggestedModel()
    private val contextSize = memory.initialContext(candidate.bytes)
    val obstacle: String? = when {
        !memory.is64Bit -> "当前是 32 位应用，无法运行本地模型。请在 64 位系统上安装 64 位版。"
        memory.budgetBytes == null -> "未能读取内存，暂不推荐模型。"
        memory.warning(candidate.bytes, contextSize) != null -> "可用内存不足，请关闭其他应用后刷新。"
        // Keep headroom for writes in the model repository.
        freeStorage < candidate.bytes + 64L * 1024 * 1024 -> "剩余空间不足，请清理存储后刷新，或在模型库查看更小的模型。"
        else -> null
    }
    val recommended: CatalogModel? = candidate.takeIf { obstacle == null }
    val description: String = obstacle ?: "${candidate.use} · Q4_K_M · 建议 $contextSize 词元"
}

internal fun useSingleColumn(widthDp: Int, fontScale: Float) = widthDp < 360 || fontScale > 1.3f
