package com.companion.cc.domain.repository

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.data.repository.MessageRepositoryImpl
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MessageRepositoryAllMessagesContractTest {
    @Test fun backupRetainsInactiveBranchesAndQuotesWithoutOtherAccounts() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.messageDao()
            val repository = MessageRepositoryImpl(dao)
            val row = MessageEntity("first", "u", "c", "user", "初稿", 1L)
            val tail = row.copy(id = "reply", role = "assistant", replyToId = row.id, timestamp = 2L)
            val edit = row.copy(id = "changed", content = "新话题", timestamp = 3L)
            dao.insertMessages(listOf(row, tail, row.copy(id = "foreign", userId = "other")))
            dao.replaceSuffix(row, tail.id, edit.id, listOf(edit))
            assertEquals(listOf(edit.id), repository.getAllMessagesOnce("u", "c").map { it.id })
            val archive = repository.backupMessages("u")
            assertEquals(listOf(row.id, tail.id, edit.id), archive.map { it.id })
            assertTrue(archive.first().origin.startsWith("branch:"))
            assertEquals(row.id, archive[1].replyToId)
            dao.deleteAllMessages("u")
            assertEquals(3, repository.saveMessagesIgnoringExisting(archive))
            dao.replaceSuffix(edit, edit.id, row.id, emptyList())
            assertEquals(listOf(row, tail), dao.getAllMessagesOnce("u", "c"))
        } finally {
            db.close()
        }
    }
}
