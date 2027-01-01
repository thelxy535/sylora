package com.companion.cc.data.story

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryWorld
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.storyWorldData by preferencesDataStore(name = "story_worlds")

/**
 * Single store for story saves: one Room row per story, per account.
 *
 * Room is the only source of truth so a restore writes stories inside the same
 * transaction as messages and memories. Old installs kept a JSON list in a
 * DataStore preference; that blob is imported once per account (idempotent, and
 * cleared afterwards so a deleted story cannot come back). The two stores are
 * never treated as one transaction: the legacy blob is drained before the Room
 * transaction starts, and a failed drain leaves the blob untouched for a retry.
 */
@Singleton
class StoryWorldStore internal constructor(
    private val database: AppDatabase,
    private val legacy: DataStore<Preferences>
) {
    @Inject constructor(database: AppDatabase, @ApplicationContext context: Context) :
        this(database, context.storyWorldData)

    private val json = Json { ignoreUnknownKeys = true }
    private val dao = database.storyWorldDao()
    private val legacyLock = Mutex()

    fun observe(owner: String): Flow<List<StoryWorld>> =
        dao.observe(owner)
            .map { rows -> rows.map(::decode) }
            .onStart { importLegacy(owner, allowOverflow = true) }
            .flowOn(Dispatchers.Default)

    /**
     * Snapshot for backup export; includes every field the UI writes. A legacy
     * blob that cannot be fully drained fails the export instead of producing a
     * backup that silently lacks stories.
     */
    suspend fun stories(owner: String): List<StoryWorld> {
        importLegacy(owner)
        return dao.stories(owner).map(::decode)
    }

    suspend fun create(owner: String, world: StoryWorld) {
        importLegacy(owner)
        database.withTransaction {
            check(dao.count(owner) < StoryLimits.WORLDS) { "最多保存 ${StoryLimits.WORLDS} 部故事，请先删除一部" }
            check(dao.find(owner, world.id) == null) { "故事已保存" }
            dao.insert(row(owner, world.resumePlayable()))
        }
    }

    suspend fun update(owner: String, id: String, transform: (StoryWorld) -> StoryWorld): StoryWorld {
        importLegacy(owner, allowOverflow = true)
        return database.withTransaction {
            val stored = dao.find(owner, id) ?: error("找不到这部故事")
            val next = transform(decode(stored))
            check(next.id == id) { "故事的编号不能在保存时改变" }
            dao.update(owner, id, encode(next), next.updatedAt, next.favorite)
            next
        }
    }

    suspend fun delete(owner: String, id: String) {
        val remaining = importLegacy(owner, allowOverflow = true)
        dao.delete(owner, id)
        if (remaining) importLegacy(owner, allowOverflow = true)
    }

    /**
     * Drains the legacy DataStore blob for [owner] before a restore starts, so a
     * restore's Room transaction never depends on DataStore. Safe to call twice.
     */
    suspend fun ensureLegacyImported(owner: String) {
        importLegacy(owner)
    }

    /**
     * Restores stories from a backup. Must run inside the caller's Room
     * transaction and never touches DataStore. A story already saved locally
     * wins and is counted as skipped; if the backup would push the account past
     * its capacity the whole restore is refused (thrown) so the caller's
     * transaction rolls back instead of silently dropping stories.
     */
    suspend fun restore(owner: String, incoming: List<StoryWorld>): StoryRestoreReport {
        val existing = dao.storyIds(owner).toHashSet()
        val fresh = incoming.filterNot { it.id in existing }
        check(existing.size + fresh.size <= StoryLimits.WORLDS) {
            "恢复后故事数量将超过 ${StoryLimits.WORLDS} 部上限，恢复已取消，原有数据未改变"
        }
        fresh.forEach { dao.insert(row(owner, it.resumePlayable())) }
        return StoryRestoreReport(imported = fresh.size, skippedLocal = incoming.size - fresh.size)
    }

    private fun row(owner: String, world: StoryWorld) =
        StoryWorldEntity(
            userId = owner,
            id = world.id,
            updatedAt = world.updatedAt,
            favorite = world.favorite,
            payload = encode(world)
        )

    private fun encode(world: StoryWorld): String = json.encodeToString(world)

    private fun decode(entity: StoryWorldEntity): StoryWorld = json.decodeFromString<StoryWorld>(entity.payload).resumePlayable()

    // Commit Room first. If cleanup is interrupted, a replay keeps the newer local rows.
    // Compact a partial migration before allowing deletion, or the legacy copy would resurrect it.
    private suspend fun importLegacy(owner: String, allowOverflow: Boolean = false): Boolean {
        require(owner.isNotBlank()) { "当前账户无效" }
        val marker = migratedKey(owner)
        if (legacy.data.first()[marker] == true) return false
        return legacyLock.withLock {
            val prefs = legacy.data.first()
            if (prefs[marker] == true) return@withLock false
            val source = key(owner)
            val worlds = prefs[source]?.let { json.decodeFromString<List<StoryWorld>>(it) }.orEmpty()
            val remaining = if (worlds.isEmpty()) emptyList() else database.withTransaction {
                val existing = dao.storyIds(owner).toHashSet()
                val waiting = mutableListOf<StoryWorld>()
                for (world in worlds.sortedByDescending(StoryWorld::updatedAt)) {
                    if (world.id in existing) continue
                    if (existing.size >= StoryLimits.WORLDS) waiting += world else {
                        dao.insert(row(owner, world.resumePlayable()))
                        existing += world.id
                    }
                }
                waiting
            }
            legacy.edit { next ->
                if (remaining.isEmpty()) {
                    next.remove(source)
                    next[marker] = true
                } else next[source] = json.encodeToString(remaining)
            }
            check(allowOverflow || remaining.isEmpty()) { "旧版故事存档尚未全部迁入，请先删除一部故事后重试" }
            remaining.isNotEmpty()
        }
    }

    private fun key(owner: String) = stringPreferencesKey("worlds:$owner")
    private fun migratedKey(owner: String) = booleanPreferencesKey("migrated:$owner")

}

/** Story restore counts, reported next to message/character counts. */
data class StoryRestoreReport(
    val imported: Int = 0,
    val skippedLocal: Int = 0
)
