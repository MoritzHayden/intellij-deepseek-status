package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate

class HolidayCacheStateBean {
    var entries: MutableList<HolidayYearBean> = mutableListOf()
}

class HolidayYearBean {
    var year: Int = 0
    var fetchedAtMillis: Long = 0
    var lastAttemptMillis: Long = 0
    var holidaysJson: String = ""
}

@Service(Service.Level.APP)
@State(name = "DeepSeekHolidayCache", storages = [Storage("deepseek-status-holidays.xml")])
class HolidayCacheService : PersistentStateComponent<HolidayCacheStateBean>, HolidayCache {
    private val lock = Any()
    private var state: HolidayCacheStateBean = HolidayCacheStateBean()
    private val parsedHolidays = mutableMapOf<Int, Pair<Long, Map<LocalDate, String>>>()
    private val json = Json { ignoreUnknownKeys = true }

    override fun getState(): HolidayCacheStateBean = synchronized(lock) { state }

    override fun loadState(state: HolidayCacheStateBean) {
        synchronized(lock) {
            this.state = state
            parsedHolidays.clear()
        }
    }

    override fun get(year: Int): CachedHolidayYear? = synchronized(lock) {
        val bean = state.entries.firstOrNull { it.year == year } ?: return null
        if (bean.fetchedAtMillis <= 0L || bean.holidaysJson.isBlank()) return null
        val cached = parsedHolidays[year]
        val holidays = if (cached != null && cached.first == bean.fetchedAtMillis) {
            cached.second
        } else {
            parseHolidays(bean.holidaysJson)?.also {
                parsedHolidays[year] = bean.fetchedAtMillis to it
            } ?: return null
        }
        CachedHolidayYear(
            year = bean.year,
            holidays = holidays,
            fetchedAt = Instant.ofEpochMilli(bean.fetchedAtMillis)
        )
    }

    override fun put(entry: CachedHolidayYear) {
        synchronized(lock) {
            val bean = state.entries.firstOrNull { it.year == entry.year }
                ?: HolidayYearBean().also {
                    it.year = entry.year
                    state.entries.add(it)
                }
            bean.fetchedAtMillis = entry.fetchedAt.toEpochMilli()
            bean.lastAttemptMillis = maxOf(bean.lastAttemptMillis, entry.fetchedAt.toEpochMilli())
            bean.holidaysJson = encodeHolidays(entry.holidays)
            parsedHolidays[entry.year] = bean.fetchedAtMillis to entry.holidays
        }
    }

    override fun lastAttempt(year: Int): Instant? = synchronized(lock) {
        val millis = state.entries.firstOrNull { it.year == year }?.lastAttemptMillis ?: 0L
        if (millis <= 0L) null else Instant.ofEpochMilli(millis)
    }

    override fun markAttempt(year: Int, at: Instant) {
        synchronized(lock) {
            val bean = state.entries.firstOrNull { it.year == year }
                ?: HolidayYearBean().also {
                    it.year = year
                    state.entries.add(it)
                }
            bean.lastAttemptMillis = at.toEpochMilli()
        }
    }

    override fun clear() {
        synchronized(lock) {
            state.entries.clear()
            parsedHolidays.clear()
        }
    }

    private fun encodeHolidays(holidays: Map<LocalDate, String>): String {
        val obj = JsonObject(holidays.entries.associate { (date, name) ->
            date.toString() to JsonPrimitive(name)
        })
        return obj.toString()
    }

    private fun parseHolidays(text: String): Map<LocalDate, String>? = try {
        val obj = json.parseToJsonElement(text).jsonObject
        val result = linkedMapOf<LocalDate, String>()
        for ((key, value) in obj) {
            result[LocalDate.parse(key)] = value.jsonPrimitive.contentOrNull ?: "Chinese Public Holiday"
        }
        result
    } catch (e: Exception) {
        null
    }
}
