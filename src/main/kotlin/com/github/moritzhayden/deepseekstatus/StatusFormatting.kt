package com.github.moritzhayden.deepseekstatus

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object StatusFormatting {
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

    fun formatTimestamp(instant: Instant?): String =
        instant?.let { timestampFormatter.format(it) } ?: "never"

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

    fun statusBarText(snapshot: StatusSnapshot): String {
        val pricing = snapshot.pricing
        val parts = mutableListOf<String>()
        parts += "DS: ${periodHeadline(pricing.period)}"

        if (snapshot.settings.showBalance) {
            when (val balance = snapshot.balance) {
                BalanceState.NotConfigured -> Unit
                is BalanceState.Loading -> primaryBalanceText(balance.previous)?.let { parts += "$it*" }
                is BalanceState.Available -> primaryBalanceText(balance.infos)?.let { parts += it }
                is BalanceState.Failed -> when {
                    balance.error is BalanceError.InvalidApiKey -> parts += "Key invalid"
                    balance.lastKnown.isNotEmpty() -> primaryBalanceText(balance.lastKnown)?.let { parts += "$it*" }
                }
            }
        }

        if (snapshot.settings.showNextTransition) {
            val countdown = formatCountdown(pricing.nextTransition, snapshot.instant, includeSeconds = false)
            parts += "${pricing.nextPeriod.label} in $countdown"
        }
        return parts.joinToString(" | ")
    }

    fun tooltipHtml(snapshot: StatusSnapshot): String {
        val pricing = snapshot.pricing
        val html = StringBuilder("<html>")
        html.append("<b>DeepSeek Status</b><br>")
        html.append("<b>${escapeHtml(periodHeadline(pricing.period))}</b> — ${escapeHtml(reasonText(pricing))}<br>")
        val countdown = formatCountdown(pricing.nextTransition, snapshot.instant)
        html.append("Next ${pricing.nextPeriod.label} in ${escapeHtml(countdown)} ")
        html.append("(${escapeHtml(formatTimestamp(pricing.nextTransition))})<br>")
        html.append("Holiday source: ${escapeHtml(holidayStatusText(snapshot.holidayStatus))}<br>")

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
