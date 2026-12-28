package com.companion.cc.domain.character

import androidx.room.withTransaction
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.database.LifeEntry
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

/** The archive is shared by this character's daily chats, not by other people in a room.
 * Only the public project can be saved. Private mood and retrieval text never enter Room. */
class LifeArchive @Inject constructor(private val db: AppDatabase) {
    internal suspend fun summary(
        owner: String, id: String, life: CompanionLife, now: LocalDateTime,
        state: InnerState? = null, elapsed: Long = Long.MAX_VALUE, query: String = ""
    ): CompanionLifeSummary {
        val base = CompanionTimeline.project(id, life, now, state, elapsed)
        if (owner.isBlank() || id.isBlank()) return base
        val window = CompanionTimeline.window(id, life, now)
        val day = window.day
        val builtIn = id == "muse" || id == "xiaocan"
        val allowed = life.interests.map { it.trim().take(28) }.ifEmpty { listOf("日常观察") }
        val target = when {
            "前天" in query -> now.toLocalDate().toEpochDay() - 2
            "昨天" in query -> now.toLocalDate().toEpochDay() - 1
            "上周的今天" in query -> now.toLocalDate().toEpochDay() - 7
            else -> null
        }
        val entries = db.withTransaction {
            if (!builtIn && db.customCharacterDao().getCharacterByIdForUser(id, owner) == null) {
                return@withTransaction emptyList<LifeEntry>()
            }
            val dao = db.lifeDao()
            val last = dao.through(owner, id, day, 1).firstOrNull()
            // Never manufacture a past before first use or replay an entire absence on startup.
            val start = maxOf(day - 13, last?.wakeDay?.plus(1) ?: day)
            val end = if (window.pending) day - 1 else day
            val progress = (start..end).mapNotNull { d ->
                val step = CompanionTimeline.milestone(id, life, d) ?: return@mapNotNull null
                LifeEntry(owner, id, d, step.interest, step.event, step.next, step.goal)
            }
            if (progress.isNotEmpty()) dao.add(progress)
            dao.through(owner, id, end, 32).filter { builtIn || it.interest in allowed }
        }
        val current = entries.firstOrNull { it.wakeDay == day }
        val past = entries.filter { it.wakeDay < day && it.event !in base.event }
        val recalled = when {
            // During a break or before today's first step, yesterday's event is also in base.
            target != null -> entries.find { it.wakeDay == target }
            else -> past.find { it.interest in query } ?: past.firstOrNull { it.interest == base.interest }
        }
        val memory = recalled?.let {
            "${LocalDate.ofEpochDay(it.wakeDay)}，${it.interest}：${it.event}；当时想${it.nextPlan}，后续以新进度为准"
        }.orEmpty()
        return base.copy(event = current?.event ?: base.event, interest = current?.interest ?: base.interest,
            shortPlan = current?.nextPlan ?: base.shortPlan, longGoal = current?.goal ?: base.longGoal,
            recollection = memory)
    }
}
