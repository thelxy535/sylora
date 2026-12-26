package com.companion.cc.data.backup

import javax.inject.Inject
import javax.inject.Singleton

/** Android wiring for [BackupArchiveCodec] (codec itself stays JVM-testable). */
@Singleton
class BackupCodec @Inject constructor(
    deviceCipher: AndroidKeystoreBackupCipher
) {
    private val codec = BackupArchiveCodec(deviceCipher)

    fun seal(
        exportJson: String,
        ownerId: String,
        password: CharArray?,
        useDeviceKey: Boolean,
        createdAt: Long = System.currentTimeMillis(),
        appVersion: String = ""
    ): String = codec.seal(exportJson, ownerId, password, useDeviceKey, createdAt, appVersion)

    fun open(archive: String, password: CharArray? = null): OpenedBackup =
        codec.open(archive, password)

    fun inspect(archive: String): BackupInfo = codec.inspect(archive)

    fun isEnvelope(archive: String): Boolean = codec.isEnvelope(archive)

    fun canUseDeviceKey(): Boolean = codec.canUseDeviceKey()
}