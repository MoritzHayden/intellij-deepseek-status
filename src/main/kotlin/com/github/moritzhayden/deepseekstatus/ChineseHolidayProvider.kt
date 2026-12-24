package com.github.moritzhayden.deepseekstatus

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

interface HolidayCache {
    fun get(year: Int): CachedHolidayYear?
    fun put(entry: CachedHolidayYear)
    fun lastAttempt(year: Int): Instant?
    fun markAttempt(year: Int, at: Instant)
    fun clear()
}

data class HolidayRefreshOutcome(
    val updatedYears: Set<Int> = emptySet(),
    val failedYears: Map<Int, String> = emptyMap()
) {
    val changed: Boolean get() = updatedYears.isNotEmpty()
}

object HolidayJsonParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses either the holiday-cn root object form (`{ "year": ..., "days": [...] }`)
     * or a top-level array of day objects. Only `isOffDay: true` entries are holidays;
     * make-up workdays (`isOffDay: false`) are ignored.
     */
    fun parse(year: Int, body: String): Map<LocalDate, String> {
        val root = json.parseToJsonElement(body)
        val days: JsonArray = when (root) {
            is JsonObject -> root["days"]?.jsonArray
                ?: throw IllegalArgumentException("Holiday JSON for $year is missing the 'days' array")
            is JsonArray -> root
            else -> throw IllegalArgumentException("Holiday JSON for $year has an unexpected root element")
        }

        val result = linkedMapOf<LocalDate, String>()
        for (element in days) {
            val day = element.jsonObject
            val dateText = day["date"]?.jsonPrimitive?.contentOrNull
                ?: throw IllegalArgumentException("Holiday entry for $year is missing 'date'")
            val name = day["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "Chinese Public Holiday"
            val isOffDay = day["isOffDay"]?.jsonPrimitive?.booleanOrNull ?: true
            if (!isOffDay) continue
            val date = try {
                LocalDate.parse(dateText)
            } catch (e: Exception) {
                throw IllegalArgumentException("Invalid holiday date '$dateText' in $year data")
            }
            result[date] = name
        }
        return result
    }
}

class ChineseHolidayProvider(
    private val cache: HolidayCache,
    private val clock: () -> Instant = { Instant.now() },
    private val fetcher: suspend (Int) -> String = ::fetchOfficialHolidayJson
) {
    private val fallbackCache = ConcurrentHashMap<Int, Map<LocalDate, String>>()

    fun holidayFor(date: LocalDate): HolidayLookup? {
        val year = date.year
        val cached = cache.get(year)
        if (cached != null) {
            val name = cached.holidays[date] ?: return null
            return HolidayLookup(name, HolidaySource.OFFICIAL)
        }
        val name = fallbackHolidays(year)[date] ?: return null
        return HolidayLookup(name, HolidaySource.LUNAR_FALLBACK)
    }

    fun fallbackHolidaysFor(year: Int): Map<LocalDate, String> = fallbackHolidays(year)

    fun statusFor(year: Int, now: Instant = Instant.now()): HolidayYearStatus {
        val cached = cache.get(year)
        return HolidayYearStatus(
            year = year,
            source = if (cached != null) HolidaySource.OFFICIAL else HolidaySource.LUNAR_FALLBACK,
            fetchedAt = cached?.fetchedAt,
            lastAttempt = cache.lastAttempt(year),
            holidayCount = cached?.holidays?.size
        )
    }

    fun isRefreshDue(year: Int, now: Instant): Boolean {
        val lastAttempt = cache.lastAttempt(year) ?: return true
        val elapsed = Duration.between(lastAttempt, now)
        return elapsed.isNegative || elapsed >= REFRESH_INTERVAL
    }

    fun yearsToRefresh(now: Instant): List<Int> {
        val local = now.atOffset(DeepSeekTime.SHANGHAI_OFFSET)
        val years = mutableListOf(local.year)
        // Prefetch next year's official schedule during November and December.
        if (local.monthValue >= 11) years.add(local.year + 1)
        return years.filter { isRefreshDue(it, now) }
    }

    /**
     * Refreshes official holiday-cn data at most once per 24 hours per year.
     * Set [force] for a manual refresh, which bypasses the 24h throttle for the
     * current year (and next year during Nov/Dec).
     */
    suspend fun refreshIfNeeded(
        now: Instant = clock(),
        force: Boolean = false
    ): HolidayRefreshOutcome {
        val years = if (force) {
            val local = now.atOffset(DeepSeekTime.SHANGHAI_OFFSET)
            buildList {
                add(local.year)
                if (local.monthValue >= 11) add(local.year + 1)
            }
        } else {
            yearsToRefresh(now)
        }
        if (years.isEmpty()) return HolidayRefreshOutcome()

        val updated = mutableSetOf<Int>()
        val failed = linkedMapOf<Int, String>()
        for (year in years) {
            cache.markAttempt(year, now)
            try {
                val body = fetcher(year)
                val holidays = HolidayJsonParser.parse(year, body)
                cache.put(CachedHolidayYear(year = year, holidays = holidays, fetchedAt = now))
                updated += year
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed[year] = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            }
        }
        return HolidayRefreshOutcome(updated, failed)
    }

    private fun fallbackHolidays(year: Int): Map<LocalDate, String> =
        fallbackCache.computeIfAbsent(year) { buildFallbackHolidays(it) }

    private fun buildFallbackHolidays(year: Int): Map<LocalDate, String> {
        val result = linkedMapOf<LocalDate, String>()

        fun put(date: LocalDate, name: String) {
            if (date.year == year) result.putIfAbsent(date, name)
        }

        put(LocalDate.of(year, 1, 1), "New Year's Day")

        val lunarNewYear = LunarCalendar.lunarToSolar(year, 1, 1)
        if (lunarNewYear != null) {
            put(lunarNewYear.minusDays(1), "Lunar New Year's Eve")
            put(lunarNewYear, "Lunar New Year's Day")
            put(lunarNewYear.plusDays(1), "Lunar New Year Holiday")
            put(lunarNewYear.plusDays(2), "Lunar New Year Holiday")
        }

        put(QingmingCalculator.date(year), "Qingming Festival")
        put(LocalDate.of(year, 5, 1), "Labour Day")
        LunarCalendar.lunarToSolar(year, 5, 5)?.let { put(it, "Dragon Boat Festival") }
        LunarCalendar.lunarToSolar(year, 8, 15)?.let { put(it, "Mid-Autumn Festival") }
        put(LocalDate.of(year, 10, 1), "National Day")
        put(LocalDate.of(year, 10, 2), "National Day Holiday")
        put(LocalDate.of(year, 10, 3), "National Day Holiday")
        return result
    }

    companion object {
        val REFRESH_INTERVAL: Duration = Duration.ofHours(24)

        fun officialUrl(year: Int): String =
            "https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/$year.json"
    }
}

private val holidayHttpClient: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(10))
    .followRedirects(HttpClient.Redirect.NORMAL)
    .build()

private suspend fun fetchOfficialHolidayJson(year: Int): String = withContext(Dispatchers.IO) {
    val request = HttpRequest.newBuilder(URI.create(ChineseHolidayProvider.officialUrl(year)))
        .timeout(Duration.ofSeconds(15))
        .header("Accept", "application/json")
        .header("User-Agent", "DeepSeekStatus-Plugin")
        .GET()
        .build()
    val response = holidayHttpClient.send(request, HttpResponse.BodyHandlers.ofString())
    if (response.statusCode() !in 200..299) {
        throw IllegalStateException("holiday-cn returned HTTP ${response.statusCode()}")
    }
    response.body()
}
