package com.github.moritzhayden.deepseekstatus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToLong

/**
 * Computes the solar-term date for Qingming (when the apparent solar longitude reaches 15°),
 * evaluated in China Standard Time (UTC+8). This is a pure deterministic approximation using
 * standard low-precision solar coordinates, accurate to well under a day for 1900-2100.
 */
internal object QingmingCalculator {
    fun date(year: Int): LocalDate {
        var jd = julianDay(year, 4, 4, 12.0)
        repeat(10) {
            val lambda = solarLongitude(jd)
            val raw = normalize360(15.0 - lambda + 180.0) - 180.0
            jd += raw / 0.985647
        }
        val epochMillis = ((jd - 2440587.5) * 86_400_000.0).roundToLong()
        return Instant.ofEpochMilli(epochMillis)
            .atOffset(ZoneOffset.ofHours(8))
            .toLocalDate()
    }

    private fun normalize360(value: Double): Double {
        var result = value % 360.0
        if (result < 0) result += 360.0
        return result
    }

    private fun solarLongitude(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        val l0 = normalize360(280.46646 + t * (36000.76983 + t * 0.0003032))
        val m = normalize360(357.52911 + t * (35999.05029 - 0.0001537 * t))
        val mRad = Math.toRadians(m)
        val c = Math.sin(mRad) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            Math.sin(2 * mRad) * (0.019993 - 0.000101 * t) +
            Math.sin(3 * mRad) * 0.000289
        val trueLongitude = l0 + c
        val omega = 125.04 - 1934.136 * t
        val apparentLongitude = trueLongitude - 0.00569 - 0.00478 * Math.sin(Math.toRadians(omega))
        return normalize360(apparentLongitude)
    }

    private fun julianDay(year: Int, month: Int, day: Int, hourUt: Double): Double {
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = y / 100
        val b = 2 - a + a / 4
        return Math.floor(365.25 * (y + 4716)) +
            Math.floor(30.6001 * (m + 1)) +
            day + hourUt / 24.0 + b - 1524.5
    }
}
