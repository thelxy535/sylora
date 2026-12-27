package com.companion.cc.data.local.database

import androidx.room.Room
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.entity.MessageEntity
import com.companion.cc.domain.group.GroupMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GroupMigrationTest {

    @Test
    fun `group chat migration uses version 22`() {
        assertEquals(22, APP_DATABASE_VERSION)
        assertEquals(21, APP_MIGRATION_21_22.startVersion)
        assertEquals(22, APP_MIGRATION_21_22.endVersion)
    }

    @Test
    fun `upgrade from 21 preserves private chat and creates group tables`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val name = "group-migration-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
        try {
            val original = builder().build()
            try {
                original.messageDao().insertMessage(
                    MessageEntity("m", "user", "companion", "user", "existing chat", 1L)
                )
                original.openHelper.writableDatabase.apply {
                    execSQL("DROP TABLE group_lines")
                    execSQL("DROP TABLE group_members")
                    execSQL("DROP TABLE group_rooms")
                    version = 21
                }
            } finally {
                original.close()
            }

            val migrated = builder().addMigrations(APP_MIGRATION_21_22).build()
            try {
                assertEquals(
                    "existing chat",
                    migrated.messageDao().getAllMessagesOnce("user", "companion").single().content
                )
                val store = GroupStore(migrated)
                val roomId = store.create("user", "迁移后的群", listOf("a", "b"), GroupMode.CHAT)
                val line = store.append("user", roomId, "a", "甲", "迁移后可写入")
                store.remember("user", roomId, line.id, true)
                assertEquals("迁移后的群", store.rooms("user").first().single().name)
                assertEquals(listOf("迁移后可写入"), store.lines("user", roomId, 10).first().map { it.text })
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
