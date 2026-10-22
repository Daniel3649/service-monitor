package com.example.servicemonitor.service

import com.example.servicemonitor.config.HttpClientConfiguration
import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.metrics.ServiceMonitorMetrics
import com.sun.net.httpserver.HttpServer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpCheckServiceTests {
    private lateinit var server: HttpServer
    private lateinit var httpClient: HttpClient
    private lateinit var httpCheckService: HttpCheckService
    private val executor = Executors.newCachedThreadPool()
    private val registry = SimpleMeterRegistry()
    private val metrics = ServiceMonitorMetrics(registry)

    @BeforeEach
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.start()
        httpClient = HttpClientConfiguration().httpClient()
        httpCheckService = HttpCheckService(httpClient, metrics)
    }

    @AfterEach
    fun tearDown() {
        httpClient.shutdownNow()
        server.stop(0)
        executor.shutdownNow()
        registry.close()
    }

    @Test
    fun `expected fast response succeeds without changing service state`() {
        var requestMethod: String? = null
        server.createContext("/health") { exchange ->
            requestMethod = exchange.requestMethod
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        val service = service()
        val nextCheckAt = service.nextCheckAt
        val before = Instant.now()

        val result = httpCheckService.check(service)

        assertEquals("GET", requestMethod)
        assertEquals(CheckResultStatus.SUCCESS, result.result)
        assertEquals(200.toShort(), result.httpStatusCode)
        assertTrue(result.responseTimeMs >= 0)
        assertTrue(result.checkedAt >= before && result.checkedAt <= Instant.now())
        assertNull(result.errorMessage)
        assertEquals(ServiceStatus.UNKNOWN, service.status)
        assertNull(service.lastCheckedAt)
        assertEquals(nextCheckAt, service.nextCheckAt)
        assertRecorded(result)
    }

    @Test
    fun `configured expected error code also succeeds`() {
        respond(503)

        val result = httpCheckService.check(service(expectedStatusCode = 503))

        assertEquals(CheckResultStatus.SUCCESS, result.result)
        assertEquals(503.toShort(), result.httpStatusCode)
        assertNull(result.errorMessage)
    }

    @Test
    fun `unexpected HTTP code fails and preserves response data`() {
        respond(500)

        val result = httpCheckService.check(service())

        assertEquals(CheckResultStatus.FAILURE, result.result)
        assertEquals(500.toShort(), result.httpStatusCode)
        assertTrue(result.responseTimeMs >= 0)
        assertEquals("Expected HTTP 200, received 500", result.errorMessage)
        assertRecorded(result)
    }

    @Test
    fun `expected slow response is degraded`() {
        respond(200, delayMs = 200)

        val result = httpCheckService.check(service(maxResponseTimeMs = 50))

        assertEquals(CheckResultStatus.DEGRADED, result.result)
        assertEquals(200.toShort(), result.httpStatusCode)
        assertTrue(result.responseTimeMs >= 200)
        assertTrue(assertNotNull(result.errorMessage).contains("exceeded 50 ms"))
        assertRecorded(result)
    }

    @Test
    fun `unexpected code takes priority over slow response`() {
        respond(500, delayMs = 200)

        val result = httpCheckService.check(service(maxResponseTimeMs = 50))

        assertEquals(CheckResultStatus.FAILURE, result.result)
        assertEquals(500.toShort(), result.httpStatusCode)
    }

    @Test
    fun `each check uses the service timeout`() {
        respond(200, delayMs = 500)

        val result = httpCheckService.check(service(timeoutMs = 100, maxResponseTimeMs = 50))

        assertEquals(CheckResultStatus.FAILURE, result.result)
        assertNull(result.httpStatusCode)
        assertTrue(result.responseTimeMs >= 50)
        assertEquals("Request timed out after 100 ms", result.errorMessage)
        assertRecorded(result)
    }

    @Test
    fun `redirect is checked without requesting its target`() {
        val targetRequests = AtomicInteger()
        server.createContext("/health") { exchange ->
            exchange.responseHeaders.add("Location", "/target")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/target") { exchange ->
            targetRequests.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }

        val result = httpCheckService.check(service(expectedStatusCode = 302))

        assertEquals(CheckResultStatus.SUCCESS, result.result)
        assertEquals(302.toShort(), result.httpStatusCode)
        assertEquals(0, targetRequests.get())
    }

    @Test
    fun `check completes after headers without waiting for response body`() {
        val releaseBody = CountDownLatch(1)
        server.createContext("/health") { exchange ->
            try {
                exchange.sendResponseHeaders(200, 1)
                exchange.responseBody.flush()
                releaseBody.await()
            } finally {
                exchange.close()
            }
        }

        val check = executor.submit<HttpCheckResult> {
            httpCheckService.check(service())
        }
        try {
            assertEquals(CheckResultStatus.SUCCESS, check.get(2, TimeUnit.SECONDS).result)
        } finally {
            releaseBody.countDown()
        }
    }

    @Test
    fun `connection error returns failure instead of throwing`() {
        val service = service()
        server.stop(0)

        val result = httpCheckService.check(service)

        assertEquals(CheckResultStatus.FAILURE, result.result)
        assertNull(result.httpStatusCode)
        assertTrue(result.responseTimeMs >= 0)
        assertTrue(assertNotNull(result.errorMessage).isNotBlank())
        assertRecorded(result)
    }

    @Test
    fun `unsupported URL returns failure`() {
        val result = httpCheckService.check(service().apply { url = "ftp://example.com/health" })

        assertEquals(CheckResultStatus.FAILURE, result.result)
        assertNull(result.httpStatusCode)
        assertNotNull(result.errorMessage)
        assertRecorded(result)
    }

    @Test
    fun `interruption is propagated and interrupt flag is restored`() {
        val client = mock(HttpClient::class.java)
        `when`(client.send(any(HttpRequest::class.java), any<HttpResponse.BodyHandler<InputStream>>()))
            .thenThrow(InterruptedException("Worker is stopping"))

        try {
            assertFailsWith<InterruptedException> { HttpCheckService(client, metrics).check(service()) }
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals(0L, registry.find("service.monitor.check.duration").timers().sumOf { it.count() })
        } finally {
            Thread.interrupted()
        }
    }

    private fun assertRecorded(result: HttpCheckResult) {
        val timer = registry.get("service.monitor.check.duration")
            .tag("result", result.result.name.lowercase(java.util.Locale.ROOT))
            .timer()
        assertEquals(1L, timer.count())
        assertEquals(result.responseTimeMs.toDouble(), timer.totalTime(TimeUnit.MILLISECONDS), 0.000001)
        assertEquals(1L, registry.find("service.monitor.check.duration").timers().sumOf { it.count() })
    }

    private fun respond(statusCode: Int, delayMs: Long = 0) {
        server.createContext("/health") { exchange ->
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                exchange.sendResponseHeaders(statusCode, -1)
            } finally {
                exchange.close()
            }
        }
    }

    private fun service(
        expectedStatusCode: Short = 200,
        timeoutMs: Int = 3000,
        maxResponseTimeMs: Int = 2000
    ) = MonitoredServiceEntity(
        name = "API",
        url = "http://127.0.0.1:${server.address.port}/health",
        expectedStatusCode = expectedStatusCode,
        timeoutMs = timeoutMs,
        maxResponseTimeMs = maxResponseTimeMs
    )
}
