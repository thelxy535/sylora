package com.companion.cc.data.backup

/**
 * Any expected backup failure. Update flow treats this as a hard stop so an
 * unverified pre-upgrade snapshot can never be silently skipped.
 */
open class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackupPasswordRequiredException : BackupException("该备份已加密，需要输入口令后才能恢复")

/** Wrong passphrase and tampered ciphertext are indistinguishable by design. */
class BackupWrongPasswordException(cause: Throwable? = null) :
    BackupException("口令错误，或备份文件已损坏", cause)

class CorruptBackupException(message: String = "备份文件已损坏或格式不受支持", cause: Throwable? = null) :
    BackupException(message, cause)

class UnsupportedBackupException(message: String = "备份版本不受支持") : BackupException(message)

class BackupAccountMismatchException :
    BackupException("备份属于其他账户，已拒绝恢复到当前账户")

class BackupStorageException(message: String, cause: Throwable? = null) : BackupException(message, cause)