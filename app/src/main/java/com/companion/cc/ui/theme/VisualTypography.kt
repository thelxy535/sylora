package com.companion.cc.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Scale every role once for the app preference. Compose applies system font scaling to sp. */
@Composable
fun createTypography(fontSize: String): Typography = remember(fontSize) {
    val scale = getFontScale(fontSize)
    fun role(size: Int, leading: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = weight,
        fontSize = (size * scale).sp,
        lineHeight = (leading * scale).sp,
        letterSpacing = 0.sp
    )

    Typography(
        displayLarge = role(36, 46, FontWeight.Bold),
        displayMedium = role(32, 42, FontWeight.Bold),
        displaySmall = role(28, 38, FontWeight.Bold),
        headlineLarge = role(24, 34, FontWeight.SemiBold),
        headlineMedium = role(22, 32, FontWeight.SemiBold),
        headlineSmall = role(20, 28, FontWeight.SemiBold),
        titleLarge = role(20, 28, FontWeight.SemiBold),
        titleMedium = role(17, 24, FontWeight.SemiBold),
        titleSmall = role(15, 22, FontWeight.SemiBold),
        bodyLarge = role(16, 26),
        bodyMedium = role(14, 22),
        bodySmall = role(13, 20),
        labelLarge = role(14, 20, FontWeight.Medium),
        labelMedium = role(13, 18, FontWeight.Medium),
        labelSmall = role(12, 18, FontWeight.Medium)
    )
}
