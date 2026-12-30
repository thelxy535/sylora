package com.companion.cc.data.story

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryWorld
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.storyWorldData by preferencesDataStore(name = "story_worlds")

@Singleton
internal class StoryWorldStore(private val data: DataStore<Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.storyWorldData)
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(owner: String) = stringPreferencesKey("worlds:$owner")
    private fun decode(raw: String?) = raw?.let { json.decodeFromString<List<StoryWorld>>(it) }.orEmpty()

    fun observe(owner: String) = data.data.map { decode(it[key(owner)]).sortedByDescending(StoryWorld::updatedAt) }

    suspend fun create(owner: String, world: StoryWorld) {
        val key = key(owner)
        data.edit {
            val stories = decode(it[key])
            check(stories.size < StoryLimits.WORLDS) { "最多保存 ${StoryLimits.WORLDS} 部故事，请先删除一部" }
            check(stories.none { story -> story.id == world.id }) { "故事已保存" }
            it[key] = json.encodeToString(stories + world)
        }
    }

    suspend fun update(owner: String, id: String, transform: (StoryWorld) -> StoryWorld): StoryWorld {
        val key = key(owner)
        val saved = data.edit { prefs ->
            val stories = decode(prefs[key])
            check(stories.any { it.id == id }) { "找不到这部故事" }
            prefs[key] = json.encodeToString(stories.map { if (it.id == id) transform(it) else it })
        }
        return decode(saved[key]).first { it.id == id }
    }

    suspend fun delete(owner: String, id: String) {
        val key = key(owner)
        data.edit { it[key] = json.encodeToString(decode(it[key]).filterNot { world -> world.id == id }) }
    }
}
