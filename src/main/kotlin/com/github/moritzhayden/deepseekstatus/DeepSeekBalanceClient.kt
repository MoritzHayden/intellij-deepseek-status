package com.github.moritzhayden.deepseekstatus

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

@Serializable
internal data class BalanceResponseDto(
    @SerialName("is_available") val isAvailable: Boolean = false,
    @SerialName("balance_infos") val balanceInfos: List<BalanceInfoDto> = emptyList()
)

@Serializable
internal data class BalanceInfoDto(
    val currency: String,
    @SerialName("total_balance") val totalBalance: String,
    @SerialName("granted_balance") val grantedBalance: String = "0",
    @SerialName("topped_up_balance") val toppedUpBalance: String = "0"
)

class DeepSeekBalanceClient(
    private val httpClient: HttpClient = defaultHttpClient(),
    private val endpoint: String = BALANCE_ENDPOINT,
    private val requestTimeout: Duration = DEFAULT_REQUEST_TIMEOUT
) {
    /**
     * Blocking HTTP call. Must only be invoked from an IO dispatcher / background thread,
     * never from the EDT.
     */
    fun fetch(apiKey: String): BalanceFetchResult {
        val key = apiKey.trim()
        if (key.isEmpty()) return BalanceFetchResult.Unauthorized("API key is empty")

        val request = HttpRequest.newBuilder(URI.create(endpoint))
            .timeout(requestTimeout)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .header("User-Agent", "DeepSeekStatus-Plugin")
            .GET()
            .build()

        return try {
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
            when {
                response.statusCode() == 401 -> BalanceFetchResult.Unauthorized()
                response.statusCode() !in 200..299 -> BalanceFetchResult.HttpError(response.statusCode())
                else -> parseBalanceJson(response.body())
            }
        } catch (e: HttpTimeoutException) {
            BalanceFetchResult.NetworkError("Request timed out")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            BalanceFetchResult.NetworkError("Request interrupted")
        } catch (e: Exception) {
            BalanceFetchResult.NetworkError(safeMessage(e, key))
        }
    }

    private fun safeMessage(error: Exception, secret: String): String {
        val raw = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return if (secret.isNotEmpty()) raw.replace(secret, "[redacted]") else raw
    }

    companion object {
        const val BALANCE_ENDPOINT = "https://api.deepseek.com/user/balance"
        val DEFAULT_REQUEST_TIMEOUT: Duration = Duration.ofSeconds(10)
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        private fun defaultHttpClient(): HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

        fun parseBalanceJson(body: String): BalanceFetchResult {
            val dto = try {
                json.decodeFromString(BalanceResponseDto.serializer(), body)
            } catch (e: SerializationException) {
                return BalanceFetchResult.Malformed(e.message?.lineSequence()?.firstOrNull() ?: "Invalid JSON")
            } catch (e: IllegalArgumentException) {
                return BalanceFetchResult.Malformed(e.message ?: "Invalid JSON")
            }

            val infos = mutableListOf<BalanceInfo>()
            for (info in dto.balanceInfos) {
                val total = parseDecimal(info.totalBalance)
                    ?: return BalanceFetchResult.Malformed("Invalid total_balance for ${info.currency.ifBlank { "unknown" }}")
                val granted = parseDecimal(info.grantedBalance)
                    ?: return BalanceFetchResult.Malformed("Invalid granted_balance for ${info.currency.ifBlank { "unknown" }}")
                val toppedUp = parseDecimal(info.toppedUpBalance)
                    ?: return BalanceFetchResult.Malformed("Invalid topped_up_balance for ${info.currency.ifBlank { "unknown" }}")
                infos += BalanceInfo(
                    currency = info.currency.ifBlank { "USD" },
                    totalBalance = total,
                    grantedBalance = granted,
                    toppedUpBalance = toppedUp
                )
            }
            return BalanceFetchResult.Success(dto.isAvailable, infos)
        }

        private fun parseDecimal(value: String): BigDecimal? = try {
            BigDecimal(value.trim())
        } catch (e: NumberFormatException) {
            null
        }
    }
}
