package com.companion.cc.data.backup

import androidx.room.withTransaction
import com.companion.cc.data.local.database.AppDatabase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room transaction boundary for restore. Room rolls the whole block back when
 * the block throws, so a failed restore leaves the previous data untouched.
 */
interface DatabaseTransaction {
    suspend fun <T> run(block: suspend () -> T): T
}

@Singleton
class RoomDatabaseTransaction @Inject constructor(
    private val database: AppDatabase
) : DatabaseTransaction {
    override suspend fun <T> run(block: suspend () -> T): T =
        database.withTransaction { block() }
}