package com.companion.cc.ui.memory

internal fun memoryFilterValue(status: String): String = when (status) {
    "do_not_recall", "deleted" -> status
    else -> "active"
}
