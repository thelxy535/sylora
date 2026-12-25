package com.companion.cc.ui.settings

import com.companion.cc.data.local.LocalModelMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelMemoryTest {
    private val mib = 1024L * 1024

    @Test fun systemThresholdAndTotalRamBothLimitTheRecommendation() {
        val roomy = LocalModelMemory(8192 * mib, 7000 * mib, 512 * mib, false, true)
        val constrained = LocalModelMemory(8192 * mib, 2560 * mib, 1536 * mib, false, true)
        assertEquals(4096 * mib, roomy.budgetBytes)
        assertEquals(4096, roomy.initialContext(2_497_281_120L))
        assertEquals(2048, constrained.initialContext(491_400_032L))
        assertEquals(1024, constrained.initialContext(1_117_320_736L))
        assertEquals(1024 * mib, constrained.budgetBytes)
        assertTrue(constrained.recommendation().contains("2048"))
        assertTrue(constrained.recommendation().contains("Q4"))
    }

    @Test fun smallerContextOnlySuggestedWhenItWouldFit() {
        val phone = LocalModelMemory(4096 * mib, 2048 * mib, 384 * mib, false, true)
        val exact = requireNotNull(phone.fileBudget(2048))
        assertNull(phone.warning(exact, 2048))
        assertTrue(requireNotNull(phone.warning(exact, 4096)).contains("2048"))
        assertTrue(requireNotNull(phone.warning(Long.MAX_VALUE, 8192)).contains("更小"))
    }

    @Test fun lowMemoryAndSystemReserveNeverProduceNegativeBudgets() {
        val low = LocalModelMemory(4096 * mib, 2048 * mib, 512 * mib, true, true)
        val exhausted = LocalModelMemory(4096 * mib, 256 * mib, 512 * mib, false, true)
        for (phone in listOf(low, exhausted)) {
            assertEquals(0L, phone.budgetBytes)
            assertEquals(0L, phone.fileBudget(1024))
            assertTrue(phone.recommendation().contains("关闭其他应用"))
            assertTrue(requireNotNull(phone.warning(1, 1024)).contains("加载失败"))
        }
    }

    @Test fun unsupportedProcessAndMissingMemoryDataDoNotClaimAUsableBudget() {
        val unsupported = LocalModelMemory(8192 * mib, 6000 * mib, 512 * mib, false, false)
        assertNull(unsupported.budgetBytes)
        assertTrue(unsupported.recommendation().contains("32 位"))
        assertFalse(unsupported.recommendation().contains("Q4"))
        val unknown = LocalModelMemory(0, 0, 0, false, true)
        assertNull(unknown.fileBudget(4096))
        assertTrue(unknown.recommendation().contains("无法估算"))
    }
}
