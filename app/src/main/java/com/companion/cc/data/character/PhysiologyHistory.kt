package com.companion.cc.data.character

import androidx.room.withTransaction
import androidx.room.InvalidationTracker
import com.companion.cc.domain.memory.MemoryScopeKey
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import com.companion.cc.data.group.OwnActivityLine
import com.companion.cc.data.local.dao.BodyReplyRow
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.BodyEvidence
import com.companion.cc.domain.character.BodyProfile
import com.companion.cc.domain.model.Message
import java.time.ZoneId
import javax.inject.Inject

/** The committed chat rows are the journal: no second write, timer, schema migration or stale cache. */
class PhysiologyHistory @Inject constructor(private val db: AppDatabase) {
    internal fun changes() = callbackFlow<Unit> {
        val observer = object : InvalidationTracker.Observer("messages", "group_lines", "group_members", "group_rooms",
            "custom_characters", "memory_sources", "memory_evidence", "memory_nodes") {
            override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
        }
        db.invalidationTracker.addObserver(observer)
        trySend(Unit)
        awaitClose { db.invalidationTracker.removeObserver(observer) }
    }.conflate()

    internal suspend fun groupSnapshot(owner: String, speaker: String, room: String, profile: BodyProfile, now: Long, zone: ZoneId) = db.withTransaction {
        val evidence = BodyEvidence(profile)
        publicRows(owner, speaker, room, now, evidence)
        evidence.snapshot(now, zone)
    }

    internal suspend fun privateSnapshot(owner: String, speaker: String, profile: BodyProfile, now: Long, zone: ZoneId) = db.withTransaction {
        val isolated = db.messageDao().hasDetachedEvidence(owner, speaker, MemoryScopeKey.forCharacter(owner, speaker))
        privateEvidence(owner, speaker, profile, now, null, isolated).snapshot(now, zone)
    }

    internal suspend fun groupCue(owner: String, speaker: String, room: String, profile: BodyProfile, now: Long, zone: ZoneId) =
        db.withTransaction {
            val evidence = BodyEvidence(profile)
            publicRows(owner, speaker, room, now, evidence)
            evidence.guidance(now, zone)
        }

    internal suspend fun privateCue(owner: String, speaker: String, profile: BodyProfile, now: Long, zone: ZoneId,
        anchor: Message?, isolated: Boolean) = db.withTransaction {
        privateEvidence(owner, speaker, profile, now, anchor, isolated).guidance(now, zone)
    }

    private suspend fun privateEvidence(owner: String, speaker: String, profile: BodyProfile, now: Long,
        anchor: Message?, isolated: Boolean): BodyEvidence {
        val evidence = BodyEvidence(profile)
        if (!isolated) publicRows(owner, speaker, null, now, evidence)
        val since = now - evidence.windowMs
        var cursor: BodyReplyRow? = null
        do {
            val page = db.messageDao().bodyReplies(owner, speaker, now, cursor?.timestamp ?: since, cursor?.id.orEmpty(),
                anchor?.timestamp, anchor?.id, PAGE)
            for (row in page) evidence.ownReply(row.content, row.action, row.timestamp)
            cursor = page.lastOrNull()
        } while (page.size == PAGE)
        return evidence
    }

    private suspend fun publicRows(owner: String, speaker: String, room: String?, now: Long, evidence: BodyEvidence) {
        val since = now - evidence.windowMs
        var cursor: OwnActivityLine? = null
        do {
            val page = db.groupDao().recentOwnLines(owner, speaker, since, now, cursor?.createdAt ?: since,
                cursor?.seq ?: 0L, cursor?.roomId.orEmpty(), PAGE, room)
            for (row in page) evidence.groupLine(row.text, row.createdAt)
            cursor = page.lastOrNull()
        } while (page.size == PAGE)
    }

    private companion object { const val PAGE = 64 }
}
