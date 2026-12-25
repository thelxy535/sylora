package com.companion.cc.ui.chat

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.data.theme.AvatarSession
import com.companion.cc.data.theme.PortraitImportException
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

/** Back buffers stay off the UI thread. A stopped screen holds neither a render loop nor a native model. */
@Composable
internal fun AnimatedPortrait(file: File, expression: PortraitSlot, openSettings: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(expression)
    val motion by rememberUpdatedState(auroraMotionEnabled())
    var tap by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Keep software rendering bounded even on high-density tablets. Resizing doesn't reload the ZIP.
        val scale = minOf(1f, 512f / maxOf(constraints.maxWidth, constraints.maxHeight).coerceAtLeast(1))
        val width = (constraints.maxWidth * scale).toInt().coerceAtLeast(1)
        val height = (constraints.maxHeight * scale).toInt().coerceAtLeast(1)
        val size by rememberUpdatedState(width to height)
        var display by remember { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(lifecycle, file) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    withContext(Dispatchers.Default) {
                        AvatarSession.open(file).use { session ->
                            var spare: Bitmap? = null
                            var previous = SystemClock.elapsedRealtime()
                            var seen = tap
                            var gazeUntil = 0L
                            while (isActive) {
                                val started = SystemClock.elapsedRealtime()
                                val slot = current
                                val event = tap
                                val touched = seen != event
                                seen = event
                                if (touched) gazeUntil = started + 900
                                val (w, h) = size
                                val target = spare?.takeIf { it.width == w && it.height == h }
                                    ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                val moving = motion && ValueAnimator.areAnimatorsEnabled()
                                val dt = if (moving) (started - previous).coerceIn(1, 120) / 1000.0 else 0.5
                                session.draw(target, dt, slot, y = if (started < gazeUntil) 0.4f else 0f, tap = touched)
                                previous = started
                                ensureActive()
                                withContext(Dispatchers.Main.immediate) {
                                    spare = display
                                    display = target
                                    error = null
                                }
                                if (moving) {
                                    val period = if (slot == PortraitSlot.REPLYING) 100L else 66L
                                    delay((period - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(16))
                                } else {
                                    snapshotFlow {
                                        current != slot || tap != event || size.first != w || size.second != h ||
                                            (motion && ValueAnimator.areAnimatorsEnabled())
                                    }.first { it }
                                }
                            }
                        }
                    }
                } catch (failure: PortraitImportException) {
                    error = failure.message
                } finally {
                    display = null
                }
            }
        }
        val frame = display
        val problem = error
        when {
            problem != null -> Text(problem, Modifier.clickable(onClick = openSettings), color = MaterialTheme.colorScheme.error)
            frame == null -> Text("正在载入形象…", style = MaterialTheme.typography.bodySmall)
            else -> Image(frame.asImageBitmap(), "Live2D 动态形象",
                Modifier.fillMaxSize().clickable(onClickLabel = "触碰角色") { tap++ }, contentScale = ContentScale.Fit)
        }
    }
}
