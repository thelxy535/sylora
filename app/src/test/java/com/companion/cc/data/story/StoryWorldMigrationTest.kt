package com.companion.cc.data.story

import android.content.Context
import androidx.room.Room
import com.companion.cc.data.local.database.APP_MIGRATION_23_24
import com.companion.cc.data.local.database.AppDatabase
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StoryWorldMigrationTest {

    @Test
    fun `upgrade from 23 keeps existing rows and starts with no stories`() = runTest {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "story-v23-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
        try {
            val original = builder().build()
            try {
                original.openHelper.writableDatabase.apply {
                    execSQL("DROP TABLE story_worlds")
                    execSQL(
                        "INSERT INTO life_entries VALUES ('u','guide',7,'灯塔','涨潮','再来看灯','守夜')"
                    )
                    version = APP_MIGRATION_23_24.startVersion
                }
            } finally {
                original.close()
            }

            val database = builder().addMigrations(APP_MIGRATION_23_24).build()
            try {
                assertTrue(database.storyWorldDao().stories("u").isEmpty())
                assertEquals(0, database.storyWorldDao().count("u"))
                assertNull(database.storyWorldDao().find("u", "missing"))
                database.storyWorldDao().insert(
                    StoryWorldEntity("u", "world", 9L, false, """{"id":"world"}""")
                )
                assertEquals(listOf("world"), database.storyWorldDao().stories("u").map { it.id })
                assertEquals(
                    "守夜",
                    database.lifeDao().through("u", "guide", Long.MAX_VALUE, 1).single().goal
                )
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
