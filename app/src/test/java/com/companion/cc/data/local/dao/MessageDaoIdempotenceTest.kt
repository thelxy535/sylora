package com.companion.cc.data.local.dao

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MessageEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MessageDaoIdempotenceTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `runtime retry with the same message id does not overwrite the first row`() = runTest {
        val dao = database.messageDao()
        dao.insertMessage(message(id = "m1", content = "first", isFavorited = false))
        dao.insertMessage(message(id = "m1", content = "retry", isFavorited = true))

        val stored = dao.getAllMessagesOnce("user-1", "companion-1")

        assertEquals(1, stored.size)
        assertEquals("first", stored.single().content)
        assertEquals(false, stored.single().isFavorited)
    }

    private fun message(
        id: String,
        content: String,
        isFavorited: Boolean
    ) = MessageEntity(
        id = id,
        userId = "user-1",
        companionId = "companion-1",
        role = "user",
        content = content,
        timestamp = 1_000L,
        isFavorited = isFavorited
    )
}
