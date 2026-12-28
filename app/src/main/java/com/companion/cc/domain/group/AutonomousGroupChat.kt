package com.companion.cc.domain.group

import androidx.room.withTransaction
import com.companion.cc.data.character.PhysiologyHistory
import com.companion.cc.data.group.GroupRoomEntity
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CompanionTimeline
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.publicRoutine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.message.ProactiveEngine
import com.companion.cc.domain.model.ChatCharacter
import java.time.Clock
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** One request at most per worker tick. Charge the attempt before streaming, even on silence or crash. */
class AutonomousGroupChat @Inject constructor(
    private val db: AppDatabase,
    private val store: GroupStore,
    private val catalog: CharacterCatalog,
    private val resolver: CharacterPromptResolver,
    private val responder: GroupResponder,
    private val identity: CurrentUserProvider,
    private val states: InnerStateRepository,
    private val settings: SettingsManager,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    private val dao get() = db.groupDao()

    private suspend fun allowed(owner: String, now: ZonedDateTime): Boolean {
        if (!settings.isNotificationEnabled() || identity.requireUserId() != owner) return false
        val (start, end) = settings.quietHours()
        return !ProactiveEngine.isInQuietHours(now.hour + now.minute / 60.0, start, end)
    }

    private suspend fun willing(owner: String, id: String, room: String, now: ZonedDateTime): Boolean {
        if (settings.isConversationMuted(owner, id)) return false
        val inner = states.load(owner, id)
        if (inner.contactPaused) return false
        val character = resolver.resolve(id)
        val life = character.publicRoutine()
        val window = CompanionTimeline.window(id, life, now.toLocalDateTime())
        if (window.resting || window.pending || life.rhythm.socialBattery < 0.2f) return false
        val recent = now.toInstant().toEpochMilli() - inner.lastInteractionAt in 0 until 4 * HOUR
        if (recent && (inner.energy < 0.25f || inner.socialBattery < 0.2f || inner.hesitation >= 0.9f)) return false
        return !PhysiologyHistory(db).groupSnapshot(owner, id, room, character.bodyProfile(""),
            now.toInstant().toEpochMilli(), now.zone).deferInitiative
    }

    private fun GroupRoomEntity.available(now: ZonedDateTime): Boolean {
        val ms = now.toInstant().toEpochMilli()
        val day = now.toLocalDate().toEpochDay()
        return autonomous && mode == "CHAT" && autoDay <= day && (autoDay != day || autoAttempts < 2) &&
            ms - updatedAt >= HOUR && (autoAttemptAt == 0L || ms - autoAttemptAt >= 3 * HOUR)
    }

    internal suspend fun poll() {
        val owner = identity.requireUserId()
        val now = ZonedDateTime.now(clock)
        if (owner.isBlank() || !allowed(owner, now)) return
        val day = now.toLocalDate().toEpochDay()
        for (row in dao.autonomousRooms(owner)) {
            if (!row.available(now)) continue
            val roster = dao.members(owner, row.id)
            if (roster.size !in GroupRules.MEMBERS_MIN..GroupRules.MEMBERS_MAX) continue
            val members = roster.mapNotNull { entry ->
                catalog.getCharacter(entry.characterId)?.takeIf { it.id == entry.characterId &&
                    (it !is ChatCharacter.Custom || it.userId == owner) }
            }
            if (members.size != roster.size) continue
            val names = members.associate { it.id to it.name }
            val room = GroupRoom(row.id, row.name, names.keys.toList(), GroupMode.CHAT, row.updatedAt, true)
            val last = dao.visibleRecentLines(owner, row.id, 0, 1).firstOrNull()
            // Do not simulate a user's answer or answer a pending user turn for them.
            if (last != null && last.senderId == null) continue
            val start = Math.floorMod(day + row.id.hashCode(), members.size.toLong()).toInt()
            for (offset in members.indices) {
                val speaker = members[(start + offset) % members.size]
                if (speaker.id == last?.senderId || !willing(owner, speaker.id, row.id, now)) continue
                val context = store.context(owner, row.id, speaker.id, names)
                if (context.activity != null || context.peerTies.values.any {
                        it == PeerTie.GIVE_SPACE || it == PeerTie.KEEP_DISTANCE
                    }) continue
                if (last != null && context.lines.lastOrNull()?.id != last.id) continue
                val model = settings.localModelIdFlow.first()
                val token = UUID.randomUUID().toString()
                val attempts = if (row.autoDay == day) row.autoAttempts + 1 else 1
                // Serialize only the reservation and commit, never a model call.
                suspend fun unchanged(expected: GroupRoomEntity) = dao.findRoom(owner, row.id) == expected &&
                    dao.members(owner, row.id) == roster && dao.visibleRecentLines(owner, row.id, 0, 1).firstOrNull() == last
                val at = clock.millis()
                val reserved = row.copy(autoToken = token, autoDay = day, autoAttempts = attempts, autoAttemptAt = at)
                if (!db.withTransaction {
                        unchanged(row) && dao.reserve(owner, row.id, day, attempts, at, token) == 1
                    }) return
                suspend fun valid(): Boolean {
                    val time = ZonedDateTime.now(clock)
                    return time.toLocalDate().toEpochDay() == day && allowed(owner, time) &&
                        model == settings.localModelIdFlow.first() && willing(owner, speaker.id, row.id, time) &&
                        members.all { catalog.getCharacter(it.id) == it } && dao.findRoom(owner, row.id) == reserved
                }
                if (!valid()) return
                val text = withTimeoutOrNull(90_000L) {
                    val out = StringBuilder()
                    responder.reply(owner, room, members, speaker, context.copy(spontaneous = true)).collect {
                        out.append(it)
                        check(out.length <= 512)
                    }
                    out.toString().trim()
                } ?: return
                if (text.isBlank() || text.contains("[SILENT]", ignoreCase = true) || '\n' in text ||
                    context.lines.any { it.text.trim() == text } || !valid()) return
                db.withTransaction {
                    currentCoroutineContext().ensureActive()
                    if (unchanged(reserved) && identity.requireUserId() == owner) {
                        store.append(owner, row.id, speaker.id, speaker.name, text)
                    }
                }
                return
            }
        }
    }

    private companion object { const val HOUR = 3_600_000L }
}
