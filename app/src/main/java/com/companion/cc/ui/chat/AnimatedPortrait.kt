package com.companion.cc.ui.chat

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.data.theme.AvatarSession
import com.companion.cc.data.theme.PortraitImportException
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.domain.audio.PortraitSpeech
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.inference.localInferenceWorkload
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlin.math.sin

private fun gaze(slot: PortraitSlot, now: Long): Offset = when (slot) {
    PortraitSlot.HAPPY -> Offset(0.08f, 0.22f)
    PortraitSlot.SAD -> Offset(-0.23f, -0.34f)
    PortraitSlot.ANXIOUS -> Offset(sin(now / 510.0).toFloat() * 0.32f, -0.12f)
    PortraitSlot.TIRED -> Offset(0.10f, -0.32f)
    PortraitSlot.REPLYING -> Offset(0.22f, 0.18f)
    PortraitSlot.NEUTRAL -> Offset(sin(now / 2300.0).toFloat() * 0.12f, 0f)
}

/** Back buffers stay off the UI thread. A stopped screen holds neither a render loop nor a native model. */
@Composable
internal fun AnimatedPortrait(file: File, owner: PortraitOwner, expression: PortraitSlot, openSettings: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(expression)
    val motion by rememberUpdatedState(auroraMotionEnabled())
    var tap by remember { mutableIntStateOf(0) }
    var focus by remember { mutableStateOf(Offset.Zero) }
    fun touch(point: Offset) {
        focus = point
        tap++
    }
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
                                val reacting = moving && started < gazeUntil
                                val targetGaze = when {
                                    reacting -> focus
                                    moving -> gaze(slot, started)
                                    else -> Offset.Zero
                                }
                                val face = if (reacting && targetGaze.y > 0.28f) PortraitSlot.HAPPY else slot
                                val mouth = if (moving) PortraitSpeech.current?.level(owner.userId, owner.characterId, started) ?: 0f else 0f
                                session.draw(target, dt, face, x = targetGaze.x, y = targetGaze.y, tap = touched, mouth = mouth)
                                previous = started
                                ensureActive()
                                withContext(Dispatchers.Main.immediate) {
                                    spare = display
                                    display = target
                                    error = null
                                }
                                if (moving) {
                                    val period = when {
                                        localInferenceWorkload.sessions.value > 0 -> 160L
                                        slot == PortraitSlot.REPLYING -> 100L
                                        else -> 66L
                                    }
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
                Modifier.fillMaxSize().semantics {
                    onClick("触碰角色") { touch(Offset.Zero); true }
                    onLongClick("管理角色形象") { openSettings(); true }
                }.pointerInput(openSettings) {
                    detectTapGestures(onLongPress = { openSettings() }) { point ->
                        touch(Offset(2f * point.x / this.size.width.coerceAtLeast(1) - 1f,
                            1f - 2f * point.y / this.size.height.coerceAtLeast(1)))
                    }
                }, contentScale = ContentScale.Fit)
        }
    }
}
