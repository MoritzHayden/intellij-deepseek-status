package com.github.moritzhayden.deepseekstatus

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

enum class RatePeriod {
    PEAK,
    OFF_PEAK;

    val multiplier: BigDecimal
        get() = if (this == PEAK) BigDecimal.ONE else BigDecimal("0.5")

    val label: String
        get() = if (this == PEAK) "Peak" else "Off-Peak"

    val discountLabel: String?
        get() = if (this == OFF_PEAK) "-50%" else null
}

enum class RateReason {
    PEAK_WINDOW,
    OFF_PEAK_WINDOW,
    WEEKEND,
    CHINESE_HOLIDAY
}

data class TokenRates(
    val inputCacheMiss: BigDecimal,
    val inputCacheHit: BigDecimal,
    val output: BigDecimal
)

data class ModelPricing(
    val id: String,
    val displayName: String,
    val peak: TokenRates,
    val offPeak: TokenRates
) {
    fun ratesFor(period: RatePeriod): TokenRates = if (period == RatePeriod.PEAK) peak else offPeak
}

object DeepSeekPricingCatalog {
    val flash: ModelPricing = ModelPricing(
        id = "deepseek-flash",
        displayName = "DeepSeek-V4.1-Flash-1214",
        peak = TokenRates(
            inputCacheMiss = BigDecimal("0.30"),
            inputCacheHit = BigDecimal("0.006"),
            output = BigDecimal("1.20")
        ),
        offPeak = TokenRates(
            inputCacheMiss = BigDecimal("0.15"),
            inputCacheHit = BigDecimal("0.003"),
            output = BigDecimal("0.60")
        )
    )

    val pro: ModelPricing = ModelPricing(
        id = "deepseek-v4-pro",
        displayName = "DeepSeek-V4-Pro-0813",
        peak = TokenRates(
            inputCacheMiss = BigDecimal("1.32"),
            inputCacheHit = BigDecimal("0.044"),
            output = BigDecimal("3.96")
        ),
        offPeak = TokenRates(
            inputCacheMiss = BigDecimal("0.66"),
            inputCacheHit = BigDecimal("0.022"),
            output = BigDecimal("1.98")
        )
    )

    val models: List<ModelPricing> = listOf(flash, pro)
}

data class PriceWindowRow(
    val period: RatePeriod,
    val start: Instant,
    val end: Instant,
    val active: Boolean
)

data class PricingSnapshot(
    val instant: Instant,
    val period: RatePeriod,
    val reason: RateReason,
    val holidayName: String?,
    val holidaySource: HolidaySource?,
    val nextPeriod: RatePeriod,
    val nextTransition: Instant,
    val multiplier: BigDecimal,
    val models: List<ModelPricing> = DeepSeekPricingCatalog.models
)

enum class HolidaySource {
    OFFICIAL,
    LUNAR_FALLBACK
}

data class HolidayLookup(
    val name: String,
    val source: HolidaySource
)

data class CachedHolidayYear(
    val year: Int,
    val holidays: Map<LocalDate, String>,
    val fetchedAt: Instant
)

data class HolidayYearStatus(
    val year: Int,
    val source: HolidaySource,
    val fetchedAt: Instant?,
    val lastAttempt: Instant?,
    val holidayCount: Int?
)

data class BalanceInfo(
    val currency: String,
    val totalBalance: BigDecimal,
    val grantedBalance: BigDecimal,
    val toppedUpBalance: BigDecimal
)

sealed interface BalanceError {
    val userMessage: String

    data object InvalidApiKey : BalanceError {
        override val userMessage: String =
            "Invalid API key (HTTP 401 Unauthorized). Update it in Settings > Tools > DeepSeek Status."
    }

    data class Http(val statusCode: Int) : BalanceError {
        override val userMessage: String = "Balance API returned HTTP $statusCode."
    }

    data class Network(val detail: String) : BalanceError {
        override val userMessage: String = "Network error: $detail"
    }

    data class Malformed(val detail: String) : BalanceError {
        override val userMessage: String = "Malformed balance response: $detail"
    }
}

sealed interface BalanceFetchResult {
    data class Success(
        val isAvailable: Boolean,
        val infos: List<BalanceInfo>
    ) : BalanceFetchResult

    data class Unauthorized(val message: String = "Unauthorized") : BalanceFetchResult
    data class HttpError(val statusCode: Int) : BalanceFetchResult
    data class NetworkError(val message: String) : BalanceFetchResult
    data class Malformed(val message: String) : BalanceFetchResult
}

sealed interface BalanceState {
    data object NotConfigured : BalanceState

    data class Loading(
        val previous: List<BalanceInfo> = emptyList(),
        val previousFetchedAt: Instant? = null
    ) : BalanceState

    data class Available(
        val isAvailable: Boolean,
        val infos: List<BalanceInfo>,
        val fetchedAt: Instant
    ) : BalanceState

    data class Failed(
        val error: BalanceError,
        val lastKnown: List<BalanceInfo> = emptyList(),
        val lastKnownFetchedAt: Instant? = null
    ) : BalanceState
}

enum class PopupThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

data class DeepSeekSettings(
    val pollingIntervalMinutes: Int = DEFAULT_POLLING_INTERVAL_MINUTES,
    val showBalance: Boolean = true,
    val showNextTransition: Boolean = false,
    val showSeconds: Boolean = true,
    val popupThemeMode: PopupThemeMode = PopupThemeMode.DARK
) {
    companion object {
        const val DEFAULT_POLLING_INTERVAL_MINUTES = 15
        const val MIN_POLLING_INTERVAL_MINUTES = 1
        const val MAX_POLLING_INTERVAL_MINUTES = 1440
    }
}

data class StatusSnapshot(
    val instant: Instant,
    val pricing: PricingSnapshot,
    val balance: BalanceState,
    val settings: DeepSeekSettings,
    val holidayStatus: HolidayYearStatus,
    val apiKeyConfigured: Boolean,
    val lastBalanceAttempt: Instant?,
    val balanceFetchInProgress: Boolean
)

object DeepSeekTime {
    val SHANGHAI_OFFSET: ZoneOffset = ZoneOffset.ofHours(8)
    val UTC: ZoneOffset = ZoneOffset.UTC
}
