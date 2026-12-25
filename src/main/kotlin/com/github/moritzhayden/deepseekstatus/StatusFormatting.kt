package com.github.moritzhayden.deepseekstatus

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object StatusFormatting {
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)
    private val clockFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val shortZoneFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("zzz", Locale.US)

    fun formatTimestamp(instant: Instant?): String =
        instant?.let { timestampFormatter.format(it) } ?: "never"

    fun formatClock(instant: Instant, zone: ZoneId): String =
        clockFormatter.format(instant.atZone(zone))

    fun shortZoneName(instant: Instant, zone: ZoneId): String {
        if (isUtc(zone)) return "UTC"
        val name = shortZoneFormatter.format(instant.atZone(zone)).trim()
        return name.ifBlank { formatGmtOffset(zone.rules.getOffset(instant)) }
    }

    fun zoneLabel(zone: ZoneId, instant: Instant = Instant.now()): String {
        if (isUtc(zone)) return "UTC · GMT+0"
        val offset = formatGmtOffset(zone.rules.getOffset(instant))
        return "${zone.id} · $offset"
    }

    private fun isUtc(zone: ZoneId): Boolean =
        zone == ZoneOffset.UTC || zone.id.equals("UTC", ignoreCase = true) || zone.id == "Z"

    private fun formatGmtOffset(offset: ZoneOffset): String {
        val totalSeconds = offset.totalSeconds
        if (totalSeconds == 0) return "GMT+0"
        val sign = if (totalSeconds < 0) "-" else "+"
        val absolute = kotlin.math.abs(totalSeconds)
        val hours = absolute / 3600
        val minutes = (absolute % 3600) / 60
        return if (minutes == 0) {
            "GMT$sign$hours"
        } else {
            "GMT$sign$hours:${minutes.toString().padStart(2, '0')}"
        }
    }

    fun formatMoney(amount: BigDecimal, currency: String): String {
        val symbol = when (currency.uppercase()) {
            "USD" -> "$"
            "CNY" -> "¥"
            "EUR" -> "€"
            else -> "${currency.uppercase()} "
        }
        return symbol + amount.setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    fun formatUsdRate(amount: BigDecimal): String {
        val stripped = amount.stripTrailingZeros()
        val scale = maxOf(2, stripped.scale().coerceAtLeast(0))
        return "$" + amount.setScale(scale, RoundingMode.HALF_UP).toPlainString()
    }

    fun primaryBalanceText(infos: List<BalanceInfo>): String? {
        if (infos.isEmpty()) return null
        val primary = infos.firstOrNull { it.currency.equals("USD", ignoreCase = true) } ?: infos.first()
        return formatMoney(primary.totalBalance, primary.currency)
    }

    /**
     * Compact tabular-friendly timer for the collapsed status bar widget:
     * `H:MM:SS` when seconds are enabled, or `Hh Mm` otherwise.
     */
    fun formatTimer(target: Instant, now: Instant, showSeconds: Boolean): String {
        val totalSeconds = Duration.between(now, target).seconds.coerceAtLeast(0L)
        if (showSeconds) {
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
        }
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return "${hours}h ${minutes}m"
    }

    fun formatDurationShort(duration: Duration): String {
        val totalMinutes = duration.seconds.coerceAtLeast(0L) / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            else -> "${minutes}m"
        }
    }

    fun formatCountdown(target: Instant, now: Instant, includeSeconds: Boolean = true): String {
        val totalSeconds = Duration.between(now, target).seconds.coerceAtLeast(0L)
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L

        if (!includeSeconds) {
            return when {
                days > 0 -> "${days}d ${hours}h"
                hours > 0 -> "${hours}h ${minutes}m"
                minutes > 0 -> "${minutes}m"
                else -> "<1m"
            }
        }

        val parts = buildList {
            if (days > 0) add("${days}d")
            if (hours > 0 || days > 0) add("${hours}h")
            if (minutes > 0 || hours > 0 || days > 0) add("${minutes}m")
            add("${seconds.toString().padStart(2, '0')}s")
        }
        return parts.joinToString(" ")
    }

    fun periodHeadline(period: RatePeriod): String {
        val discount = period.discountLabel
        return if (discount != null) "${period.label} ($discount)" else period.label
    }

    fun periodBannerLabel(period: RatePeriod): String = when (period) {
        RatePeriod.OFF_PEAK -> "OFF-PEAK · HALF PRICE"
        RatePeriod.PEAK -> "PEAK · STANDARD RATE"
    }

    fun periodUppercase(period: RatePeriod): String = when (period) {
        RatePeriod.OFF_PEAK -> "OFF-PEAK"
        RatePeriod.PEAK -> "PEAK"
    }

    fun periodTitle(period: RatePeriod): String = when (period) {
        RatePeriod.OFF_PEAK -> "Off-peak"
        RatePeriod.PEAK -> "Peak"
    }

    fun discountText(period: RatePeriod): String =
        if (period == RatePeriod.OFF_PEAK) "-50%" else "Standard"

    fun reasonText(pricing: PricingSnapshot): String = when (pricing.reason) {
        RateReason.CHINESE_HOLIDAY ->
            "Chinese public holiday: ${pricing.holidayName ?: "Public Holiday"}"
        RateReason.WEEKEND -> "Weekend (off-peak all day)"
        RateReason.PEAK_WINDOW -> "Weekday peak window (01:00–04:00 or 06:00–10:00 UTC)"
        RateReason.OFF_PEAK_WINDOW -> "Weekday outside peak UTC windows"
    }

    fun holidayStatusText(status: HolidayYearStatus): String = when (status.source) {
        HolidaySource.OFFICIAL ->
            "Official holiday-cn data for ${status.year} " +
                "(${status.holidayCount ?: 0} holidays, updated ${formatTimestamp(status.fetchedAt)})"
        HolidaySource.LUNAR_FALLBACK -> buildString {
            append("Deterministic lunar fallback for ${status.year} (official holiday-cn data not cached)")
            status.lastAttempt?.let { append("; last refresh attempt ${formatTimestamp(it)}") }
        }
    }

    fun holidaySourceLabel(status: HolidayYearStatus): String = when (status.source) {
        HolidaySource.OFFICIAL -> "Official State Council Cache"
        HolidaySource.LUNAR_FALLBACK -> "Lunar Fallback"
    }

    fun widgetBalanceText(snapshot: StatusSnapshot): String? {
        if (!snapshot.settings.showBalance) return null
        return when (val balance = snapshot.balance) {
            BalanceState.NotConfigured -> null
            is BalanceState.Loading -> primaryBalanceText(balance.previous)?.let { "$it*" }
            is BalanceState.Available -> primaryBalanceText(balance.infos)
            is BalanceState.Failed -> when {
                balance.error is BalanceError.InvalidApiKey -> "Key invalid"
                balance.lastKnown.isNotEmpty() -> primaryBalanceText(balance.lastKnown)?.let { "$it*" }
                else -> null
            }
        }
    }

    fun balancePillText(snapshot: StatusSnapshot): String? {
        if (!snapshot.apiKeyConfigured) return null
        return when (val balance = snapshot.balance) {
            BalanceState.NotConfigured -> null
            is BalanceState.Loading -> primaryBalanceText(balance.previous)?.let { "$it…" } ?: "Loading…"
            is BalanceState.Available -> primaryBalanceText(balance.infos) ?: "—"
            is BalanceState.Failed -> when {
                balance.error is BalanceError.InvalidApiKey -> "Invalid key"
                balance.lastKnown.isNotEmpty() -> primaryBalanceText(balance.lastKnown)?.let { "$it*" } ?: "—"
                else -> "—"
            }
        }
    }

    fun balanceSyncTimestamp(snapshot: StatusSnapshot): Instant? = when (val balance = snapshot.balance) {
        is BalanceState.Available -> balance.fetchedAt
        is BalanceState.Loading -> balance.previousFetchedAt
        is BalanceState.Failed -> balance.lastKnownFetchedAt
        BalanceState.NotConfigured -> null
    }

    fun statusBarText(
        snapshot: StatusSnapshot,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = snapshot.instant
    ): String {
        val pricing = snapshot.pricing
        val parts = mutableListOf(
            formatTimer(pricing.nextTransition, now, snapshot.settings.showSeconds)
        )
        widgetBalanceText(snapshot)?.let { parts += it }
        if (snapshot.settings.showNextTransition) {
            parts += "→ ${pricing.nextPeriod.label}"
        }
        return parts.joinToString(" · ")
    }

    fun widgetTooltipText(
        snapshot: StatusSnapshot,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = snapshot.instant
    ): String {
        val pricing = snapshot.pricing
        val next = pricing.nextPeriod.label
        val transition = formatClock(pricing.nextTransition, zone)
        val zoneName = shortZoneName(pricing.nextTransition, zone)
        return "DeepSeek ${periodHeadline(pricing.period)} · $next at $transition $zoneName"
    }

    fun tooltipHtml(
        snapshot: StatusSnapshot,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = snapshot.instant
    ): String {
        val pricing = snapshot.pricing
        val html = StringBuilder("<html>")
        html.append("<b>DeepSeek Status</b><br>")
        html.append("<b>${escapeHtml(periodHeadline(pricing.period))}</b> — ${escapeHtml(reasonText(pricing))}<br>")
        html.append("Discount: ${escapeHtml(discountText(pricing.period))}<br>")

        val rates = pricing.models.joinToString("<br>") { model ->
            val r = model.ratesFor(pricing.period)
            "${escapeHtml(model.id)}: ${escapeHtml(formatUsdRate(r.inputCacheMiss))} in / " +
                "${escapeHtml(formatUsdRate(r.inputCacheHit))} cached / " +
                "${escapeHtml(formatUsdRate(r.output))} out (USD per 1M)"
        }
        html.append(rates).append("<br>")

        val countdown = formatCountdown(pricing.nextTransition, now, includeSeconds = false)
        val transitionTime = formatClock(pricing.nextTransition, zone)
        val zoneName = shortZoneName(pricing.nextTransition, zone)
        html.append("Next <b>${escapeHtml(pricing.nextPeriod.label)}</b> in ${escapeHtml(countdown)} ")
        html.append("at ${escapeHtml(transitionTime)} ${escapeHtml(zoneName)}<br>")
        html.append("Holiday source: ${escapeHtml(holidaySourceLabel(snapshot.holidayStatus))}<br>")

        when (val balance = snapshot.balance) {
            BalanceState.NotConfigured -> html.append("Balance: not configured (add an API key in Settings &gt; Tools &gt; DeepSeek Status)")
            is BalanceState.Loading -> html.append("Balance: loading…")
            is BalanceState.Available -> {
                html.append("Balance: ")
                if (balance.infos.isEmpty()) {
                    html.append("no currency balances reported")
                } else {
                    html.append(balance.infos.joinToString("; ") { info ->
                        "${escapeHtml(formatMoney(info.totalBalance, info.currency))} " +
                            "(${escapeHtml(info.currency)}, topped up ${escapeHtml(formatMoney(info.toppedUpBalance, info.currency))}, " +
                            "granted ${escapeHtml(formatMoney(info.grantedBalance, info.currency))})"
                    })
                }
                html.append("<br>Account available: ${if (balance.isAvailable) "yes" else "no"} ")
                html.append("(updated ${escapeHtml(formatTimestamp(balance.fetchedAt))})")
            }
            is BalanceState.Failed -> {
                html.append("<b>${escapeHtml(balance.error.userMessage)}</b>")
                if (balance.lastKnown.isNotEmpty()) {
                    html.append("<br>Last known balance (stale, fetched ${escapeHtml(formatTimestamp(balance.lastKnownFetchedAt))}): ")
                    html.append(balance.lastKnown.joinToString("; ") { info ->
                        escapeHtml(formatMoney(info.totalBalance, info.currency))
                    })
                }
            }
        }
        html.append("</html>")
        return html.toString()
    }

    fun escapeHtml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }
}
