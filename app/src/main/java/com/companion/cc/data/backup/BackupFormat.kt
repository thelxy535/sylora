package com.companion.cc.data.backup

import kotlinx.serialization.Serializable

/**
 * On-disk envelope. Header fields are authenticated (AAD) for encrypted
 * backups; plaintext backups authenticate content with a SHA-256 digest.
 * No API keys or user secrets are ever added to these fields.
 */
@Serializable
data class BackupEnvelope(
    val format: String = BackupFormat.FORMAT,
    val schemaVersion: Int = BackupFormat.SCHEMA_VERSION,
    val createdAt: Long = 0L,
    val ownerId: String = "",
    val appVersion: String = "",
    val protection: String = BackupFormat.PROTECTION_NONE,
    val kdf: String? = null,
    val iterations: Int? = null,
    val salt: String? = null,
    val cipher: String? = null,
    val iv: String? = null,
    val ciphertext: String? = null,
    val payload: String? = null,
    val payloadSha256: String = ""
)

/**
 * Authenticated payload. Owner identity lives inside the encrypted payload so
 * an archive cannot be relabeled for another account.
 */
@Serializable
data class BackupPayload(
    val format: String = BackupFormat.PAYLOAD_FORMAT,
    val schemaVersion: Int = BackupFormat.SCHEMA_VERSION,
    val ownerId: String,
    val createdAt: Long = 0L,
    val appVersion: String = "",
    val exportData: kotlinx.serialization.json.JsonElement
)

data class OpenedBackup(
    val ownerId: String,
    val createdAt: Long,
    val appVersion: String,
    val protection: String,
    val exportData: kotlinx.serialization.json.JsonElement
)

data class BackupInfo(
    val protection: String,
    val requiresPassword: Boolean,
    val createdAt: Long,
    val ownerId: String?,
    val schemaVersion: Int
)

object BackupFormat {
    const val FORMAT = "sylora.backup"
    const val PAYLOAD_FORMAT = "sylora.backup.payload"
    const val SCHEMA_VERSION = 1
    val SUPPORTED_SCHEMA_VERSIONS = setOf(SCHEMA_VERSION)

    const val PROTECTION_NONE = "none"
    const val PROTECTION_PASSWORD = "password"
    const val PROTECTION_DEVICE = "device"

    const val KDF_PBKDF2 = "PBKDF2WithHmacSHA256"
    const val CIPHER_AES_GCM = "AES-256-GCM"

    const val MIN_PASSWORD_LENGTH = 8
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 600_000

    const val IV_BYTES = 12
    const val SALT_BYTES = 16
    const val TAG_BITS = 128

    /** Serialized archive size cap, keeps verification memory bounded. */
    const val MAX_ARCHIVE_BYTES = 48 * 1024 * 1024
    const val MAX_PAYLOAD_BYTES = 64 * 1024 * 1024
}