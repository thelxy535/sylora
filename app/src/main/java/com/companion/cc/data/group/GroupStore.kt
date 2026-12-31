package com.companion.cc.data.group

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.RecentActivity
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.group.GroupTurnContext
import com.companion.cc.domain.group.GroupRules
import com.companion.cc.domain.memory.RecallTopics
import com.companion.cc.domain.world.VenueRecollection
import com.companion.cc.domain.model.ExportGroup
import com.companion.cc.domain.model.ExportGroupLine
import com.companion.cc.domain.model.ExportGroupMember
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class GroupReplyRevoked : IllegalStateException("群历史或成员已变更，这条回复未保存。")

/** Anonymous public evidence for a private turn. Only attached snapshots can be replayed. */
internal class PublicActivityWindow(
    val latest: RecentActivity,
    val anchor: RecentActivity = latest,
    val photos: List<RecentActivity> = emptyList()
)

/**
 * Account-scoped persistence for multi-character group chats.
 *
 * Every query is keyed by the owning account. A member only sees lines created
 * after the sequence barrier recorded when they (re)joined, so removed or newly
 * added characters can never read earlier group history or turn it into memory.
 * Shared memory lives exclusively in `group_lines.remembered`.
 */
class GroupStore @Inject constructor(
    private val database: AppDatabase,
    private val clock: java.time.Clock = java.time.Clock.systemDefaultZone()
) {
    private val dao: GroupDao = database.groupDao()

    fun rooms(userId: String): Flow<List<GroupRoom>> {
        val owner = userId.trim()
        if (owner.isEmpty()) return flowOf(emptyList())
        return dao.observeRoomRows(owner).map { rows ->
            rows.groupBy { it.id }.values.map { entries ->
                val first = entries.first()
                GroupRoom(
                    id = first.id,
                    name = first.name,
                    memberIds = entries.mapNotNull { it.memberId },
                    mode = GroupRules.validMode(first.mode),
                    updatedAt = first.updatedAt,
                    autonomous = first.autonomous
                )
            }
        }
    }

    fun lines(userId: String, roomId: String, limit: Int): Flow<List<GroupLine>> {
        val owner = userId.trim()
        val room = roomId.trim()
        if (owner.isEmpty() || room.isEmpty() || limit <= 0) return flowOf(emptyList())
        return dao.observeLatestLines(owner, room, limit).map { rows ->
            rows.asReversed().map { it.toDomain() }
        }
    }

    suspend fun create(
        userId: String,
        name: String,
        memberIds: List<String>,
        mode: GroupMode
    ): String {
        val owner = requireOwner(userId)
        val cleanName = GroupRules.validName(name)
        val ids = GroupRules.validMemberIds(memberIds)
        val roomId = UUID.randomUUID().toString()
        val now = clock.millis()
        database.withTransaction {
            dao.insertRoom(
                GroupRoomEntity(
                    id = roomId,
                    userId = owner,
                    name = cleanName,
                    mode = mode.name,
                    createdAt = now,
                    updatedAt = now
                )
            )
            dao.insertMembers(
                ids.mapIndexed { position, characterId ->
                    GroupMemberEntity(
                        roomId = roomId,
                        userId = owner,
                        characterId = characterId,
                        joinedAfterSeq = 0L,
                        joinedAt = now,
                        position = position
                    )
                }
            )
        }
        return roomId
    }

    suspend fun update(
        userId: String,
        roomId: String,
        name: String,
        memberIds: List<String>,
        mode: GroupMode
    ) {
        val owner = requireOwner(userId)
        val room = roomId.trim()
        require(room.isNotEmpty()) { "群聊不存在" }
        val cleanName = GroupRules.validName(name)
        val ids = GroupRules.validMemberIds(memberIds)
        val now = clock.millis()
        database.withTransaction {
            val existing = dao.findRoom(owner, room) ?: throw IllegalArgumentException("群聊不存在")
            // Mode is fixed for the lifetime of a room: a story group must never become a
            // private-chat memory source by switching into CHAT.
            require(existing.mode == mode.name) { "群聊模式不可修改" }
            val maxSeq = dao.maxSeq(owner, room)
            val previous = dao.members(owner, room).associateBy { it.characterId }
            dao.updateRoom(owner, room, cleanName, existing.mode, now)
            dao.deleteMembers(owner, room)
            dao.insertMembers(
                ids.mapIndexed { position, characterId ->
                    val kept = previous[characterId]
                    GroupMemberEntity(
                        roomId = room,
                        userId = owner,
                        characterId = characterId,
                        // New members start after everything already said; kept members keep their barrier.
                        joinedAfterSeq = kept?.joinedAfterSeq ?: maxSeq,
                        joinedAt = kept?.joinedAt ?: now,
                        position = position
                    )
                }
            )
        }
    }

    suspend fun setAutonomous(userId: String, roomId: String, enabled: Boolean) {
        require(dao.setAutonomous(requireOwner(userId), roomId.trim(), enabled) == 1) { "仅日常群可以设置自主交流" }
    }

    suspend fun delete(userId: String, roomId: String) {
        val owner = userId.trim()
        val room = roomId.trim()
        if (owner.isEmpty() || room.isEmpty()) return
        database.withTransaction {
            if (dao.findRoom(owner, room) == null) return@withTransaction
            dao.deleteLines(owner, room)
            dao.deleteMembers(owner, room)
            dao.deleteRoom(owner, room)
        }
    }

    suspend fun append(
        userId: String,
        roomId: String,
        senderId: String?,
        senderName: String,
        text: String
    ): GroupLine {
        val owner = requireOwner(userId)
        val room = roomId.trim()
        require(room.isNotEmpty()) { "群聊不存在" }
        require(text.isNotBlank()) { "消息不能为空" }
        val speakerId = senderId?.trim()
        val speakerName = senderName.trim().ifBlank { if (speakerId == null) "用户" else "成员" }
        val now = clock.millis()
        return database.withTransaction {
            dao.findRoom(owner, room) ?: throw IllegalArgumentException("群聊不存在")
            if (speakerId != null) require(dao.member(owner, room, speakerId) != null) { "角色已不在群中" }
            val entity = GroupLineEntity(
                id = UUID.randomUUID().toString(),
                seq = dao.maxSeq(owner, room) + 1L,
                roomId = room,
                userId = owner,
                senderId = speakerId,
                senderName = speakerName,
                text = text,
                createdAt = now,
                remembered = false
            )
            dao.insertLine(entity)
            dao.touchRoom(owner, room, now)
            entity.toDomain()
        }
    }

    // A source line UUID survives unrelated appends but not a clear (even if seq is reused).
    // Rejoining puts that same line behind the speaker's visibility barrier.
    internal suspend fun requireReplySource(owner: String, room: String, speaker: String, sourceId: String) {
        if (!dao.canSeeReplySource(owner, room, speaker, sourceId)) throw GroupReplyRevoked()
    }

    internal suspend fun appendReply(owner: String, room: String, speaker: String, name: String, text: String, sourceId: String) {
        database.withTransaction {
            requireReplySource(owner, room, speaker, sourceId)
            append(owner, room, speaker, name, text)
        }
    }

    /** Recompute from current membership, so deletion or rejoining revokes the signal immediately. */
    internal suspend fun recentActivity(userId: String, characterId: String, now: Long): PublicActivityWindow? = database.withTransaction {
        var anchor: RecentActivity? = null
        var photos: MutableList<RecentActivity>? = null
        val latest = recentProgress(requireOwner(userId), characterId, now, roomId = null) { state, photo ->
            if (photo == null) {
                anchor = state
                photos?.clear()
            } else {
                val trail = photos ?: mutableListOf<RecentActivity>().also { photos = it }
                trail.add(photo)
            }
        }.activity ?: return@withTransaction null
        PublicActivityWindow(latest, requireNotNull(anchor), photos.orEmpty())
    }

    private data class SpeakerProgress(val activity: RecentActivity?, val lastSpokeAt: Long?)

    // Called inside the same transaction as transcript selection for public replies. Only
    // private generation can select across rooms; neither path reads private messages here.
    private suspend fun recentProgress(
        owner: String, characterId: String, now: Long, roomId: String?,
        onSelection: ((state: RecentActivity, attachedPhoto: RecentActivity?) -> Unit)? = null
    ): SpeakerProgress {
        val since = now - RecentActivity.WINDOW_MS
        val byRoom = mutableMapOf<String, RecentActivity>()
        var latest: RecentActivity? = null
        var cursor: OwnActivityLine? = null
        var lastSpokeAt: Long? = null
        val pageSize = 64
        do {
            val page = dao.recentOwnLines(owner, characterId, since, now,
                cursor?.createdAt ?: since, cursor?.seq ?: 0L, cursor?.roomId.orEmpty(), pageSize, roomId)
            for (row in page) {
                val next = RecentActivity.fromReply(row.text, row.createdAt) ?: continue
                val previous = byRoom[row.roomId]
                val state = previous?.advance(next) ?: next
                byRoom[row.roomId] = state
                if (latest == null || state.updatedAt >= latest.updatedAt) {
                    // Only continue the selected room's uninterrupted run. Even a picture
                    // starts a new boundary after a room switch or a standalone event.
                    onSelection?.invoke(state, next.takeIf {
                        previous === latest && it.incidentalPhoto && !state.incidentalPhoto
                    })
                    latest = state
                }
            }
            cursor = page.lastOrNull()
            if (cursor != null) lastSpokeAt = cursor.createdAt
        } while (page.size == pageSize)
        return SpeakerProgress(latest, lastSpokeAt)
    }

    suspend fun remember(userId: String, roomId: String, lineId: String, enabled: Boolean) {
        val owner = userId.trim()
        val room = roomId.trim()
        val line = lineId.trim()
        if (owner.isEmpty() || room.isEmpty() || line.isEmpty()) return
        database.withTransaction {
            if (dao.findRoom(owner, room) == null) return@withTransaction
            dao.setRemembered(owner, room, line, enabled)
        }
    }

    /** Resolve follow-ups from recent user turns only. No indexing, copying or re-saving old text. */
    private suspend fun recallEarlier(
        owner: String, room: String, afterSeq: Long, recent: List<GroupLineEntity>, now: Long, slots: Int,
        memberNames: List<String>, remembered: List<GroupLineEntity>
    ): List<GroupLineEntity> {
        if (slots <= 0 || recent.size < GroupRules.CONTEXT_RECENT_LIMIT) return emptyList()
        // DAO returns newest first. Never let an old match become the query for the next round.
        // A leading address isn't the subject. Preserve the stored text and handle “＠青柚后来呢？”
        // without swallowing the question or guessing where an unknown name ends.
        val turns = recent.asSequence().filter { it.senderId == null }.take(2)
            .map { GroupRules.questionSubject(it.text, memberNames) }.toList()
        val query = turns.firstOrNull() ?: return emptyList()
        val subject = RecallTopics.resolve(query, turns.getOrNull(1).orEmpty())
        // For attendance questions retrieve the place itself, not unrelated remarks like “去过”.
        val venue = VenueRecollection.subject(subject)
        val terms = venue?.let { listOf(it) } ?: RecallTopics.terms(subject)
        if (terms.isEmpty()) return emptyList()
        // Only the number of terms changes the SQL. Treat the terms as literals, not LIKE patterns.
        val score = terms.joinToString(" + ") { "(instr(lower(l.text), ?) > 0)" }
        val sql = """
            SELECT l.*, ($score) AS hits FROM group_lines l
            WHERE l.userId = ? AND l.roomId = ? AND l.seq > ? AND l.seq < ?
              AND l.createdAt BETWEEN 1 AND ? AND l.remembered = 0
              AND (l.senderId IS NULL OR EXISTS (SELECT 1 FROM group_members m
                  WHERE m.userId = l.userId AND m.roomId = l.roomId AND m.characterId = l.senderId))
              AND hits > 0
            ORDER BY hits DESC, l.seq DESC LIMIT ?
        """.trimIndent()
        val limit = minOf(slots, GroupRules.CONTEXT_RECALL_LIMIT)
        val matches = dao.topicMatches(SimpleSQLiteQuery(sql, arrayOf(*terms.toTypedArray(), owner, room,
            afterSeq, recent.last().seq, now, limit)))
        if (venue == null) return matches
        val cutoff = recent.last().seq
        val anchors = remembered.filter { venue in it.text && it.seq < cutoff && it.createdAt in 1..now }
        val neighbours = (anchors + matches).map { it.seq + 1 }.distinct()
        if (neighbours.isEmpty()) return matches
        val next = dao.recallNeighbours(owner, room, neighbours, afterSeq, cutoff, now)
            .associateBy { it.seq }
        fun correctionFor(line: GroupLineEntity) = next[line.seq + 1]?.takeIf {
            line.senderId == it.senderId && it.createdAt - line.createdAt in 0L..30L * 60_000 &&
                VenueRecollection.isImmediateRevision(it.text)
        }
        val selected = linkedMapOf<String, GroupLineEntity>()
            // A pinned plan is already in the transcript. Its unpinned cancellation still matters.
        anchors.mapNotNull(::correctionFor).distinctBy { it.id }.take(limit).associateByTo(selected) { it.id }
        for (line in matches) {
            if (selected.size == limit) break
            // An update naming the venue may itself have ranked above the plan in SQL.
            val missing = listOfNotNull(line, correctionFor(line)).filterNot { it.id in selected }
            if (selected.size + missing.size <= limit) missing.associateByTo(selected) { it.id }
        }
        return selected.values.toList()
    }

    /** Visible shared memories, relevant earlier remarks and recent lines, ordered old to new. */
    suspend fun context(
        userId: String, roomId: String, characterId: String, memberNames: Map<String, String> = emptyMap()
    ): GroupTurnContext {
        val owner = userId.trim()
        val room = roomId.trim()
        val member = characterId.trim()
        if (owner.isEmpty() || room.isEmpty() || member.isEmpty()) return GroupTurnContext()
        return database.withTransaction {
            val currentRoom = dao.findRoom(owner, room) ?: return@withTransaction GroupTurnContext()
            val membership = dao.member(owner, room, member) ?: return@withTransaction GroupTurnContext()
            // A clock rollback or restored backup can contain later turns. Filter before LIMIT so
            // they cannot displace what this daily character actually knows as of this turn.
            val now = if (currentRoom.mode == GroupMode.CHAT.name) clock.millis() else null
            val remembered = dao.visibleRememberedLines(
                owner, room, membership.joinedAfterSeq, GroupRules.CONTEXT_REMEMBERED_LIMIT, now
            )
            val recent = dao.visibleRecentLines(
                owner, room, membership.joinedAfterSeq, GroupRules.CONTEXT_RECENT_LIMIT, now
            )
            val base = (remembered + recent).distinctBy { it.id }
            if (now == null || base.isEmpty()) {
                return@withTransaction GroupTurnContext(base.sortedBy { it.seq }.map { it.toDomain() })
            }
            val progress = recentProgress(owner, member, now, room)
            // A long absence changes the clock, not the lifetime of an activity.
            val lastSpokeAt = progress.lastSpokeAt
                ?: dao.lastVisibleSpeech(owner, room, member, membership.joinedAfterSeq, now)
            val slots = GroupRules.CONTEXT_RECENT_LIMIT + GroupRules.CONTEXT_REMEMBERED_LIMIT - base.size
            val recalled = recallEarlier(owner, room, membership.joinedAfterSeq, recent, now, slots,
                memberNames.values.toList(), remembered)
            val lines = (base + recalled).sortedBy { it.seq }.map { it.toDomain() }
            val ties = if (memberNames.isEmpty()) emptyMap() else GroupPeerHistory.replay(
                member, memberNames, dao.members(owner, room).associate { it.characterId to it.joinedAfterSeq }, now
            ) { afterSeq, limit -> dao.peerOpenings(owner, room, afterSeq, now, limit) }
            GroupTurnContext(lines, progress.activity, lastSpokeAt, recalled.mapTo(mutableSetOf()) { it.id }, ties)
        }
    }

    /**
     * Source-labelled text from explicitly remembered lines in daily (CHAT)
     * groups the character still belongs to and was present for. Story and
     * roleplay groups are ignored; other accounts and private chats are never read.
     */
    suspend fun privateMemories(userId: String, characterId: String): String {
        val owner = userId.trim()
        val member = characterId.trim()
        if (owner.isEmpty() || member.isEmpty()) return ""
        val rows = dao.privateMemoryRows(
            owner, member, GroupMode.CHAT.name, clock.millis(), GroupRules.PRIVATE_MEMORY_LINE_LIMIT
        )
        if (rows.isEmpty()) return ""
        val seen = HashSet<String>()
        // Rows arrive newest first: keep the newest whole entries that fit, drop older ones.
        val kept = ArrayList<String>()
        val max = GroupRules.PRIVATE_MEMORY_MAX_CHARS
        val zone = clock.zone
        var used = 0
        for (row in rows) {
            if (row.text.isBlank() || !seen.add(row.lineId)) continue
            val speaker = row.senderName.trim().ifBlank {
                if (row.senderId == null) "用户" else "成员"
            }
            // Backups store instants, not the speaker's original time zone.
            val day = if (row.createdAt == 0L) "日期未知" else
                java.time.Instant.ofEpochMilli(row.createdAt).atZone(zone).toLocalDate().toString()
            val entry = "[$day] 群聊「${row.roomName.trim()}」· $speaker：${row.text.trim()}"
            if (kept.isEmpty() && entry.length > max) {
                kept += truncate(entry, max)
                break
            }
            val cost = entry.length + if (kept.isEmpty()) 0 else 1
            if (used + cost > max) break
            kept += entry
            used += cost
        }
        return kept.asReversed().joinToString("\n")
    }

    /** Snapshot of one account's rooms for backup. Never reads another account. */
    suspend fun export(userId: String): List<ExportGroup> {
        val owner = requireOwner(userId)
        return database.withTransaction {
            dao.roomsOnce(owner).map { room ->
                val members = dao.members(owner, room.id)
                val lines = dao.allLines(owner, room.id)
                ExportGroup(
                    id = room.id,
                    userId = room.userId,
                    name = room.name,
                    mode = room.mode,
                    createdAt = room.createdAt,
                    updatedAt = room.updatedAt,
                    members = members.map {
                        ExportGroupMember(
                            characterId = it.characterId,
                            joinedAfterSeq = it.joinedAfterSeq,
                            joinedAt = it.joinedAt
                        )
                    },
                    lines = lines.map {
                        ExportGroupLine(
                            id = it.id,
                            seq = it.seq,
                            senderId = it.senderId,
                            senderName = it.senderName,
                            text = it.text,
                            createdAt = it.createdAt,
                            remembered = it.remembered
                        )
                    }
                )
            }
        }
    }

    /**
     * Imports validated backup groups under the current account. Existing rooms
     * owned by this account are skipped; rooms owned by another account fail the
     * surrounding restore transaction instead of being overwritten.
     */
    suspend fun import(userId: String, groups: List<ExportGroup>): Int {
        val owner = requireOwner(userId)
        if (groups.isEmpty()) return 0
        return database.withTransaction {
            var imported = 0
            for (group in groups) {
                val roomId = group.id.trim()
                require(roomId.isNotEmpty()) { "群聊缺少 ID" }
                val name = GroupRules.validName(group.name)
                GroupRules.validMemberIds(group.members.map { it.characterId }, restoring = true)
                val mode = GroupRules.validMode(group.mode)
                require(group.members.all { it.joinedAfterSeq >= 0L && it.joinedAt >= 0L }) {
                    "群成员时间无效"
                }
                val lineIds = group.lines.map { it.id.trim() }
                require(lineIds.all { it.isNotBlank() } && lineIds.size == lineIds.toSet().size) {
                    "群消息 ID 无效"
                }
                require(group.lines.all { line ->
                    line.senderId == null || line.senderId.isNotBlank()
                }) { "群消息发送者无效" }
                val seqs = group.lines.map { it.seq }
                require(seqs.all { it > 0L } && seqs.size == seqs.toSet().size) { "群消息序号无效" }
                require(group.lines.all { it.text.isNotBlank() && it.createdAt >= 0L }) {
                    "群消息内容无效"
                }

                val existing = dao.findRoomAnyOwner(roomId)
                if (existing != null) {
                    if (existing.userId == owner) continue
                    throw IllegalArgumentException("群聊属于其他账户，已拒绝覆盖")
                }
                // Line ids are global primary keys; a collision with another room aborts the
                // surrounding restore transaction instead of silently dropping lines.

                val now = clock.millis()
                val createdAt = group.createdAt.takeIf { it > 0L } ?: now
                val updatedAt = group.updatedAt.takeIf { it > 0L } ?: createdAt
                dao.insertRoom(
                    GroupRoomEntity(
                        id = roomId,
                        userId = owner,
                        name = name,
                        mode = mode.name,
                        createdAt = createdAt,
                        updatedAt = updatedAt
                    )
                )
                dao.insertMembers(
                    group.members.mapIndexed { position, member ->
                        GroupMemberEntity(
                            roomId = roomId,
                            userId = owner,
                            characterId = member.characterId.trim(),
                            joinedAfterSeq = member.joinedAfterSeq,
                            joinedAt = member.joinedAt.takeIf { it > 0L } ?: createdAt,
                            position = position
                        )
                    }
                )
                if (group.lines.isNotEmpty()) {
                    dao.insertLines(
                        group.lines.map { line ->
                            GroupLineEntity(
                                id = line.id.trim(),
                                seq = line.seq,
                                roomId = roomId,
                                userId = owner,
                                senderId = line.senderId?.trim()?.takeIf { it.isNotEmpty() },
                                senderName = line.senderName.trim()
                                    .ifBlank { if (line.senderId == null) "用户" else "成员" },
                                text = line.text,
                                createdAt = line.createdAt,
                                remembered = line.remembered
                            )
                        }
                    )
                }
                imported++
            }
            imported
        }
    }

    private fun requireOwner(userId: String): String {
        val owner = userId.trim()
        require(owner.isNotEmpty()) { "用户标识无效" }
        return owner
    }

    private fun GroupLineEntity.toDomain() = GroupLine(
        id = id,
        senderId = senderId,
        senderName = senderName,
        text = text,
        createdAt = createdAt,
        remembered = remembered
    )

    private fun truncate(text: String, max: Int): String {
        if (max <= 0) return ""
        if (text.length <= max) return text
        if (max == 1) return "…"
        var end = max - 1
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end) + "…"
    }
}
