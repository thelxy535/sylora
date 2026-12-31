package com.companion.cc.domain.schedule

import com.companion.cc.data.local.entity.ScheduleEntity
import kotlinx.coroutines.CancellationException

enum class ScheduleWorkResult { SUCCESS, RETRY }
enum class ScheduleDelivery { SENT, DEFER, MISSED, INVALIDATED }

/** Apply only in the transaction that validated the due row and inserted the message. */
internal fun ScheduleEntity.afterDelivery(delivery: ScheduleDelivery, now: Long): ScheduleEntity? {
    if (delivery == ScheduleDelivery.DEFER || delivery == ScheduleDelivery.INVALIDATED) return null
    val status = when {
        recurrence == "DAILY" -> "ACTIVE"
        delivery == ScheduleDelivery.MISSED -> "MISSED"
        // Sending the reminder is observable; carrying out the promise is not.
        prompt.startsWith("【承诺】") -> "REMINDED"
        else -> "COMPLETED"
    }
    val next = if (recurrence == "DAILY") maxOf(nextRunAt, now) + 86_400_000L else nextRunAt
    return copy(status = status, nextRunAt = next, updatedAt = now)
}

class ScheduleWorkRunner(
    private val loadDue: suspend (Long) -> List<ScheduleEntity>,
    private val execute: suspend (ScheduleEntity) -> ScheduleDelivery
) {
    suspend fun run(now: Long): ScheduleWorkResult = try {
        var retry = false
        for (schedule in loadDue(now)) {
            if (execute(schedule) == ScheduleDelivery.DEFER) retry = true
        }
        if (retry) ScheduleWorkResult.RETRY else ScheduleWorkResult.SUCCESS
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        ScheduleWorkResult.RETRY
    }
}
