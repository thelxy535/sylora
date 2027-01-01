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
    fun `group chat migrations reach the current schema`() {
        assertEquals(22, APP_MIGRATION_22_23.startVersion)
        assertEquals(23, APP_MIGRATION_22_23.endVersion)
        assertEquals(APP_MIGRATION_22_23.endVersion, APP_MIGRATION_23_24.startVersion)
        assertEquals(APP_DATABASE_VERSION, APP_MIGRATION_23_24.endVersion)
        assertEquals(21, APP_MIGRATION_21_22.startVersion)
        assertEquals(22, APP_MIGRATION_21_22.endVersion)
    }

    @Test
    fun `upgrade from 22 keeps visible history and never opts existing rooms in`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val name = "group-v22-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
        try {
            val original = builder().build()
            try {
                original.openHelper.writableDatabase.apply {
                    execSQL("DROP TABLE story_worlds")
                    execSQL("DROP TABLE life_entries")
                    execSQL("DROP TABLE group_lines")
                    execSQL("DROP TABLE group_members")
                    execSQL("DROP TABLE group_rooms")
                    APP_MIGRATION_21_22.migrate(this)
                    execSQL("INSERT INTO group_rooms VALUES ('r','u','老朋友','CHAT',1,3)")
                    execSQL("INSERT INTO group_members VALUES ('r','u','a',0,1,0), ('r','u','b',1,2,1)")
                    execSQL("INSERT INTO group_lines VALUES ('old',1,'r','u','a','甲','早先的事',1,1)," +
                        " ('new',2,'r','u','b','乙','一起出发',3,1)")
                    version = 22
                }
            } finally { original.close() }
            val db = builder().addMigrations(APP_MIGRATION_22_23, APP_MIGRATION_23_24).build()
            try {
                val store = GroupStore(db)
                assertEquals(false, store.rooms("u").first().single().autonomous)
                assertEquals(listOf("old", "new"), store.context("u", "r", "a").lines.map { it.id })
                assertEquals(listOf("new"), store.context("u", "r", "b").lines.filter { it.remembered }.map { it.id })
                assertEquals(0, db.lifeDao().through("u", "a", Long.MAX_VALUE, 1).size)
                store.setAutonomous("u", "r", true)
                assertEquals("r", db.groupDao().autonomousRooms("u").single().id)
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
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
                    execSQL("DROP TABLE story_worlds")
                    execSQL("DROP TABLE life_entries")
                    execSQL("DROP TABLE group_lines")
                    execSQL("DROP TABLE group_members")
                    execSQL("DROP TABLE group_rooms")
                    version = 21
                }
            } finally {
                original.close()
            }

            val migrated = builder().addMigrations(APP_MIGRATION_21_22, APP_MIGRATION_22_23, APP_MIGRATION_23_24).build()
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
