package com.companion.cc.domain.character

import androidx.room.Room
import com.companion.cc.data.local.database.AppDatabase
import java.time.LocalDate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LifeArchiveTest {
    private suspend fun <T> AppDatabase.withDb(block: suspend (AppDatabase) -> T): T =
        try { block(this) } finally { close() }

    private val life = CompanionLife("", CompanionRhythm(), emptyList())
    private val start = generateSequence(LocalDate.of(2026, 1, 1)) { it.plusDays(1) }.first {
        CompanionTimeline.milestone("muse", life, it.toEpochDay()) != null
    }

    @Test fun `one public milestone survives reopen and explicit yesterday recalls it even before today's step`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val name = "life-reopen.db"
        fun open() = Room.databaseBuilder(app, AppDatabase::class.java, name).allowMainThreadQueries().build()
        app.deleteDatabase(name)
        try {
            val event = open().withDb { db ->
                val archive = LifeArchive(db)
                val rows = (1..3).map { async {
                    archive.summary("u", "muse", life, start.atTime(16, 0),
                        InnerState(caringAbout = "私密内容"), query = "秘密约定")
                } }.awaitAll()
                assertEquals(1, rows.distinct().size)
                val entry = db.lifeDao().through("u", "muse", Long.MAX_VALUE, 100).single()
                assertFalse(entry.toString().contains("秘密约定") || entry.toString().contains("私密内容"))
                entry.event
            }
            open().withDb { db ->
                val archive = LifeArchive(db)
                val morning = start.plusDays(1).atTime(8, 5)
                val yesterday = archive.summary("u", "muse", life, morning, query = "昨天呢？")
                assertTrue(yesterday.recollection.contains(event))
                assertTrue(yesterday.recollection.contains(start.toString()))
                assertTrue(archive.summary("other", "muse", life, morning, query = "昨天").recollection.isEmpty())
                assertTrue(archive.summary("u", "xiaocan", life, morning, query = "昨天").recollection.isEmpty())
                assertEquals(1, db.lifeDao().through("u", "muse", Long.MAX_VALUE, 100).size)
            }
        } finally { app.deleteDatabase(name) }
        Unit
    }

    @Test fun `long absence advances only recent nonbreak days and cannot resurrect a deleted character`() = runBlocking {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build().withDb { db ->
                val archive = LifeArchive(db)
                val end = start.plusDays(90)
                archive.summary("u", "muse", life, start.atTime(14, 0))
                archive.summary("u", "muse", life, end.atTime(14, 0))
                val entries = db.lifeDao().through("u", "muse", Long.MAX_VALUE, 100)
                val expected = (end.toEpochDay() downTo end.toEpochDay() - 13).filter {
                    CompanionTimeline.milestone("muse", life, it) != null
                } + start.toEpochDay()
                assertEquals(expected, entries.map { it.wakeDay })
                archive.summary("u", "deleted", life, end.atTime(14, 0))
                assertTrue(db.lifeDao().through("u", "deleted", Long.MAX_VALUE, 100).isEmpty())
            }
    }
}
