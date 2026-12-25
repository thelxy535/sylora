package com.companion.cc.data.privacy

/** Lock methods available without androidx.biometric (absent from the offline cache). */
enum class AppLockMethod { BIOMETRIC_OR_DEVICE, DEVICE_CREDENTIAL }

object AppLockPolicy {
    /**
     * An app lock without any OS-verified identity would be a bypass, so it can
     * only be enabled when the device has a secure lockscreen.
     */
    fun canEnable(deviceSecure: Boolean): Boolean = deviceSecure

    fun shouldRelockOnStop(lockEnabled: Boolean, isChangingConfigurations: Boolean): Boolean =
        lockEnabled && !isChangingConfigurations

    /** Falls back to the OS device-credential prompt when fingerprint is unavailable. */
    fun usableMethod(
        requested: AppLockMethod,
        deviceSecure: Boolean,
        biometricAvailable: Boolean
    ): AppLockMethod? {
        if (!deviceSecure) return null
        return if (requested == AppLockMethod.BIOMETRIC_OR_DEVICE && biometricAvailable) {
            AppLockMethod.BIOMETRIC_OR_DEVICE
        } else {
            AppLockMethod.DEVICE_CREDENTIAL
        }
    }
}