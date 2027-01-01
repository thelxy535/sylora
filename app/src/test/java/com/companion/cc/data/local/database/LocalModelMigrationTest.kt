package com.companion.cc.data.local.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import com.companion.cc.data.local.entity.LocalModelEntity
import com.companion.cc.data.local.entity.MessageEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalModelMigrationTest {
    @Test
    fun `upgrade preserves chat history and rejects duplicate checksums`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val name = "local-model-migration.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
        try {
            // Recreate the v20 table set before Room validates the complete migration chain.
            val original = builder().build()
            try {
                original.messageDao().insertMessage(MessageEntity("m", "user", "companion", "user", "hello", 1))
                original.openHelper.writableDatabase.apply {
                    execSQL("DROP TABLE story_worlds")
                    execSQL("DROP TABLE local_models")
                    execSQL("DROP TABLE life_entries")
                    execSQL("DROP TABLE group_lines")
                    execSQL("DROP TABLE group_members")
                    execSQL("DROP TABLE group_rooms")
                    version = 20
                }
            } finally {
                original.close()
            }
            val db = builder().addMigrations(APP_MIGRATION_20_21, APP_MIGRATION_21_22, APP_MIGRATION_22_23, APP_MIGRATION_23_24).build()
            try {
                assertEquals("hello", db.messageDao().getAllMessagesOnce("user", "companion").single().content)
                val dao = db.localModelDao()
                val model = LocalModelEntity("a", "model", "a.gguf", 100, "sum", 4096, 1)
                dao.insert(model)
                val duplicate = runCatching { dao.insert(model.copy(id = "b", filePath = "b.gguf")) }
                assertTrue(duplicate.exceptionOrNull() is SQLiteConstraintException)
                assertEquals(model, dao.getBySha256("sum"))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
