package com.github.moritzhayden.deepseekstatus

import java.time.Instant

class FakeHolidayCache : HolidayCache {
    private val entries = mutableMapOf<Int, CachedHolidayYear>()
    private val attempts = mutableMapOf<Int, Instant>()

    override fun get(year: Int): CachedHolidayYear? = entries[year]

    override fun put(entry: CachedHolidayYear) {
        entries[entry.year] = entry
    }

    override fun lastAttempt(year: Int): Instant? = attempts[year]

    override fun markAttempt(year: Int, at: Instant) {
        attempts[year] = at
    }

    override fun clear() {
        entries.clear()
        attempts.clear()
    }
}
