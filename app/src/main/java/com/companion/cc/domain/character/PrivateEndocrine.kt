package com.companion.cc.domain.character

import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

enum class EndocrineMode { OFF, CYCLIC, DIURNAL }

/** Opt-in fictional indices. Only the supplied local calendar and rhythm drive the projection. */
internal object PrivateEndocrine {
    private const val CYCLE_DAYS = 28

    // A narrative timer for a confirmed fictional event, not a prolactin assay or a refractory-period prediction.
    fun recoveryMetric(recordedAt: Long?, now: Long): BodyMetric? {
        if (recordedAt == null || recordedAt < 0 || now < recordedAt) return null
        val window = 60 * 60_000L
        val elapsed = now - recordedAt
        if (elapsed >= window) return null
        val remaining = 1.0 - elapsed.toDouble() / window
        val cause = if (elapsed < window / 2) "短时恢复中" else "正在回到基线"
        return BodyMetric("私密恢复", "高潮后恢复负荷", (remaining * 100).roundToInt().coerceIn(1, 100),
            "$cause。按手动记录的虚构事件递减，不代表实测激素或意愿。")
    }

    fun metrics(
        mode: EndocrineMode,
        anchorDay: Long,
        now: ZonedDateTime,
        rhythm: CompanionRhythm
    ): List<BodyMetric> {
        val today = now.toLocalDate().toEpochDay()
        if (anchorDay !in LocalDate.MIN.toEpochDay()..today) return emptyList()
        return when (mode) {
            EndocrineMode.OFF -> emptyList()
            EndocrineMode.CYCLIC -> cyclic(1 + ((today - anchorDay) % CYCLE_DAYS).toInt())
            EndocrineMode.DIURNAL -> diurnal(now, rhythm)
        }
    }

    private fun cyclic(day: Int): List<BodyMetric> {
        // Rounded pulses wrap around day 28, so the early FSH rise also spans the cycle boundary.
        fun pulse(center: Int, radius: Double): Double {
            val distance = abs(day - center)
            val phase = minOf(distance, CYCLE_DAYS - distance) / radius
            return if (phase >= 1.0) 0.0 else (1 + cos(PI * phase)) / 2
        }

        val why = "虚构周期第${day}天"
        return listOf(
            metric("雌二醇", 18 + 64 * pulse(12, 8.0) + 34 * pulse(21, 6.0), "$why，按一高一低两个波峰模拟"),
            metric("孕酮", 10 + 68 * pulse(21, 8.0), "$why，按后半段的宽峰模拟"),
            metric("LH", 14 + 72 * pulse(14, 2.0), "$why，促黄体生成素在周期中段短暂升高"),
            metric("FSH", 20 + 18 * pulse(3, 6.0) + 26 * pulse(14, 3.0), "$why，促卵泡激素在初段和中段有小幅起伏")
        )
    }

    private fun diurnal(now: ZonedDateTime, rhythm: CompanionRhythm): List<BodyMetric> {
        val wake = rhythm.wakeHour.toDouble()
        val sleep = rhythm.sleepHour.toDouble()
        if (wake !in 0.0..<24.0 || sleep !in 0.0..<24.0 || wake == sleep) return emptyList()

        val hour = now.toLocalTime().toSecondOfDay() / 3600.0
        val elapsed = (hour - wake + 24) % 24
        val awakeSpan = (sleep - wake + 24) % 24
        val awake = elapsed < awakeSpan
        // One half-wave per interval, including shifts that cross local midnight.
        val phase = if (awake) elapsed / awakeSpan else 1 + (elapsed - awakeSpan) / (24 - awakeSpan)
        val why = if (awake) "按角色作息模拟，起床后逐渐回落" else "按角色作息模拟，休息时段逐渐回升"
        return listOf(metric("睾酮", 50 + 24 * cos(PI * phase), why))
    }

    private fun metric(label: String, value: Double, cause: String) =
        BodyMetric("私密激素", label, value.roundToInt().coerceIn(0, 100), cause)
}
