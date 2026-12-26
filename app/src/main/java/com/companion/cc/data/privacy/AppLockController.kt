package com.companion.cc.data.privacy

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.fingerprint.FingerprintManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Optional app lock using OS-verified identity only: fingerprint through the
 * platform FingerprintManager, or the system device-credential prompt. No
 * credential is ever captured or stored by the app, and there is no fallback
 * that unlocks without authentication.
 */
@Singleton
@Suppress("DEPRECATION")
class AppLockController @Inject constructor(
    @ApplicationContext context: Context,
    private val preferences: PrivacyPreferences
) {
    private val appContext = context.applicationContext
    private var cancellationSignal: CancellationSignal? = null

    fun isDeviceSecure(): Boolean = keyguard()?.isDeviceSecure == true

    fun canEnable(): Boolean = AppLockPolicy.canEnable(isDeviceSecure())

    fun hasFingerprint(): Boolean {
        val manager = fingerprintManager() ?: return false
        return runCatching {
            manager.isHardwareDetected && manager.hasEnrolledFingerprints()
        }.getOrDefault(false)
    }

    fun usableMethod(): AppLockMethod? = AppLockPolicy.usableMethod(
        requested = preferences.appLockMethod.value,
        deviceSecure = isDeviceSecure(),
        biometricAvailable = hasFingerprint()
    )

    fun deviceCredentialIntent(): Intent? {
        if (!isDeviceSecure()) return null
        return keyguard()?.createConfirmDeviceCredentialIntent(
            "解锁弦曜",
            "验证系统身份后才能查看数据"
        )
    }

    fun cancel() {
        cancellationSignal?.cancel()
        cancellationSignal = null
    }

    fun authenticate(onResult: (AppLockAuthResult) -> Unit) {
        if (!isDeviceSecure()) {
            onResult(AppLockAuthResult.Failed("请先在系统设置中设置锁屏密码或生物识别"))
            return
        }
        val method = usableMethod()
        val manager = if (method == AppLockMethod.BIOMETRIC_OR_DEVICE) fingerprintManager() else null
        if (manager != null) {
            val signal = CancellationSignal()
            cancellationSignal = signal
            val handler = Handler(Looper.getMainLooper())
            val callback = object : FingerprintManager.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult?) {
                    if (cancellationSignal !== signal || signal.isCanceled) return
                    cancellationSignal = null
                    onResult(AppLockAuthResult.Authenticated)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (cancellationSignal !== signal || signal.isCanceled) return
                    cancellationSignal = null
                    if (errorCode == FingerprintManager.FINGERPRINT_ERROR_CANCELED ||
                        errorCode == FingerprintManager.FINGERPRINT_ERROR_USER_CANCELED
                    ) {
                        onResult(AppLockAuthResult.Failed("已取消解锁"))
                    } else {
                        requestDeviceCredential(onResult)
                    }
                }
            }
            try {
                manager.authenticate(null, signal, 0, callback, handler)
                return
            } catch (_: SecurityException) {
                cancel()
            }
        }
        requestDeviceCredential(onResult)
    }

    fun requestDeviceCredential(onResult: (AppLockAuthResult) -> Unit) {
        cancel()
        val intent = deviceCredentialIntent()
        if (intent != null) {
            onResult(AppLockAuthResult.FallbackToDeviceCredential(intent))
        } else {
            onResult(AppLockAuthResult.Failed("身份验证不可用，已保持锁定"))
        }
    }

    private fun keyguard(): KeyguardManager? =
        appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

    private fun fingerprintManager(): FingerprintManager? = try {
        appContext.getSystemService(Context.FINGERPRINT_SERVICE) as? FingerprintManager
    } catch (error: Throwable) {
        null
    }
}

sealed interface AppLockAuthResult {
    data object Authenticated : AppLockAuthResult
    data class FallbackToDeviceCredential(val intent: Intent) : AppLockAuthResult
    data class Failed(val message: String) : AppLockAuthResult
}