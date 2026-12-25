package com.companion.cc.domain.message

import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.domain.memory.MemoryScopeKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** Only a category leaves the local evidence check. Never put the record itself on a lock screen. */
internal data class ConfirmedOccasion(val nodeId: String, val topic: String) {
    fun encouragement(characterId: String): String = when (characterId) {
        "muse" -> "关于那场${topic}，想说一句，照自己的节奏就好。"
        "xiaocan" -> "给那场${topic}留一小份打气，愿今天顺顺当当！"
        else -> "想到之前提过的${topic}，希望一切顺利。"
    }

    companion object {
        private val datedPlan = Regex(
            "^(?:我|用户)(今天|明天|后天|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}月\\d{1,2}日)" +
                "(?:上午|下午|晚上|早上)?(?:有一场|要参加|要去|要|有|参加|去|准备参加)(面试|考试|比赛|答辩|演出|演讲)[。！! ]*$"
        )

        internal fun topicOn(text: String, sourceDate: LocalDate, today: LocalDate): String? {
            val match = datedPlan.matchEntire(text.trim()) ?: return null
            val (date, topic) = match.destructured
            val due = when (date) {
                "今天" -> sourceDate
                "明天" -> sourceDate.plusDays(1)
                "后天" -> sourceDate.plusDays(2)
                today.toString(), "${today.monthValue}月${today.dayOfMonth}日" -> today
                else -> return null
            }
            return topic.takeIf { due == today && !sourceDate.isAfter(today) && sourceDate >= today.minusDays(30) }
        }

        suspend fun find(db: AppDatabase, user: String, character: String, now: ZonedDateTime): ConfirmedOccasion? {
            val scope = MemoryScopeKey.forCharacter(user, character)
            val timestamp = now.toInstant().toEpochMilli()
            val today = now.toLocalDate()
            for (kind in listOf("event", "fact")) {
                for (node in db.memoryNodeDao().findActiveByKind(scope, kind, timestamp, 12)) {
                    if (!datedPlan.matches(node.content.trim()) || !db.confirmedByUser(node, scope, timestamp)) continue
                    // Relative dates belong to the original utterance, never to review/restore time.
                    val evidence = db.memoryEvidenceDao().findForNodeInScope(scope, node.id).singleOrNull() ?: continue
                    val source = db.memorySourceDao().findByIdForScope(scope, evidence.sourceId) ?: continue
                    if (source.sourceType != "message" || source.occurredAt > timestamp ||
                        !source.contentSnapshot.startsWith("user: ") ||
                        source.contentSnapshot.removePrefix("user: ").trim() != node.content.trim()) continue
                    val sourceDate = Instant.ofEpochMilli(source.occurredAt).atZone(now.zone).toLocalDate()
                    val topic = topicOn(node.content, sourceDate, today) ?: continue
                    return ConfirmedOccasion(node.id, topic)
                }
            }
            return null
        }
    }
}

/** Recheck current status and authorship: auto-captured, superseded and suppressed nodes are not consent. */
internal suspend fun AppDatabase.confirmedByUser(node: MemoryNodeEntity, scope: String, now: Long): Boolean {
    if (node.scopeKey != scope || node.status != "active" || node.subjectRole != "user" ||
        node.validFrom > now || (node.validUntil ?: Long.MAX_VALUE) <= now) return false
    val version = memoryVersionDao().findForNodeInScope(scope, node.id).firstOrNull() ?: return false
    return version.version == node.currentVersion && version.actor == "user" && version.content == node.content
}
