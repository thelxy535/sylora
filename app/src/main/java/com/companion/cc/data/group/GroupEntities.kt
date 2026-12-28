package com.companion.cc.data.group

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "group_rooms",
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class GroupRoomEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val mode: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val autonomous: Boolean = false,
    @ColumnInfo(defaultValue = "-1") val autoDay: Long = -1,
    @ColumnInfo(defaultValue = "0") val autoAttempts: Int = 0,
    @ColumnInfo(defaultValue = "0") val autoAttemptAt: Long = 0,
    @ColumnInfo(defaultValue = "''") val autoToken: String = ""
)

@Entity(
    tableName = "group_members",
    primaryKeys = ["roomId", "characterId"],
    indices = [
        Index(value = ["userId", "characterId"]),
        Index(value = ["userId", "roomId"])
    ]
)
data class GroupMemberEntity(
    val roomId: String,
    val userId: String,
    val characterId: String,
    /** Last line seq already in the room when this member was added; lines at or below are hidden. */
    val joinedAfterSeq: Long,
    val joinedAt: Long,
    val position: Int
)

@Entity(
    tableName = "group_lines",
    indices = [
        Index(value = ["roomId", "seq"], unique = true),
        Index(value = ["userId", "roomId", "seq"]),
        Index(value = ["userId", "roomId", "remembered"])
    ]
)
data class GroupLineEntity(
    @PrimaryKey val id: String,
    /** Per-room monotonic sequence, old to new. */
    val seq: Long,
    val roomId: String,
    val userId: String,
    /** null means the account owner (user). */
    val senderId: String?,
    val senderName: String,
    val text: String,
    val createdAt: Long,
    val remembered: Boolean
)

data class GroupRoomRow(
    val id: String,
    val name: String,
    val mode: String,
    val updatedAt: Long,
    val memberId: String?,
    val autonomous: Boolean = false
)

data class GroupPrivateMemoryRow(
    val lineId: String,
    val roomId: String,
    val roomName: String,
    val senderId: String?,
    val senderName: String,
    val text: String,
    val createdAt: Long
)
