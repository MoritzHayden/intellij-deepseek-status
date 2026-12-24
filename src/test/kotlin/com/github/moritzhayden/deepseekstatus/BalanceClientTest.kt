package com.github.moritzhayden.deepseekstatus

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigDecimal
import java.net.ServerSocket
import java.net.http.HttpClient
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class BalanceClientTest {
    @Test
    fun `parses balance response`() {
        val json = """
            {
              "is_available": true,
              "balance_infos": [
                {
                  "currency": "USD",
                  "total_balance": "10.00",
                  "granted_balance": "0.00",
                  "topped_up_balance": "10.00"
                }
              ]
            }
        """.trimIndent()

        val result = DeepSeekBalanceClient.parseBalanceJson(json)
        assertInstanceOf(BalanceFetchResult.Success::class.java, result)
        val success = result as BalanceFetchResult.Success
        assertTrue(success.isAvailable)
        assertEquals(1, success.infos.size)
        val info = success.infos.first()
        assertEquals("USD", info.currency)
        assertEquals(BigDecimal("10.00"), info.totalBalance)
        assertEquals(BigDecimal("0.00"), info.grantedBalance)
        assertEquals(BigDecimal("10.00"), info.toppedUpBalance)
    }

    @Test
    fun `parses multiple currencies and ignores unknown fields`() {
        val json = """
            {
              "is_available": false,
              "extra_field": "ignored",
              "balance_infos": [
                {"currency": "CNY", "total_balance": "70.50", "granted_balance": "20.00", "topped_up_balance": "50.50"},
                {"currency": "USD", "total_balance": "1.25", "granted_balance": "0", "topped_up_balance": "1.25"}
              ]
            }
        """.trimIndent()
        val success = DeepSeekBalanceClient.parseBalanceJson(json) as BalanceFetchResult.Success
        assertFalse(success.isAvailable)
        assertEquals(2, success.infos.size)
        assertEquals("CNY", success.infos[0].currency)
        assertEquals(BigDecimal("70.50"), success.infos[0].totalBalance)
        assertEquals(BigDecimal("1.25"), success.infos[1].toppedUpBalance)
    }

    @Test
    fun `malformed JSON and invalid decimal values are reported gracefully`() {
        assertInstanceOf(
            BalanceFetchResult.Malformed::class.java,
            DeepSeekBalanceClient.parseBalanceJson("""{"is_available": true, "balance_infos": [""")
        )
        assertInstanceOf(
            BalanceFetchResult.Malformed::class.java,
            DeepSeekBalanceClient.parseBalanceJson(
                """{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"abc","granted_balance":"0","topped_up_balance":"0"}]}"""
            )
        )
        assertInstanceOf(
            BalanceFetchResult.Malformed::class.java,
            DeepSeekBalanceClient.parseBalanceJson("")
        )
    }

    @Test
    fun `401 response maps to invalid API key state`() {
        withOneShotServer(statusLine = "401 Unauthorized", body = """{"error":{"message":"bad key"}}""") { endpoint, _ ->
            val result = client(endpoint).fetch("test-key-not-real")
            assertInstanceOf(BalanceFetchResult.Unauthorized::class.java, result)
        }
    }

    @Test
    fun `successful HTTP response is parsed and sends bearer token`() {
        val body = """{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"12.40","granted_balance":"0.00","topped_up_balance":"12.40"}]}"""
        withOneShotServer(statusLine = "200 OK", body = body) { endpoint, captured ->
            val result = client(endpoint).fetch("test-key-not-real")
            val success = result as BalanceFetchResult.Success
            assertEquals(BigDecimal("12.40"), success.infos.first().totalBalance)
            assertTrue(captured.get().contains("Authorization: Bearer test-key-not-real"))
        }
    }

    @Test
    fun `network failure is reported without leaking API key`() {
        val port = ServerSocket(0).use { it.localPort }
        val secret = "test-key-not-real-secret"
        val result = client("http://127.0.0.1:$port/user/balance").fetch(secret)
        val network = assertInstanceOf(BalanceFetchResult.NetworkError::class.java, result)
        assertFalse(network.message.contains(secret))
    }

    @Test
    fun `request timeout is reported as network error`() {
        withOneShotServer(
            statusLine = "200 OK",
            body = "{}",
            delayMillis = 1500L
        ) { endpoint, _ ->
            val result = client(endpoint, requestTimeout = Duration.ofMillis(200)).fetch("test-key-not-real")
            val network = assertInstanceOf(BalanceFetchResult.NetworkError::class.java, result)
            assertEquals("Request timed out", network.message)
        }
    }

    private fun client(endpoint: String, requestTimeout: Duration = Duration.ofSeconds(2)): DeepSeekBalanceClient {
        val httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2))
            .build()
        return DeepSeekBalanceClient(httpClient, endpoint, requestTimeout)
    }

    private fun withOneShotServer(
        statusLine: String,
        body: String,
        delayMillis: Long = 0L,
        block: (endpoint: String, capturedRequest: AtomicReference<String>) -> Unit
    ) {
        val server = ServerSocket(0)
        val captured = AtomicReference("")
        val serverThread = thread(isDaemon = true, name = "balance-test-server") {
            try {
                server.accept().use { socket ->
                    socket.soTimeout = 2000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val headers = StringBuilder()
                    while (true) {
                        val line = reader.readLine() ?: break
                        headers.append(line).append('\n')
                        if (line.isEmpty()) break
                    }
                    captured.set(headers.toString())
                    if (delayMillis > 0) Thread.sleep(delayMillis)
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val responseHeaders = "HTTP/1.1 $statusLine\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    val out = socket.getOutputStream()
                    out.write(responseHeaders.toByteArray(Charsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                }
            } catch (_: Exception) {
                // The test may close the server on timeout or early failure.
            }
        }
        try {
            block("http://127.0.0.1:${server.localPort}/user/balance", captured)
        } finally {
            server.close()
            serverThread.join(2000)
        }
    }
}
