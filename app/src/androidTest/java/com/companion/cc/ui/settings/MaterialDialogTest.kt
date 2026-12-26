package com.companion.cc.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.companion.cc.ui.designsystem.MaterialStyle
import com.companion.cc.ui.theme.createTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class MaterialDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun previewIsReversibleAndDoesNotCommitHiddenGlassControls() {
        var open by mutableStateOf(true)
        var saved: Pair<MaterialStyle, Float?>? = null
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize())
                if (open) MaterialDialog(MaterialStyle.GLASS, .66f, { open = false }) { style, opacity ->
                    saved = style to opacity
                    open = false
                }
            }
        }
        compose.onNodeWithText("液态").performScrollTo().performClick()
        compose.onNodeWithText("流动的光带与水波").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertNull(saved); open = true }
        compose.onNodeWithText("玻璃").assertIsSelected()
        compose.onNodeWithContentDescription("玻璃浓度").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.42f) }
        compose.onNodeWithText("织物").performScrollTo().performClick()
        compose.onNodeWithContentDescription("玻璃浓度").assertDoesNotExist()
        compose.onNodeWithText("应用").performClick()
        compose.runOnIdle { assertEquals(MaterialStyle.FABRIC to null, saved) }
    }

    @Test fun largeTextKeepsLiquidDensityAndApplyReachable() {
        var saved: Pair<MaterialStyle, Float?>? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                MaterialTheme(typography = createTypography("xlarge")) {
                    Box(Modifier.fillMaxSize())
                    MaterialDialog(MaterialStyle.MATTE, .66f, { error("Unexpected dismissal") }) { style, opacity ->
                        saved = style to opacity
                    }
                }
            }
        }
        compose.onNodeWithText("液态").performScrollTo().performClick()
        compose.onNodeWithContentDescription("玻璃浓度").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.88f) }
        compose.onNodeWithText("玻璃浓度  88%").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("应用").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(MaterialStyle.LIQUID to .88f, saved) }
    }
}
