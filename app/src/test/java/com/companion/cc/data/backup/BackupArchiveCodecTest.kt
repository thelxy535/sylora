package com.companion.cc.data.backup

import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupArchiveCodecTest {
    private val codec = BackupArchiveCodec(FakeDeviceCipher())
    private val exportJson = """
        {"version":"2.1","exportDate":"2026-12-25","userId":"user-1",
         "messages":[{"id":"m1","userId":"user-1","companionId":"xiaocan",
                      "role":"user","content":"SECRET-CHAT-TEXT","timestamp":1}],
         "settings":{"baseURL":"https://example.test","model":"model"}}
    """.trimIndent()
    private val passphrase = "correct horse battery".toCharArray()

    @Test
    fun plainArchiveRoundTripsOwnerAndPayload() {
        val archive = codec.seal(exportJson, ownerId = "user-1", password = null, useDeviceKey = false)

        val opened = codec.open(archive)

        assertEquals("user-1", opened.ownerId)
        assertEquals(BackupFormat.PROTECTION_NONE, opened.protection)
        assertEquals(Json.parseToJsonElement(exportJson), opened.exportData)
        assertTrue(codec.isEnvelope(archive))
    }

    @Test
    fun passphraseArchiveRoundTrips() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)

        val opened = codec.open(archive, passphrase)

        assertEquals("user-1", opened.ownerId)
        assertEquals(BackupFormat.PROTECTION_PASSWORD, opened.protection)
        assertEquals(Json.parseToJsonElement(exportJson), opened.exportData)
    }

    @Test
    fun encryptedArchiveDoesNotContainPlaintextOrPassphrase() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)

        assertFalse(archive.contains("SECRET-CHAT-TEXT"))
        assertFalse(archive.contains(String(passphrase)))
        assertFalse(archive.contains("\"ownerId\":\"user-1\""))
        assertEquals(BackupFormat.PROTECTION_PASSWORD, codec.inspect(archive).protection)
        assertTrue(codec.inspect(archive).requiresPassword)
    }

    @Test
    fun wrongPassphraseIsRejected() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)

        expectFailure<BackupWrongPasswordException> {
            codec.open(archive, "wrong passphrase".toCharArray())
        }
    }

    @Test
    fun missingPassphraseReportsPasswordRequired() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)

        expectFailure<BackupPasswordRequiredException> {
            codec.open(archive, null)
        }
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)
        val envelope = JsonDecode.envelope(archive)
        val ciphertext = Base64.getDecoder().decode(envelope.ciphertext)
        ciphertext[0] = (ciphertext[0].toInt() xor 0x01).toByte()
        val tampered = Json.encodeToString(
            envelope.copy(ciphertext = Base64.getEncoder().encodeToString(ciphertext))
        )

        expectFailure<BackupWrongPasswordException> {
            codec.open(tampered, passphrase)
        }
    }

    @Test
    fun tamperedHeaderIsRejected() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)
        val envelope = JsonDecode.envelope(archive)
        val tampered = Json.encodeToString(envelope.copy(createdAt = envelope.createdAt + 1))

        expectFailure<BackupException> { codec.open(tampered, passphrase) }
    }

    @Test
    fun truncatedArchiveIsRejected() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)

        expectFailure<CorruptBackupException> { codec.open(archive.dropLast(32), passphrase) }
    }

    @Test
    fun garbageEnvelopeIsRejected() {
        expectFailure<CorruptBackupException> { codec.open("{\"hello\":1}") }
        expectFailure<CorruptBackupException> { codec.open("not-json") }
    }

    @Test
    fun unsupportedSchemaIsRejected() {
        val archive = codec.seal(exportJson, "user-1", passphrase, useDeviceKey = false)
        val envelope = JsonDecode.envelope(archive)
        val unsupported = Json.encodeToString(envelope.copy(schemaVersion = 99))

        expectFailure<UnsupportedBackupException> { codec.open(unsupported, passphrase) }
    }

    @Test
    fun shortPassphraseIsRejectedWhenSealing() {
        expectFailure<BackupException> {
            codec.seal(exportJson, "user-1", "short".toCharArray(), useDeviceKey = false)
        }
    }

    @Test
    fun deviceKeyArchiveRoundTripsAndStaysOpaque() {
        val archive = codec.seal(exportJson, "user-1", password = null, useDeviceKey = true)

        val opened = codec.open(archive)
        assertEquals(BackupFormat.PROTECTION_DEVICE, opened.protection)
        assertEquals(Json.parseToJsonElement(exportJson), opened.exportData)
        assertFalse(archive.contains("SECRET-CHAT-TEXT"))
        assertTrue(codec.canUseDeviceKey())
    }

    @Test
    fun invalidExportJsonIsRejectedBeforeWriting() {
        expectFailure<BackupStorageException> {
            codec.seal("{broken", "user-1", null, useDeviceKey = true)
        }
    }

    @Test
    fun blankOwnerIsRejected() {
        expectFailure<BackupStorageException> {
            codec.seal(exportJson, "   ", null, useDeviceKey = true)
        }
    }

    private inline fun <reified T : Throwable> expectFailure(block: () -> Unit): T {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return error
            throw AssertionError("expected ${T::class.java.simpleName} but was $error", error)
        }
        throw AssertionError("expected ${T::class.java.simpleName} but nothing was thrown")
    }

    private object JsonDecode {
        private val json = Json { ignoreUnknownKeys = true }
        fun envelope(archive: String): BackupEnvelope =
            json.decodeFromString(BackupEnvelope.serializer(), archive)
    }

    /** Device key stand-in: reversible transform, never plaintext in the archive. */
    private class FakeDeviceCipher : DeviceBackupCipher {
        private val marker = "DEVICE-BLOB:".toByteArray()

        override fun isAvailable(): Boolean = true

        override fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray =
            marker + plaintext.reversedArray()

        override fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray {
            check(blob.size > marker.size)
            check(blob.copyOfRange(0, marker.size).contentEquals(marker))
            return blob.copyOfRange(marker.size, blob.size).reversedArray()
        }
    }
}