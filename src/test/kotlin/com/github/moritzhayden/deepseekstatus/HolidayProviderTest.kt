package com.github.moritzhayden.deepseekstatus

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class HolidayProviderTest {
    @Test
    fun `lunar calendar converts known lunar new year dates`() {
        assertEquals(LocalDate.of(2026, 2, 17), LunarCalendar.lunarToSolar(2026, 1, 1))
        assertEquals(LocalDate.of(2027, 2, 6), LunarCalendar.lunarToSolar(2027, 1, 1))
        assertEquals(LocalDate.of(2030, 2, 3), LunarCalendar.lunarToSolar(2030, 1, 1))
        assertEquals(LocalDate.of(2026, 6, 19), LunarCalendar.lunarToSolar(2026, 5, 5))
        assertEquals(LocalDate.of(2026, 9, 25), LunarCalendar.lunarToSolar(2026, 8, 15))
    }

    @Test
    fun `qingming solar term date is deterministic`() {
        assertEquals(LocalDate.of(2024, 4, 4), QingmingCalculator.date(2024))
        assertEquals(LocalDate.of(2025, 4, 4), QingmingCalculator.date(2025))
        assertEquals(LocalDate.of(2026, 4, 5), QingmingCalculator.date(2026))
        assertEquals(LocalDate.of(2027, 4, 5), QingmingCalculator.date(2027))
        assertEquals(LocalDate.of(2028, 4, 4), QingmingCalculator.date(2028))
        assertEquals(LocalDate.of(2030, 4, 5), QingmingCalculator.date(2030))
    }

    @Test
    fun `fallback holidays cover fixed and lunar holidays for 2026`() {
        val provider = ChineseHolidayProvider(FakeHolidayCache())
        val holidays = provider.fallbackHolidaysFor(2026)

        assertEquals("New Year's Day", holidays[LocalDate.of(2026, 1, 1)])
        assertEquals("Lunar New Year's Eve", holidays[LocalDate.of(2026, 2, 16)])
        assertEquals("Lunar New Year's Day", holidays[LocalDate.of(2026, 2, 17)])
        assertNotNull(holidays[LocalDate.of(2026, 2, 18)])
        assertNotNull(holidays[LocalDate.of(2026, 2, 19)])
        assertEquals("Qingming Festival", holidays[LocalDate.of(2026, 4, 5)])
        assertEquals("Labour Day", holidays[LocalDate.of(2026, 5, 1)])
        assertEquals("Dragon Boat Festival", holidays[LocalDate.of(2026, 6, 19)])
        assertEquals("Mid-Autumn Festival", holidays[LocalDate.of(2026, 9, 25)])
        assertEquals("National Day", holidays[LocalDate.of(2026, 10, 1)])
        assertNotNull(holidays[LocalDate.of(2026, 10, 2)])
        assertNotNull(holidays[LocalDate.of(2026, 10, 3)])
    }

    @Test
    fun `fallback holidays cover 2027 and 2030 lunar new year dates`() {
        val provider = ChineseHolidayProvider(FakeHolidayCache())
        val holidays2027 = provider.fallbackHolidaysFor(2027)
        assertEquals("Lunar New Year's Eve", holidays2027[LocalDate.of(2027, 2, 5)])
        assertEquals("Lunar New Year's Day", holidays2027[LocalDate.of(2027, 2, 6)])
        assertEquals("Qingming Festival", holidays2027[LocalDate.of(2027, 4, 5)])

        val holidays2030 = provider.fallbackHolidaysFor(2030)
        assertEquals("Lunar New Year's Eve", holidays2030[LocalDate.of(2030, 2, 2)])
        assertEquals("Lunar New Year's Day", holidays2030[LocalDate.of(2030, 2, 3)])
        assertEquals("Qingming Festival", holidays2030[LocalDate.of(2030, 4, 5)])
    }

    @Test
    fun `holiday-cn parser reads object days and ignores makeup workdays`() {
        val json = """
            {
              "year": 2026,
              "papers": [],
              "days": [
                {"name": "New Year's Day", "date": "2026-01-01", "isOffDay": true},
                {"name": "New Year's Day", "date": "2026-01-02", "isOffDay": true},
                {"name": "Make-up Workday", "date": "2026-01-04", "isOffDay": false},
                {"name": "Spring Festival", "date": "2026-02-17", "isOffDay": true}
              ]
            }
        """.trimIndent()

        val holidays = HolidayJsonParser.parse(2026, json)
        assertEquals(3, holidays.size)
        assertEquals("New Year's Day", holidays[LocalDate.of(2026, 1, 1)])
        assertEquals("Spring Festival", holidays[LocalDate.of(2026, 2, 17)])
        assertFalse(holidays.containsKey(LocalDate.of(2026, 1, 4)))
    }

    @Test
    fun `holiday-cn parser supports top-level array form`() {
        val json = """[{"name":"Labour Day","date":"2026-05-01","isOffDay":true}]"""
        val holidays = HolidayJsonParser.parse(2026, json)
        assertEquals(mapOf(LocalDate.of(2026, 5, 1) to "Labour Day"), holidays)
    }

    @Test
    fun `holiday-cn parser rejects malformed input`() {
        assertThrows(IllegalArgumentException::class.java) {
            HolidayJsonParser.parse(2026, "not json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HolidayJsonParser.parse(2026, """{"year":2026}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HolidayJsonParser.parse(2026, """{"days":[{"name":"Bad Date","date":"nope","isOffDay":true}]}""")
        }
    }

    @Test
    fun `provider refreshes current year and prefetches next year in November`() = runBlocking {
        val cache = FakeHolidayCache()
        val fetchedYears = mutableListOf<Int>()
        val provider = ChineseHolidayProvider(
            cache = cache,
            fetcher = { year ->
                fetchedYears += year
                """
                {
                  "year": $year,
                  "days": [
                    {"name": "New Year's Day", "date": "$year-01-01", "isOffDay": true},
                    {"name": "Make-up Workday", "date": "$year-01-04", "isOffDay": false}
                  ]
                }
                """.trimIndent()
            }
        )
        val now = Instant.parse("2026-11-15T12:00:00Z")

        val first = provider.refreshIfNeeded(now)
        assertEquals(setOf(2026, 2027), first.updatedYears)
        assertEquals(listOf(2026, 2027), fetchedYears)
        val lookup = provider.holidayFor(LocalDate.of(2026, 1, 1))
        assertEquals(HolidayLookup("New Year's Day", HolidaySource.OFFICIAL), lookup)
        assertNull(provider.holidayFor(LocalDate.of(2026, 1, 4)))
        assertEquals(HolidaySource.OFFICIAL, provider.statusFor(2026, now).source)
        assertEquals(now, provider.statusFor(2026, now).fetchedAt)

        val throttled = provider.refreshIfNeeded(now.plus(Duration.ofHours(23)))
        assertTrue(throttled.updatedYears.isEmpty())
        assertEquals(2, fetchedYears.size)

        val nextDay = provider.refreshIfNeeded(now.plus(Duration.ofHours(24)))
        assertEquals(setOf(2026, 2027), nextDay.updatedYears)
        assertEquals(listOf(2026, 2027, 2026, 2027), fetchedYears)
    }

    @Test
    fun `provider only refreshes current year outside November and December`() = runBlocking {
        val cache = FakeHolidayCache()
        val fetchedYears = mutableListOf<Int>()
        val provider = ChineseHolidayProvider(
            cache = cache,
            fetcher = { year ->
                fetchedYears += year
                """{"year":$year,"days":[{"name":"Labour Day","date":"$year-05-01","isOffDay":true}]}"""
            }
        )
        val now = Instant.parse("2026-06-15T12:00:00Z")
        val outcome = provider.refreshIfNeeded(now)
        assertEquals(setOf(2026), outcome.updatedYears)
        assertEquals(listOf(2026), fetchedYears)
    }

    @Test
    fun `failed holiday refresh is recorded and throttled for 24 hours`() = runBlocking {
        val cache = FakeHolidayCache()
        var calls = 0
        val provider = ChineseHolidayProvider(
            cache = cache,
            fetcher = {
                calls++
                throw IllegalStateException("network unavailable")
            }
        )
        val now = Instant.parse("2026-06-15T12:00:00Z")
        val outcome = provider.refreshIfNeeded(now)
        assertEquals(0, outcome.updatedYears.size)
        assertEquals(setOf(2026), outcome.failedYears.keys)
        assertEquals(now, cache.lastAttempt(2026))

        provider.refreshIfNeeded(now.plus(Duration.ofHours(23)))
        assertEquals(1, calls)
        assertEquals(HolidaySource.LUNAR_FALLBACK, provider.statusFor(2026, now).source)

        provider.refreshIfNeeded(now.plus(Duration.ofHours(24)))
        assertEquals(2, calls)
    }

    @Test
    fun `holiday cache service round-trips entries`() {
        val service = HolidayCacheService()
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        service.markAttempt(2026, fetchedAt)
        service.put(
            CachedHolidayYear(
                year = 2026,
                holidays = mapOf(
                    LocalDate.of(2026, 1, 1) to "New Year's Day",
                    LocalDate.of(2026, 2, 17) to "Spring Festival"
                ),
                fetchedAt = fetchedAt
            )
        )
        val cached = service.get(2026)
        assertNotNull(cached)
        assertEquals(2, cached!!.holidays.size)
        assertEquals("Spring Festival", cached.holidays[LocalDate.of(2026, 2, 17)])
        assertEquals(fetchedAt, service.lastAttempt(2026))
    }
}
