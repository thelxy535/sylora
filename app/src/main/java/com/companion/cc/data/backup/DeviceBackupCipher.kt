package com.companion.cc.data.backup

/**
 * Non-exportable device key cipher used for local backups that must restore
 * without a user-typed passphrase (periodic and pre-update snapshots).
 */
interface DeviceBackupCipher {
    fun isAvailable(): Boolean

    /** Returns IV + ciphertext + GCM tag. [aad] must be authenticated. */
    fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray

    fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray
}