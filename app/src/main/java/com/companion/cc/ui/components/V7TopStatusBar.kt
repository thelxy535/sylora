package com.companion.cc.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.ui.platform.LocalDensity
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.designsystem.staggerRise
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.theme.LocalVisualTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ThemeModeV7(val label: String, val icon: ImageVector) {
    SYSTEM("跟随系统", Icons.Default.SettingsBrightness),
    DARK("星夜", Icons.Default.DarkMode),
    LIGHT("月白", Icons.Default.LightMode),
    GLACIER("冰川", Icons.Default.AcUnit),
    DAWN("曙光", Icons.Default.WbTwilight);

    fun next(): ThemeModeV7 = entries[(ordinal + 1) % entries.size]
}

@Composable
fun V7TopStatusBar(
    themeMode: ThemeModeV7,
    onThemeModeChange: (ThemeModeV7) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalVisualTheme.current.tokens
    val context = LocalContext.current

    var batteryPct by remember { mutableIntStateOf(-1) }
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                if (level >= 0) batteryPct = level * 100 / scale
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING
            }
        }
        context.registerReceiver(receiver, filter)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    var timeText by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                timeText = format.format(Date(now))
                handler.postDelayed(this, 60_000L - now % 60_000L)
            }
        }
        ticker.run()
        onDispose { handler.removeCallbacks(ticker) }
    }

    val inkColor = tokens.contentPrimary
    val statusCap = with(LocalDensity.current) { 20.dp.toSp() }
    val timeSize = MaterialTheme.typography.labelLarge.fontSize
    val batterySize = MaterialTheme.typography.labelSmall.fontSize

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(timeText, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            fontSize = if (timeSize > statusCap) statusCap else timeSize,
            fontWeight = FontWeight.SemiBold, color = inkColor)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (batteryPct >= 0) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(
                            when {
                                charging -> tokens.status.success
                                batteryPct <= 20 -> MaterialTheme.colorScheme.error
                                else -> inkColor.copy(alpha = 0.55f)
                            },
                            CircleShape
                        )
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    "$batteryPct%",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, fontSize = if (batterySize > statusCap) statusCap else batterySize,
                    fontWeight = FontWeight.SemiBold,
                    color = inkColor
                )
            }
            Box(Modifier.size(48.dp).pressableV5({ onThemeModeChange(themeMode.next()) },
                isNight = tokens.backdrop.isDark, outlineShape = CircleShape), contentAlignment = Alignment.Center) {
                androidx.compose.runtime.key(themeMode) {
                    Icon(themeMode.icon, themeMode.label, Modifier.size(32.dp)
                        .staggerRise(played = true, index = 0, durationMillis = AuroraDuration.Select)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(6.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}
