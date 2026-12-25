package com.companion.cc.ui.theme

import androidx.compose.foundation.clickable
import com.companion.cc.ui.designsystem.pressableV5
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.semantics.Role

/** Adds standard click semantics and one safe haptic at confirmed activation. */
fun Modifier.tactileClickable(
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit
): Modifier = composed {
    if (enabled) pressableV5(onClick, isNight = LocalVisualTheme.current.tokens.backdrop.isDark, role = role)
    else clickable(enabled = false, role = role, onClick = onClick)
}
