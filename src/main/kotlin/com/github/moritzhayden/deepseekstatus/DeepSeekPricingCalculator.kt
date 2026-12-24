package com.github.moritzhayden.deepseekstatus

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant

class DeepSeekPricingCalculator(
    private val holidayProvider: ChineseHolidayProvider,
    private val clock: () -> Instant = { Instant.now() }
) {
    private data class Evaluation(
        val period: RatePeriod,
        val reason: RateReason,
        val holidayName: String?,
        val holidaySource: HolidaySource?
    )

    fun calculate(now: Instant = clock()): PricingSnapshot {
        val current = evaluate(now)
        val transition = findNextTransition(now, current.period)
        return PricingSnapshot(
            instant = now,
            period = current.period,
            reason = current.reason,
            holidayName = current.holidayName,
            holidaySource = current.holidaySource,
            nextPeriod = transition.period,
            nextTransition = transition.instant,
            multiplier = current.period.multiplier,
            models = DeepSeekPricingCatalog.models
        )
    }

    private data class Transition(val instant: Instant, val period: RatePeriod)

    private fun findNextTransition(now: Instant, currentPeriod: RatePeriod): Transition {
        if (currentPeriod == RatePeriod.PEAK) {
            val utc = now.atOffset(DeepSeekTime.UTC)
            val secondOfDay = utc.toLocalTime().toSecondOfDay()
            val endSecond = if (secondOfDay < 4 * 3600) 4 * 3600 else 10 * 3600
            val boundary = utc.toLocalDate()
                .atStartOfDay()
                .plusSeconds(endSecond.toLong())
                .toInstant(DeepSeekTime.UTC)
            return Transition(boundary, RatePeriod.OFF_PEAK)
        }

        // Off-peak -> the next peak can only start at 01:00 or 06:00 UTC on a
        // non-holiday weekday.
        val utcNow = now.atOffset(DeepSeekTime.UTC)
        var date = utcNow.toLocalDate()
        for (dayOffset in 0..20) {
            for (hour in intArrayOf(1, 6)) {
                val candidate = date.atStartOfDay()
                    .plusHours(hour.toLong())
                    .toInstant(DeepSeekTime.UTC)
                if (!candidate.isAfter(now)) continue
                if (evaluate(candidate).period == RatePeriod.PEAK) {
                    return Transition(candidate, RatePeriod.PEAK)
                }
            }
            date = date.plusDays(1)
        }
        return Transition(now.plus(Duration.ofDays(1)), opposite(currentPeriod))
    }

    private fun opposite(period: RatePeriod): RatePeriod =
        if (period == RatePeriod.PEAK) RatePeriod.OFF_PEAK else RatePeriod.PEAK

    private fun evaluate(now: Instant): Evaluation {
        val shanghaiDate = now.atOffset(DeepSeekTime.SHANGHAI_OFFSET).toLocalDate()
        val holiday = holidayProvider.holidayFor(shanghaiDate)
        if (holiday != null) {
            return Evaluation(
                period = RatePeriod.OFF_PEAK,
                reason = RateReason.CHINESE_HOLIDAY,
                holidayName = holiday.name,
                holidaySource = holiday.source
            )
        }

        val utc = now.atOffset(DeepSeekTime.UTC)
        val dayOfWeek = utc.dayOfWeek
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return Evaluation(
                period = RatePeriod.OFF_PEAK,
                reason = RateReason.WEEKEND,
                holidayName = null,
                holidaySource = null
            )
        }

        val secondOfDay = utc.toLocalTime().toSecondOfDay()
        val inFirstWindow = secondOfDay >= 1 * 3600 && secondOfDay < 4 * 3600
        val inSecondWindow = secondOfDay >= 6 * 3600 && secondOfDay < 10 * 3600
        return if (inFirstWindow || inSecondWindow) {
            Evaluation(
                period = RatePeriod.PEAK,
                reason = RateReason.PEAK_WINDOW,
                holidayName = null,
                holidaySource = null
            )
        } else {
            Evaluation(
                period = RatePeriod.OFF_PEAK,
                reason = RateReason.OFF_PEAK_WINDOW,
                holidayName = null,
                holidaySource = null
            )
        }
    }
}
