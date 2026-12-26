package com.companion.cc

import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.privacy.AppLockController
import com.companion.cc.data.privacy.PrivacyPreferences
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.ui.CCApp
import com.companion.cc.ui.privacy.PrivacyLockGate
import com.companion.cc.ui.theme.AppVisualTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Canvas

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsManager: SettingsManager

    @Inject
    lateinit var visualCustomizationManager: VisualCustomizationManager

    @Inject
    lateinit var appLockController: AppLockController

    @Inject
    lateinit var privacyPreferences: PrivacyPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        // Splash Screen
        installSplashScreen()

        super.onCreate(savedInstanceState)

        // Keep the recent-apps card in sync with the launcher and system splash icon.
        setTaskDescription(
            ActivityManager.TaskDescription(
                getString(R.string.app_name_nexus),
                launcherTaskBitmap(),
                android.graphics.Color.rgb(16, 19, 28)
            )
        )

        // V7 沉浸式：必须在 super.onCreate 之后设置（窗口初始化完成后才生效）
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        // 状态栏区域由应用自带 V7 状态栏接管；保留透明导航栏，避免
        // MIUI 在强制隐藏导航栏时额外合成一条不连续的深色保护区。
        insetsController.hide(WindowInsetsCompat.Type.statusBars())
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        setContent {
            val themeMode by settingsManager.themeModeFlow.collectAsState(initial = "dark")
            val fontSize by settingsManager.fontSizeFlow.collectAsState(initial = "medium")
            val material by settingsManager.materialStyleFlow.collectAsState(initial = "GLASS")
            val simple by settingsManager.simpleMaterialFlow.collectAsState(initial = false)
            val tactileIntensity by settingsManager.tactileIntensityFlow.collectAsState(
                initial = com.companion.cc.ui.theme.TactileIntensityPreference.SYSTEM
            )
            val visualCustomization by visualCustomizationManager.customizationFlow.collectAsState(
                initial = VisualCustomization.default()
            )
            val systemInDarkTheme = isSystemInDarkTheme()

            val darkTheme = when (themeMode) {
                "dark", "glacier" -> true
                "light", "dawn" -> false
                else -> systemInDarkTheme  // "system" 或其他值跟随系统
            }

            AppVisualTheme(
                darkTheme = darkTheme,
                fontSize = fontSize,
                customization = visualCustomization.copy(fluxTheme = themeMode),
                tactileIntensity = tactileIntensity
            ) {
                PrivacyLockGate(
                    controller = appLockController,
                    preferences = privacyPreferences
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.companion.cc.ui.theme.LocalSimpleMaterial provides simple,
                        com.companion.cc.ui.theme.LocalSurfaceMaterial provides
                            (com.companion.cc.ui.designsystem.MaterialStyle.entries.firstOrNull { it.name == material }
                                ?: com.companion.cc.ui.designsystem.MaterialStyle.GLASS)
                    ) {
                        CCApp(
                            themeMode = themeMode,
                            openMemoryInboxCompanionId = intent?.getStringExtra("memory_inbox_companion_id"),
                            openCompanionId = intent?.getStringExtra("open_companion_id"),
                            onThemeModeChange = { mode ->
                                lifecycleScope.launch(Dispatchers.IO) { settingsManager.saveThemeMode(mode) }
                            }
                        )
                    }
                }
            }
        }
    }

    /** Draw the same adaptive launcher resource used by the desktop into the recent-task bitmap. */
    private fun launcherTaskBitmap(): Bitmap {
        val size = 192
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val drawable = resources.getDrawable(R.mipmap.ic_launcher_sylora_blue, theme)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }
}
