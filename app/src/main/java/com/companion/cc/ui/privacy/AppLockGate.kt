package com.companion.cc.ui.privacy

import android.app.Activity
import android.content.ActivityNotFoundException
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.privacy.AppLockAuthResult
import com.companion.cc.data.privacy.AppLockController
import com.companion.cc.data.privacy.AppLockMethod
import com.companion.cc.data.privacy.AppLockPolicy
import com.companion.cc.data.privacy.PrivacyPreferences

private const val LOCKED_CONTENT_STATE_KEY = "privacy_locked_content"

/**
 * Gates app content behind the optional OS app lock.
 *
 * While locked the content subtree is not composed: Compose Dialog/Popup
 * windows cannot appear, no input reaches app UI, and the window is marked
 * FLAG_SECURE so no snapshot can be taken. `locked` is deliberately not
 * saveable: process/activity recreation always starts locked. Saveable content
 * state (and pending ActivityResult launchers) is restored after unlocking.
 */
@Composable
fun PrivacyLockGate(
    controller: AppLockController,
    preferences: PrivacyPreferences,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val enabled by preferences.appLockEnabled.collectAsStateWithLifecycle()
    val method by preferences.appLockMethod.collectAsStateWithLifecycle()
    var locked by remember { mutableStateOf(enabled) }
    var authenticating by remember { mutableStateOf(false) }
    var externalAuthInProgress by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var wasEnabled by remember { mutableStateOf(enabled) }
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleState by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState)
    }
    val stateHolder = rememberSaveableStateHolder()

    val credentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        externalAuthInProgress = false
        authenticating = false
        if (result.resultCode == Activity.RESULT_OK) {
            locked = false
            message = null
        } else {
            locked = true
            message = "身份验证未通过，已保持锁定"
        }
    }

    // Recents may capture our last frame before ON_STOP. Protect the entire unlocked session too.
    DisposableEffect(activity, enabled) {
        val window = activity?.window
        val secure = enabled && window != null && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
        if (secure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (secure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    DisposableEffect(lifecycleOwner, enabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // A credential prompt is a separate activity: do not relock while
                // waiting for its result, or the result would trigger a second prompt.
                if (AppLockPolicy.shouldRelockOnStop(enabled, activity?.isChangingConfigurations == true) &&
                    !externalAuthInProgress
                ) {
                    controller.cancel()
                    authenticating = false
                    locked = true
                    message = null
                }
            }
            lifecycleState = lifecycleOwner.lifecycle.currentState
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.cancel()
        }
    }

    LaunchedEffect(enabled) {
        if (enabled && !wasEnabled) {
            locked = true
            message = null
        }
        if (!enabled) {
            locked = false
            message = null
            authenticating = false
            externalAuthInProgress = false
        }
        wasEnabled = enabled
    }

    LaunchedEffect(locked) {
        if (locked) {
            focusManager.clearFocus()
        }
    }

    fun handleAuthentication(result: AppLockAuthResult) {
        authenticating = false
        when (result) {
            AppLockAuthResult.Authenticated -> {
                locked = false
                message = null
            }
            is AppLockAuthResult.Failed -> message = result.message
            is AppLockAuthResult.FallbackToDeviceCredential -> {
                externalAuthInProgress = true
                try {
                    credentialLauncher.launch(result.intent)
                } catch (_: ActivityNotFoundException) {
                    externalAuthInProgress = false
                    message = "系统锁屏验证不可用，已保持锁定"
                } catch (_: SecurityException) {
                    externalAuthInProgress = false
                    message = "系统未允许锁屏验证，已保持锁定"
                }
            }
        }
    }

    fun requestUnlock() {
        if (authenticating || externalAuthInProgress) return
        authenticating = true
        message = null
        controller.authenticate(::handleAuthentication)
    }

    LaunchedEffect(locked, enabled, lifecycleState) {
        if (enabled &&
            locked &&
            lifecycleState == Lifecycle.State.RESUMED &&
            message == null &&
            !authenticating &&
            !externalAuthInProgress
        ) {
            requestUnlock()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (!enabled || !locked) {
            stateHolder.SaveableStateProvider(LOCKED_CONTENT_STATE_KEY) {
                content()
            }
        }

        if (enabled && locked) {
            BackHandler(enabled = true) { /* consume back while locked */ }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "弦曜已锁定",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = when {
                            authenticating -> "请触摸指纹传感器，或选择使用锁屏密码。"
                            method == AppLockMethod.DEVICE_CREDENTIAL -> "请使用锁屏密码解锁。"
                            else -> "请使用指纹或锁屏密码解锁。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    message?.let { text ->
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    if (authenticating) {
                        TextButton(onClick = { controller.requestDeviceCredential(::handleAuthentication) }) {
                            Text("使用锁屏密码")
                        }
                    } else {
                        Button(onClick = { requestUnlock() }, enabled = !externalAuthInProgress) {
                            Text(if (externalAuthInProgress) "验证中…" else "解锁")
                        }
                    }
                }
            }
        }
    }
}

/** Method preference label used by the settings UI. */
fun AppLockMethod.label(): String = when (this) {
    AppLockMethod.BIOMETRIC_OR_DEVICE -> "指纹或锁屏密码"
    AppLockMethod.DEVICE_CREDENTIAL -> "仅锁屏密码"
}