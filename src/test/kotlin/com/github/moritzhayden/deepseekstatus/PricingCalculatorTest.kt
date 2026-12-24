package com.github.moritzhayden.deepseekstatus

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class PricingCalculatorTest {
    private fun snapshot(instant: String, cache: HolidayCache = FakeHolidayCache()): PricingSnapshot {
        val provider = ChineseHolidayProvider(cache)
        return DeepSeekPricingCalculator(provider).calculate(Instant.parse(instant))
    }

    @Test
    fun `off-peak transitions to peak at 0100 UTC on a weekday`() {
        val before = snapshot("2026-01-05T00:59:59Z")
        assertEquals(RatePeriod.OFF_PEAK, before.period)
        assertEquals(RateReason.OFF_PEAK_WINDOW, before.reason)
        assertEquals(RatePeriod.PEAK, before.nextPeriod)
        assertEquals(Instant.parse("2026-01-05T01:00:00Z"), before.nextTransition)
        assertEquals(0, BigDecimal("0.5").compareTo(before.multiplier))

        val at = snapshot("2026-01-05T01:00:00Z")
        assertEquals(RatePeriod.PEAK, at.period)
        assertEquals(RateReason.PEAK_WINDOW, at.reason)
        assertEquals(RatePeriod.OFF_PEAK, at.nextPeriod)
        assertEquals(Instant.parse("2026-01-05T04:00:00Z"), at.nextTransition)
    }

    @Test
    fun `peak transitions to off-peak at 0400 UTC`() {
        val before = snapshot("2026-01-05T03:59:59Z")
        assertEquals(RatePeriod.PEAK, before.period)
        assertEquals(Instant.parse("2026-01-05T04:00:00Z"), before.nextTransition)

        val at = snapshot("2026-01-05T04:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, at.period)
        assertEquals(RateReason.OFF_PEAK_WINDOW, at.reason)
        assertEquals(RatePeriod.PEAK, at.nextPeriod)
        assertEquals(Instant.parse("2026-01-05T06:00:00Z"), at.nextTransition)
    }

    @Test
    fun `off-peak transitions to peak at 0600 UTC`() {
        val before = snapshot("2026-01-05T05:59:59Z")
        assertEquals(RatePeriod.OFF_PEAK, before.period)
        assertEquals(Instant.parse("2026-01-05T06:00:00Z"), before.nextTransition)

        val at = snapshot("2026-01-05T06:00:00Z")
        assertEquals(RatePeriod.PEAK, at.period)
        assertEquals(RateReason.PEAK_WINDOW, at.reason)
        assertEquals(Instant.parse("2026-01-05T10:00:00Z"), at.nextTransition)
    }

    @Test
    fun `peak transitions to off-peak at 1000 UTC`() {
        val before = snapshot("2026-01-05T09:59:59Z")
        assertEquals(RatePeriod.PEAK, before.period)
        assertEquals(Instant.parse("2026-01-05T10:00:00Z"), before.nextTransition)

        val at = snapshot("2026-01-05T10:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, at.period)
        assertEquals(RateReason.OFF_PEAK_WINDOW, at.reason)
        assertEquals(RatePeriod.PEAK, at.nextPeriod)
        assertEquals(Instant.parse("2026-01-06T01:00:00Z"), at.nextTransition)
    }

    @Test
    fun `weekend is off-peak all day and rolls over to Monday peak`() {
        val saturdayPeakHours = snapshot("2026-01-10T02:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, saturdayPeakHours.period)
        assertEquals(RateReason.WEEKEND, saturdayPeakHours.reason)
        assertEquals(RatePeriod.PEAK, saturdayPeakHours.nextPeriod)
        assertEquals(Instant.parse("2026-01-12T01:00:00Z"), saturdayPeakHours.nextTransition)

        val sundayNight = snapshot("2026-01-11T23:30:00Z")
        assertEquals(RatePeriod.OFF_PEAK, sundayNight.period)
        assertEquals(RateReason.WEEKEND, sundayNight.reason)
        assertEquals(Instant.parse("2026-01-12T01:00:00Z"), sundayNight.nextTransition)
    }

    @Test
    fun `Friday off-peak rolls over the weekend to Monday peak`() {
        val fridayAfterWindow = snapshot("2026-01-09T10:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, fridayAfterWindow.period)
        assertEquals(RateReason.OFF_PEAK_WINDOW, fridayAfterWindow.reason)
        assertEquals(Instant.parse("2026-01-12T01:00:00Z"), fridayAfterWindow.nextTransition)
    }

    @Test
    fun `lunar fallback Chinese holiday overrides weekday peak window`() {
        val snapshot = snapshot("2026-02-17T02:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, snapshot.period)
        assertEquals(RateReason.CHINESE_HOLIDAY, snapshot.reason)
        assertEquals("Lunar New Year's Day", snapshot.holidayName)
        assertEquals(HolidaySource.LUNAR_FALLBACK, snapshot.holidaySource)
        assertEquals(RatePeriod.PEAK, snapshot.nextPeriod)
        // Feb 17-19 are fallback Lunar New Year holidays; peak resumes Friday Feb 20.
        assertEquals(Instant.parse("2026-02-20T01:00:00Z"), snapshot.nextTransition)
    }

    @Test
    fun `official cached holiday data overrides fallback rules`() {
        val cache = FakeHolidayCache()
        cache.put(
            CachedHolidayYear(
                year = 2026,
                holidays = mapOf(LocalDate.of(2026, 1, 5) to "Test Holiday"),
                fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
            )
        )

        val holiday = snapshot("2026-01-05T02:00:00Z", cache)
        assertEquals(RatePeriod.OFF_PEAK, holiday.period)
        assertEquals(RateReason.CHINESE_HOLIDAY, holiday.reason)
        assertEquals("Test Holiday", holiday.holidayName)
        assertEquals(HolidaySource.OFFICIAL, holiday.holidaySource)
        assertEquals(RatePeriod.PEAK, holiday.nextPeriod)
        assertEquals(Instant.parse("2026-01-06T01:00:00Z"), holiday.nextTransition)

        // Official 2026 data exists, so the fallback Lunar New Year date is not applied.
        val cny = snapshot("2026-02-17T02:00:00Z", cache)
        assertEquals(RatePeriod.PEAK, cny.period)
        assertEquals(RateReason.PEAK_WINDOW, cny.reason)
        assertNull(cny.holidayName)
    }

    @Test
    fun `holiday is evaluated on the Shanghai calendar date`() {
        val cache = FakeHolidayCache()
        cache.put(
            CachedHolidayYear(
                year = 2026,
                holidays = mapOf(LocalDate.of(2026, 1, 5) to "Test Holiday"),
                fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
            )
        )
        // 2026-01-04T16:00Z is Monday 2026-01-05 00:00 in Shanghai.
        val snapshot = snapshot("2026-01-04T16:00:00Z", cache)
        assertEquals(RatePeriod.OFF_PEAK, snapshot.period)
        assertEquals(RateReason.CHINESE_HOLIDAY, snapshot.reason)
        assertEquals("Test Holiday", snapshot.holidayName)
    }

    @Test
    fun `token rate catalog matches DeepSeek pricing`() {
        assertEquals(BigDecimal("0.30"), DeepSeekPricingCatalog.flash.peak.inputCacheMiss)
        assertEquals(BigDecimal("0.006"), DeepSeekPricingCatalog.flash.peak.inputCacheHit)
        assertEquals(BigDecimal("1.20"), DeepSeekPricingCatalog.flash.peak.output)
        assertEquals(BigDecimal("0.15"), DeepSeekPricingCatalog.flash.offPeak.inputCacheMiss)
        assertEquals(BigDecimal("0.003"), DeepSeekPricingCatalog.flash.offPeak.inputCacheHit)
        assertEquals(BigDecimal("0.60"), DeepSeekPricingCatalog.flash.offPeak.output)

        assertEquals(BigDecimal("1.32"), DeepSeekPricingCatalog.pro.peak.inputCacheMiss)
        assertEquals(BigDecimal("0.044"), DeepSeekPricingCatalog.pro.peak.inputCacheHit)
        assertEquals(BigDecimal("3.96"), DeepSeekPricingCatalog.pro.peak.output)
        assertEquals(BigDecimal("0.66"), DeepSeekPricingCatalog.pro.offPeak.inputCacheMiss)
        assertEquals(BigDecimal("0.022"), DeepSeekPricingCatalog.pro.offPeak.inputCacheHit)
        assertEquals(BigDecimal("1.98"), DeepSeekPricingCatalog.pro.offPeak.output)

        val peak = snapshot("2026-01-05T02:00:00Z")
        assertEquals(RatePeriod.PEAK, peak.period)
        assertEquals(BigDecimal("1.20"), peak.models.first { it.id == "deepseek-flash" }.ratesFor(peak.period).output)

        val offPeak = snapshot("2026-01-05T04:00:00Z")
        assertEquals(RatePeriod.OFF_PEAK, offPeak.period)
        assertEquals(BigDecimal("0.60"), offPeak.models.first { it.id == "deepseek-flash" }.ratesFor(offPeak.period).output)
    }
}
