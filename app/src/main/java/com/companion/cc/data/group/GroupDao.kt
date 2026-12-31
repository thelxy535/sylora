package com.companion.cc.data.group

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

data class OwnActivityLine(val roomId: String, val createdAt: Long, val seq: Long, val text: String)

@Dao
interface GroupDao {

    @Query(
        """
        SELECT r.id AS id, r.name AS name, r.mode AS mode, r.updatedAt AS updatedAt,
               m.characterId AS memberId, r.autonomous AS autonomous
        FROM group_rooms AS r
        LEFT JOIN group_members AS m ON m.roomId = r.id AND m.userId = r.userId
        WHERE r.userId = :userId
        ORDER BY r.updatedAt DESC, r.id ASC, m.position ASC
        """
    )
    fun observeRoomRows(userId: String): Flow<List<GroupRoomRow>>

    @Query("SELECT * FROM group_rooms WHERE userId = :userId ORDER BY updatedAt DESC, id ASC")
    suspend fun roomsOnce(userId: String): List<GroupRoomEntity>

    @Query("SELECT * FROM group_rooms WHERE userId = :userId AND id = :roomId LIMIT 1")
    suspend fun findRoom(userId: String, roomId: String): GroupRoomEntity?

    @Query("UPDATE group_rooms SET autonomous = :enabled, autoToken = '' " +
        "WHERE userId = :owner AND id = :room AND mode = 'CHAT'")
    suspend fun setAutonomous(owner: String, room: String, enabled: Boolean): Int

    @Query("SELECT * FROM group_rooms WHERE userId = :owner AND mode = 'CHAT' AND autonomous = 1 " +
        "ORDER BY autoAttemptAt, updatedAt DESC, id")
    suspend fun autonomousRooms(owner: String): List<GroupRoomEntity>

    @Query("UPDATE group_rooms SET autoDay = :day, autoAttempts = :attempts, autoAttemptAt = :now, " +
        "autoToken = :token WHERE userId = :owner AND id = :room AND autonomous = 1 AND mode = 'CHAT'")
    suspend fun reserve(owner: String, room: String, day: Long, attempts: Int, now: Long, token: String): Int

    /** Owner-agnostic lookup used only to reject cross-account backup collisions. */
    @Query("SELECT * FROM group_rooms WHERE id = :roomId LIMIT 1")
    suspend fun findRoomAnyOwner(roomId: String): GroupRoomEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRoom(room: GroupRoomEntity)

    @Query(
        "UPDATE group_rooms SET name = :name, mode = :mode, updatedAt = :updatedAt, autoToken = '' " +
            "WHERE userId = :userId AND id = :roomId"
    )
    suspend fun updateRoom(userId: String, roomId: String, name: String, mode: String, updatedAt: Long): Int

    @Query("UPDATE group_rooms SET updatedAt = :updatedAt, autoToken = '' WHERE userId = :userId AND id = :roomId")
    suspend fun touchRoom(userId: String, roomId: String, updatedAt: Long): Int

    @Query("DELETE FROM group_rooms WHERE userId = :userId AND id = :roomId")
    suspend fun deleteRoom(userId: String, roomId: String): Int

    @Query(
        "SELECT * FROM group_members WHERE userId = :userId AND roomId = :roomId " +
            "ORDER BY position ASC, characterId ASC"
    )
    suspend fun members(userId: String, roomId: String): List<GroupMemberEntity>

    @Query(
        "SELECT * FROM group_members WHERE userId = :userId AND roomId = :roomId " +
            "AND characterId = :characterId LIMIT 1"
    )
    suspend fun member(userId: String, roomId: String, characterId: String): GroupMemberEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMembers(members: List<GroupMemberEntity>)

    @Query("DELETE FROM group_members WHERE userId = :userId AND roomId = :roomId")
    suspend fun deleteMembers(userId: String, roomId: String): Int

    @Query("DELETE FROM group_members WHERE userId = :userId AND characterId = :characterId")
    suspend fun deleteMembershipsByCharacter(userId: String, characterId: String): Int

    @Query("SELECT * FROM group_lines WHERE userId = :userId AND roomId = :roomId ORDER BY seq ASC")
    suspend fun allLines(userId: String, roomId: String): List<GroupLineEntity>

    @Query(
        """
        SELECT l.* FROM group_lines AS l
        INNER JOIN group_rooms AS r ON r.id = l.roomId AND r.userId = l.userId
        WHERE l.userId = :userId AND l.roomId = :roomId
        ORDER BY l.seq DESC
        LIMIT :limit
        """
    )
    fun observeLatestLines(userId: String, roomId: String, limit: Int): Flow<List<GroupLineEntity>>

    @Query(
        """
        SELECT l.* FROM group_lines AS l
        INNER JOIN group_rooms AS r ON r.id = l.roomId AND r.userId = l.userId
        WHERE l.userId = :userId AND l.roomId = :roomId
          AND l.seq > :afterSeq AND l.remembered = 1
          AND (:asOf IS NULL OR l.createdAt BETWEEN 0 AND :asOf)
        ORDER BY l.seq DESC
        LIMIT :limit
        """
    )
    suspend fun visibleRememberedLines(
        userId: String,
        roomId: String,
        afterSeq: Long,
        limit: Int,
        asOf: Long?
    ): List<GroupLineEntity>

    @Query(
        """
        SELECT l.* FROM group_lines AS l
        INNER JOIN group_rooms AS r ON r.id = l.roomId AND r.userId = l.userId
        WHERE l.userId = :userId AND l.roomId = :roomId
          AND l.seq > :afterSeq
          AND (:asOf IS NULL OR l.createdAt BETWEEN 0 AND :asOf)
        ORDER BY l.seq DESC
        LIMIT :limit
        """
    )
    suspend fun visibleRecentLines(
        userId: String,
        roomId: String,
        afterSeq: Long,
        limit: Int,
        asOf: Long? = null
    ): List<GroupLineEntity>

    @Query("""
        SELECT MAX(createdAt) FROM group_lines
        WHERE userId = :owner AND roomId = :room AND senderId = :speaker
          AND seq > :afterSeq AND createdAt BETWEEN 1 AND :now
    """)
    suspend fun lastVisibleSpeech(owner: String, room: String, speaker: String, afterSeq: Long, now: Long): Long?

    // Keyset pages in conversation order. Keep seq gaps (e.g. a user interrupting a reply).
    @Query("""
        SELECT l.seq, l.senderId, l.senderName, substr(l.text, 1, 128) AS opening, l.createdAt
        FROM group_lines l JOIN group_members m ON m.userId = l.userId AND m.roomId = l.roomId
          AND m.characterId = l.senderId
        WHERE l.userId = :owner AND l.roomId = :room AND l.seq > :afterSeq
          AND l.seq > m.joinedAfterSeq AND l.createdAt BETWEEN 1 AND :now
        ORDER BY l.seq ASC LIMIT :limit
    """)
    suspend fun peerOpenings(owner: String, room: String, afterSeq: Long, now: Long, limit: Int): List<PeerOpening>

    @RawQuery
    suspend fun topicMatches(query: SupportSQLiteQuery): List<GroupLineEntity>

    // Only immediate neighbours of the bounded anchor/match set, from current speakers.
    @Query("SELECT * FROM group_lines WHERE userId = :owner AND roomId = :room AND seq IN (:seqs) " +
        "AND seq > :afterSeq AND seq < :beforeSeq AND createdAt BETWEEN 1 AND :now AND remembered = 0 " +
        "AND (senderId IS NULL OR EXISTS (SELECT 1 FROM group_members m WHERE m.userId = :owner " +
        "AND m.roomId = :room AND m.characterId = group_lines.senderId))")
    suspend fun recallNeighbours(owner: String, room: String, seqs: List<Long>, afterSeq: Long,
                                 beforeSeq: Long, now: Long): List<GroupLineEntity>

    @Query("""
        SELECT EXISTS(SELECT 1 FROM group_lines l JOIN group_members m
            ON m.userId = l.userId AND m.roomId = l.roomId
            WHERE l.id = :sourceId AND l.userId = :owner AND l.roomId = :room
              AND m.characterId = :speaker AND l.seq > m.joinedAfterSeq)
    """)
    suspend fun canSeeReplySource(owner: String, room: String, speaker: String, sourceId: String): Boolean

    // A deleted author's last message may have been the join boundary for another member.
    @Query("""
        SELECT MAX(
            COALESCE((SELECT MAX(seq) FROM group_lines WHERE userId = :userId AND roomId = :roomId), 0),
            COALESCE((SELECT MAX(joinedAfterSeq) FROM group_members WHERE userId = :userId AND roomId = :roomId), 0)
        )
    """)
    suspend fun maxSeq(userId: String, roomId: String): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLine(line: GroupLineEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLines(lines: List<GroupLineEntity>)

    @Query(
        "UPDATE group_lines SET remembered = :remembered " +
            "WHERE userId = :userId AND roomId = :roomId AND id = :lineId"
    )
    suspend fun setRemembered(userId: String, roomId: String, lineId: String, remembered: Boolean): Int

    @Query("DELETE FROM group_lines WHERE userId = :userId AND roomId = :roomId")
    suspend fun deleteLines(userId: String, roomId: String): Int

    @Query("DELETE FROM group_lines WHERE userId = :userId AND senderId = :senderId")
    suspend fun deleteLinesBySender(userId: String, senderId: String): Int

    @Query("""
        SELECT l.roomId, l.createdAt, l.seq, l.text FROM group_members AS m
        INNER JOIN group_rooms AS r ON r.id = m.roomId AND r.userId = m.userId
        INNER JOIN group_lines AS l ON l.roomId = m.roomId AND l.userId = m.userId
        WHERE m.userId = :userId AND m.characterId = :characterId AND r.mode = 'CHAT'
          AND (:roomId IS NULL OR m.roomId = :roomId)
          AND l.senderId = m.characterId AND l.seq > m.joinedAfterSeq
          AND l.createdAt > :since AND l.createdAt <= :now
          AND (l.createdAt > :afterTime OR (l.createdAt = :afterTime AND
               (l.seq > :afterSeq OR (l.seq = :afterSeq AND l.roomId > :afterRoom))))
        ORDER BY l.createdAt, l.seq, l.roomId LIMIT :limit
    """)
    suspend fun recentOwnLines(
        userId: String, characterId: String, since: Long, now: Long,
        afterTime: Long, afterSeq: Long, afterRoom: String, limit: Int, roomId: String?
    ): List<OwnActivityLine>

    @Query(
        """
        SELECT l.id AS lineId, r.id AS roomId, r.name AS roomName, l.senderId AS senderId,
               l.senderName AS senderName, l.text AS text, l.createdAt AS createdAt
        FROM group_lines AS l
        INNER JOIN group_rooms AS r ON r.id = l.roomId AND r.userId = l.userId
        INNER JOIN group_members AS m
            ON m.roomId = r.id AND m.userId = r.userId AND m.characterId = :characterId
        WHERE r.userId = :userId AND r.mode = :mode AND l.remembered = 1
          AND l.seq > m.joinedAfterSeq AND l.createdAt BETWEEN 0 AND :now
        ORDER BY l.createdAt DESC, l.seq DESC, l.id DESC
        LIMIT :limit
        """
    )
    suspend fun privateMemoryRows(
        userId: String,
        characterId: String,
        mode: String,
        now: Long,
        limit: Int
    ): List<GroupPrivateMemoryRow>
}
