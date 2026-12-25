package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.cancellation.CancellationException

@Service(Service.Level.APP)
class DeepSeekStatusService : Disposable {
    private val log = Logger.getInstance(DeepSeekStatusService::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<(StatusSnapshot) -> Unit>()
    private val balanceClient = DeepSeekBalanceClient()
    private val apiKeyStore = ApiKeyStore()

    private val settingsService: DeepSeekSettingsService by lazy { service() }
    private val holidayCacheService: HolidayCacheService by lazy { service() }
    private val holidayProvider: ChineseHolidayProvider by lazy { ChineseHolidayProvider(holidayCacheService) }
    private val pricingCalculator: DeepSeekPricingCalculator by lazy { DeepSeekPricingCalculator(holidayProvider) }

    private var apiKey: String? = null
    private var apiKeyLoaded = false
    private var keyGeneration = 0L
    private var balanceState: BalanceState = BalanceState.NotConfigured
    private var lastKnownInfos: List<BalanceInfo> = emptyList()
    private var lastKnownFetchedAt: Instant? = null
    private var lastBalanceAttempt: Instant? = null
    private var balanceFetchInProgress = false

    @Volatile
    private var snapshot: StatusSnapshot? = null

    @Volatile
    private var disposed = false

    init {
        scope.launch { loadInitialKey() }
        scope.launch { tickerLoop() }
    }

    private suspend fun loadInitialKey() {
        val key = try {
            apiKeyStore.readApiKey()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Could not read DeepSeek API key from PasswordSafe", e)
            null
        }
        synchronized(lock) {
            apiKey = key?.takeIf { it.isNotBlank() }
            apiKeyLoaded = true
            if (apiKey == null) balanceState = BalanceState.NotConfigured
        }
        publish()
        if (!apiKey.isNullOrBlank()) {
            pollBalanceIfDue(Instant.now(), force = true)
            publish()
        }
    }

    private suspend fun tickerLoop() {
        val initialDelay = if (apiKeyLoaded) 0L else 500L
        if (initialDelay > 0) delay(initialDelay)
        while (!disposed && scope.isActive) {
            try {
                tick()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("DeepSeek status tick failed", e)
            }
            val nowMillis = System.currentTimeMillis()
            val untilNextMinute = 60_000L - (nowMillis % 60_000L)
            delay(untilNextMinute.coerceAtLeast(250L))
        }
    }

    private suspend fun tick(forceBalance: Boolean = false) {
        val now = Instant.now()
        pollBalanceIfDue(now, forceBalance)
        publish()

        val outcome = try {
            holidayProvider.refreshIfNeeded(now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Holiday refresh failed", e)
            null
        }
        if (outcome != null) {
            if (outcome.failedYears.isNotEmpty()) {
                log.warn("Holiday refresh failed for year(s): ${outcome.failedYears.keys}")
            }
            if (outcome.changed) publish()
        }
    }

    private fun pollBalanceIfDue(now: Instant, force: Boolean = false) {
        var keyToUse: String? = null
        var generation = 0L
        synchronized(lock) {
            if (!apiKeyLoaded) return
            val currentKey = apiKey
            if (currentKey.isNullOrBlank()) {
                balanceState = BalanceState.NotConfigured
                return
            }
            val intervalMinutes = settingsService.settings.pollingIntervalMinutes
            val lastAttempt = lastBalanceAttempt
            val due = force || lastAttempt == null ||
                Duration.between(lastAttempt, now) >= Duration.ofMinutes(intervalMinutes.toLong())
            if (!due || balanceFetchInProgress) return

            balanceFetchInProgress = true
            lastBalanceAttempt = now
            keyToUse = currentKey
            generation = keyGeneration
            balanceState = BalanceState.Loading(lastKnownInfos, lastKnownFetchedAt)
        }

        val key = keyToUse ?: return
        scope.launch { performBalanceFetch(key, generation) }
    }

    private suspend fun performBalanceFetch(key: String, generation: Long) {
        val result = try {
            withContext(Dispatchers.IO) { balanceClient.fetch(key) }
        } catch (e: CancellationException) {
            synchronized(lock) {
                if (generation == keyGeneration) balanceFetchInProgress = false
            }
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            BalanceFetchResult.NetworkError(message.replace(key, "[redacted]"))
        }

        val fetchedAt = Instant.now()
        synchronized(lock) {
            if (generation != keyGeneration) return
            balanceFetchInProgress = false
            balanceState = when (result) {
                is BalanceFetchResult.Success -> {
                    lastKnownInfos = result.infos
                    lastKnownFetchedAt = fetchedAt
                    BalanceState.Available(
                        isAvailable = result.isAvailable,
                        infos = result.infos,
                        fetchedAt = fetchedAt
                    )
                }
                is BalanceFetchResult.Unauthorized -> {
                    lastKnownInfos = emptyList()
                    lastKnownFetchedAt = null
                    BalanceState.Failed(BalanceError.InvalidApiKey)
                }
                is BalanceFetchResult.HttpError -> BalanceState.Failed(
                    BalanceError.Http(result.statusCode),
                    lastKnownInfos,
                    lastKnownFetchedAt
                )
                is BalanceFetchResult.NetworkError -> BalanceState.Failed(
                    BalanceError.Network(result.message),
                    lastKnownInfos,
                    lastKnownFetchedAt
                )
                is BalanceFetchResult.Malformed -> BalanceState.Failed(
                    BalanceError.Malformed(result.message),
                    lastKnownInfos,
                    lastKnownFetchedAt
                )
            }
        }
        publish()
    }

    /**
     * Pure local pricing evaluation for a specific instant. Used by the dashboard
     * timeline and window rows. Never performs network I/O.
     */
    fun pricingAt(instant: Instant): PricingSnapshot = pricingCalculator.calculate(instant)

    /**
     * Recomputes and publishes the current state without forcing a balance poll.
     * Called by UI countdown timers when a pricing window boundary is reached.
     */
    fun requestStateRefresh() {
        if (disposed) return
        scope.launch {
            try {
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("DeepSeek status refresh failed", e)
            }
        }
    }

    fun currentSnapshot(): StatusSnapshot {
        snapshot?.let { return it }
        val built = synchronized(lock) { buildSnapshotLocked() }
        snapshot = built
        return built
    }

    private fun buildSnapshotLocked(): StatusSnapshot {
        val now = Instant.now()
        val pricing = pricingCalculator.calculate(now)
        val shanghaiYear = now.atOffset(DeepSeekTime.SHANGHAI_OFFSET).year
        val holidayStatus = holidayProvider.statusFor(shanghaiYear, now)
        return StatusSnapshot(
            instant = now,
            pricing = pricing,
            balance = balanceState,
            settings = settingsService.settings,
            holidayStatus = holidayStatus,
            apiKeyConfigured = apiKeyLoaded && !apiKey.isNullOrBlank(),
            lastBalanceAttempt = lastBalanceAttempt,
            balanceFetchInProgress = balanceFetchInProgress
        )
    }

    private fun publish() {
        if (disposed) return
        val snap = synchronized(lock) { buildSnapshotLocked() }
        snapshot = snap
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDisposed) return
        app.invokeLater {
            if (disposed) return@invokeLater
            for (listener in listeners) {
                try {
                    listener(snap)
                } catch (e: Exception) {
                    log.warn("DeepSeek status listener failed", e)
                }
            }
        }
    }

    fun addListener(listener: (StatusSnapshot) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (StatusSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun refreshNow() {
        scope.launch {
            try {
                tick(forceBalance = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("DeepSeek manual refresh failed", e)
            }
        }
    }

    fun onSettingsChanged() {
        scope.launch {
            try {
                publish()
                pollBalanceIfDue(Instant.now())
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("DeepSeek settings update failed", e)
            }
        }
    }

    fun updatePopupThemeMode(mode: PopupThemeMode) {
        val current = settingsService.settings
        if (current.popupThemeMode == mode) return
        settingsService.update(current.copy(popupThemeMode = mode))
        onSettingsChanged()
    }

    fun updateApiKey(newKey: String?) {
        val normalized = newKey?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch {
            val existing = synchronized(lock) { apiKey }
            if (normalized == existing) return@launch

            try {
                withContext(Dispatchers.IO) { apiKeyStore.saveApiKey(normalized) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not update DeepSeek API key in PasswordSafe", e)
            }

            synchronized(lock) {
                apiKey = normalized
                apiKeyLoaded = true
                keyGeneration++
                lastBalanceAttempt = null
                balanceFetchInProgress = false
                lastKnownInfos = emptyList()
                lastKnownFetchedAt = null
                balanceState = if (normalized == null) BalanceState.NotConfigured else BalanceState.Loading()
            }
            publish()
            if (normalized != null) {
                pollBalanceIfDue(Instant.now(), force = true)
                publish()
            }
        }
    }

    fun testConnection(candidateKey: String, onResult: (BalanceFetchResult) -> Unit) {
        val trimmed = candidateKey.trim()
        scope.launch {
            val result = if (trimmed.isEmpty()) {
                BalanceFetchResult.Unauthorized("API key is empty")
            } else {
                try {
                    withContext(Dispatchers.IO) { balanceClient.fetch(trimmed) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    BalanceFetchResult.NetworkError(message.replace(trimmed, "[redacted]"))
                }
            }
            val app = ApplicationManager.getApplication()
            if (app == null || app.isDisposed) {
                onResult(result)
            } else {
                app.invokeLater {
                    if (!disposed) onResult(result)
                }
            }
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        scope.cancel()
        listeners.clear()
    }
}
