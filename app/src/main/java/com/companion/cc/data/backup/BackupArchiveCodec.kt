package com.companion.cc.data.backup

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Creates and opens backup archives. Pure JVM (no Android types) so wrong
 * passphrase / corruption / schema handling is unit testable.
 *
 * Envelope layout:
 *  - plaintext: payload JSON + SHA-256 digest, owner id in the header;
 *  - passphrase: PBKDF2-HMAC-SHA256 -> AES-256-GCM, header authenticated as AAD;
 *  - device: non-exportable Android Keystore AES-GCM key, header authenticated.
 *
 * The owner id inside the encrypted payload is authoritative: a copied archive
 * cannot be relabeled for another account.
 */
class BackupArchiveCodec(private val deviceCipher: DeviceBackupCipher) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun seal(
        exportJson: String,
        ownerId: String,
        password: CharArray?,
        useDeviceKey: Boolean,
        createdAt: Long = System.currentTimeMillis(),
        appVersion: String = ""
    ): String {
        val normalizedOwner = ownerId.trim()
        if (normalizedOwner.isEmpty()) {
            throw BackupStorageException("备份缺少账户标识")
        }
        if (createdAt <= 0L) {
            throw BackupStorageException("备份时间戳无效")
        }
        val exportElement = try {
            json.parseToJsonElement(exportJson)
        } catch (error: Exception) {
            throw BackupStorageException("导出数据不是有效 JSON", error)
        }
        val payload = BackupPayload(
            ownerId = normalizedOwner,
            createdAt = createdAt,
            appVersion = appVersion,
            exportData = exportElement
        )
        val payloadBytes = json.encodeToString(BackupPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        if (payloadBytes.size > BackupFormat.MAX_PAYLOAD_BYTES) {
            throw BackupStorageException("数据量过大，无法写入单个备份")
        }
        val payloadDigest = sha256Hex(payloadBytes)

        val envelope = when {
            password != null && password.isNotEmpty() -> {
                if (password.size < BackupFormat.MIN_PASSWORD_LENGTH) {
                    throw BackupException("备份口令至少需要 ${BackupFormat.MIN_PASSWORD_LENGTH} 位")
                }
                val salt = randomBytes(BackupFormat.SALT_BYTES)
                val iv = randomBytes(BackupFormat.IV_BYTES)
                var key: ByteArray? = null
                try {
                    val header = BackupEnvelope(
                        createdAt = createdAt,
                        ownerId = "",
                        appVersion = appVersion,
                        protection = BackupFormat.PROTECTION_PASSWORD,
                        kdf = BackupFormat.KDF_PBKDF2,
                        iterations = BackupFormat.DEFAULT_ITERATIONS,
                        salt = encode(salt),
                        cipher = BackupFormat.CIPHER_AES_GCM,
                        payloadSha256 = payloadDigest
                    )
                    key = BackupCrypto.deriveKey(password, salt, BackupFormat.DEFAULT_ITERATIONS)
                    val ciphertext = BackupCrypto.encrypt(
                        key = key,
                        iv = iv,
                        plaintext = payloadBytes,
                        aad = aad(header)
                    )
                    header.copy(iv = encode(iv), ciphertext = encode(ciphertext))
                } finally {
                    key?.fill(0)
                }
            }
            useDeviceKey -> {
                if (!deviceCipher.isAvailable()) {
                    throw BackupStorageException("本机安全密钥不可用，无法创建加密备份")
                }
                val header = BackupEnvelope(
                    createdAt = createdAt,
                    ownerId = "",
                    appVersion = appVersion,
                    protection = BackupFormat.PROTECTION_DEVICE,
                    cipher = BackupFormat.CIPHER_AES_GCM,
                    payloadSha256 = payloadDigest
                )
                val sealed = try {
                    deviceCipher.encrypt(payloadBytes, aad(header))
                } catch (error: Exception) {
                    throw BackupStorageException("本机安全密钥加密备份失败", error)
                }
                header.copy(ciphertext = encode(sealed))
            }
            else -> BackupEnvelope(
                createdAt = createdAt,
                ownerId = normalizedOwner,
                appVersion = appVersion,
                protection = BackupFormat.PROTECTION_NONE,
                payload = payloadBytes.toString(Charsets.UTF_8),
                payloadSha256 = payloadDigest
            )
        }
        return json.encodeToString(BackupEnvelope.serializer(), envelope)
    }

    fun open(archive: String, password: CharArray? = null): OpenedBackup {
        val envelope = parseEnvelope(archive)
        val payloadBytes = when (envelope.protection) {
            BackupFormat.PROTECTION_NONE -> {
                val payload = envelope.payload ?: throw CorruptBackupException()
                payload.toByteArray(Charsets.UTF_8)
            }
            BackupFormat.PROTECTION_PASSWORD -> {
                if (password == null || password.isEmpty()) throw BackupPasswordRequiredException()
                if (envelope.kdf != BackupFormat.KDF_PBKDF2) {
                    throw UnsupportedBackupException("不支持的备份密钥派生算法")
                }
                val iterations = envelope.iterations ?: throw CorruptBackupException("备份缺少密钥派生参数")
                if (iterations < BackupFormat.MIN_ITERATIONS || iterations > BackupFormat.MAX_ITERATIONS) {
                    throw CorruptBackupException("备份的密钥派生参数超出允许范围")
                }
                val salt = decode(envelope.salt)
                val iv = decode(envelope.iv)
                if (salt.size !in 8..64 || iv.size != BackupFormat.IV_BYTES) {
                    throw CorruptBackupException("备份的加密参数无效")
                }
                val ciphertext = decode(envelope.ciphertext)
                var key: ByteArray? = null
                try {
                    key = BackupCrypto.deriveKey(password, salt, iterations)
                    BackupCrypto.decrypt(key, iv, ciphertext, aad(envelope))
                } catch (error: AEADBadTagException) {
                    throw BackupWrongPasswordException(error)
                } catch (error: GeneralSecurityException) {
                    throw CorruptBackupException("备份解密失败或文件已损坏", error)
                } catch (error: IllegalArgumentException) {
                    throw CorruptBackupException("备份的加密参数无效", error)
                } finally {
                    key?.fill(0)
                }
            }
            BackupFormat.PROTECTION_DEVICE -> {
                val sealed = decode(envelope.ciphertext)
                try {
                    deviceCipher.decrypt(sealed, aad(envelope))
                } catch (error: BackupPasswordRequiredException) {
                    throw error
                } catch (error: Exception) {
                    throw CorruptBackupException("此备份需要本机设备密钥，或备份已损坏", error)
                }
            }
            else -> throw UnsupportedBackupException("不支持的备份保护方式：${envelope.protection}")
        }

        if (payloadBytes.size > BackupFormat.MAX_PAYLOAD_BYTES) {
            throw CorruptBackupException("备份内容超出允许大小")
        }
        verifyDigest(envelope.payloadSha256, payloadBytes)
        val payload = try {
            json.decodeFromString(BackupPayload.serializer(), payloadBytes.toString(Charsets.UTF_8))
        } catch (error: SerializationException) {
            throw CorruptBackupException("备份内容无法解析", error)
        } catch (error: IllegalArgumentException) {
            throw CorruptBackupException("备份内容无法解析", error)
        }
        if (payload.format != BackupFormat.PAYLOAD_FORMAT) {
            throw CorruptBackupException("备份内容格式不受支持")
        }
        if (payload.schemaVersion !in BackupFormat.SUPPORTED_SCHEMA_VERSIONS) {
            throw UnsupportedBackupException("备份内容版本不受支持：${payload.schemaVersion}")
        }
        if (payload.ownerId.isBlank()) {
            throw CorruptBackupException("备份缺少账户标识")
        }
        return OpenedBackup(
            ownerId = payload.ownerId,
            createdAt = payload.createdAt,
            appVersion = payload.appVersion,
            protection = envelope.protection,
            exportData = payload.exportData
        )
    }

    fun inspect(archive: String): BackupInfo {
        val envelope = parseEnvelope(archive)
        return BackupInfo(
            protection = envelope.protection,
            requiresPassword = envelope.protection == BackupFormat.PROTECTION_PASSWORD,
            createdAt = envelope.createdAt,
            ownerId = envelope.ownerId.takeIf { it.isNotBlank() },
            schemaVersion = envelope.schemaVersion
        )
    }

    fun isEnvelope(archive: String): Boolean = runCatching { parseEnvelope(archive) }.isSuccess

    fun canUseDeviceKey(): Boolean = deviceCipher.isAvailable()

    private fun parseEnvelope(archive: String): BackupEnvelope {
        if (archive.length > BackupFormat.MAX_ARCHIVE_BYTES) {
            throw CorruptBackupException("备份文件过大")
        }
        val envelope = try {
            json.decodeFromString(BackupEnvelope.serializer(), archive)
        } catch (error: SerializationException) {
            throw CorruptBackupException(cause = error)
        } catch (error: IllegalArgumentException) {
            throw CorruptBackupException(cause = error)
        }
        if (envelope.format != BackupFormat.FORMAT) {
            throw CorruptBackupException("不是弦曜备份文件")
        }
        if (envelope.schemaVersion !in BackupFormat.SUPPORTED_SCHEMA_VERSIONS) {
            throw UnsupportedBackupException("备份信封版本不受支持：${envelope.schemaVersion}")
        }
        if (envelope.createdAt <= 0L) {
            throw CorruptBackupException("备份时间戳无效")
        }
        if (envelope.payloadSha256.length != 64) {
            throw CorruptBackupException("备份缺少内容摘要")
        }
        if (envelope.protection == BackupFormat.PROTECTION_NONE) {
            if (envelope.payload == null) throw CorruptBackupException("备份内容缺失")
        } else {
            if (envelope.ciphertext.isNullOrEmpty()) throw CorruptBackupException("备份密文缺失")
        }
        return envelope
    }

    private fun verifyDigest(expectedHex: String, payload: ByteArray) {
        val actual = sha256Hex(payload)
        if (!MessageDigest.isEqual(expectedHex.lowercase().toByteArray(), actual.toByteArray())) {
            throw CorruptBackupException("备份内容校验失败")
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            digest.forEach { append("%02x".format(it.toInt() and 0xFF)) }
        }
    }

    private fun aad(envelope: BackupEnvelope): ByteArray = buildString {
        append(envelope.format).append('\u0000')
        append(envelope.schemaVersion).append('\u0000')
        append(envelope.createdAt).append('\u0000')
        append(envelope.ownerId).append('\u0000')
        append(envelope.appVersion).append('\u0000')
        append(envelope.protection).append('\u0000')
        append(envelope.kdf.orEmpty()).append('\u0000')
        append(envelope.iterations ?: -1).append('\u0000')
        append(envelope.salt.orEmpty()).append('\u0000')
        append(envelope.cipher.orEmpty()).append('\u0000')
        append(envelope.payloadSha256)
    }.toByteArray(Charsets.UTF_8)

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decode(value: String?): ByteArray {
        if (value.isNullOrEmpty()) throw CorruptBackupException("备份缺少加密参数")
        return try {
            Base64.getDecoder().decode(value)
        } catch (error: IllegalArgumentException) {
            throw CorruptBackupException("备份的加密参数不是有效编码", error)
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }
}