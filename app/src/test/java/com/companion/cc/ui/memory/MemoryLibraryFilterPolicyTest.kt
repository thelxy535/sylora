package com.companion.cc.ui.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryLibraryFilterPolicyTest {
    @Test
    fun selectedFilterUsesStorageStatusValue() {
        assertEquals("do_not_recall", memoryFilterValue("do_not_recall"))
        assertEquals("deleted", memoryFilterValue("deleted"))
        assertEquals("active", memoryFilterValue("unknown"))
    }
}
