package com.example.servicemonitor.prober.client

import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceStatus
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.http.ProbeHttpServer
import com.example.servicemonitor.prober.measurement.Deadline
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.example.servicemonitor.prober.observability.ProbeMetrics
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.*

class HttpServiceMonitorApiTests {
    @Test fun `default configuration agrees with SLOs`() {
        val config = ProberConfig.fromEnv(emptyMap())
        assertEquals(20000, config.openDeadlineMs)
        assertEquals(15000, config.resolveDeadlineMs)
        assertEquals(5, config.serviceCheckIntervalSeconds)
        assertTrue(config.serviceMaxResponseTimeMs < config.serviceTimeoutMs)
    }

    @Test fun `invalid configuration is rejected`() {
        for (env in listOf(
            mapOf("PROBER_OPEN_DEADLINE_MS" to "0"), mapOf("PROBER_POLL_INTERVAL_MS" to "-1"),
            mapOf("PROBER_PORT" to "65536"), mapOf("PROBER_REQUEST_TIMEOUT_MS" to "NaN"),
            mapOf("PROBER_SERVICE_CHECK_INTERVAL_SECONDS" to "4"),
            mapOf("PROBER_SERVICE_TIMEOUT_MS" to "500", "PROBER_SERVICE_MAX_RESPONSE_TIME_MS" to "500"),
            mapOf("PROBER_API_BASE_URL" to "file:///tmp"), mapOf("PROBER_API_BASE_URL" to "http://example.com/api"),
            mapOf("PROBER_API_BASE_URL" to "http://user:password@example.com"),
            mapOf("PROBER_TARGET_BASE_URL" to "http://example.com/?test=1"),
        )) assertFails { ProberConfig.fromEnv(env) }
    }

    @Test fun `target changes status independently of health and metrics`() {
        val target = ControlledTarget()
        ProbeHttpServer(0, ProbeMetrics(), target).use { server ->
            server.start()
            HttpClient.newHttpClient().use { client ->
                fun request(path: String, method: String = "GET") = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port}$path"))
                        .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
                val token = "11111111-1111-1111-1111-111111111111"
                assertEquals(200, request("/target/$token").statusCode())
                target.markUnavailable(token)
                assertEquals(503, request("/target/$token").statusCode())
                assertEquals(200, request("/healthz").statusCode())
                val scrape = request("/metrics")
                assertTrue(scrape.headers().firstValue("content-type").get().startsWith("text/plain; version=0.0.4"))
                assertContains(scrape.body(), "service_monitor_business_probe_scenario_outcomes_total")
                target.markHealthy(token)
                assertEquals(200, request("/target/$token").statusCode())
                assertEquals(404, request("/target/not-a-token").statusCode())
                assertEquals(405, request("/target/$token", "POST").statusCode())
                assertEquals("", request("/healthz", "HEAD").body())
            }
        }
    }

    @Test fun `typed client accepts valid DTOs and ignores unrelated fields`() {
        withResponse("""[{"id":1,"name":"test","url":"http://test","status":"UP","lastCheckedAt":null}]""") { api ->
            assertEquals(listOf(MonitoredService(1, "test", "http://test", ServiceStatus.UP)), api.listServices())
        }
        withResponse("""{"code":"SERVICE_NOT_FOUND"}""", status = 404) { api -> api.verifyServiceDeleted(1, Deadline(1000)) }
    }

    @Test fun `wrong status HTML malformed JSON and redirects fail the check`() {
        for (status in listOf(503, 302)) withResponse("[]", status = status) { api ->
            assertFailsWith<ProbeFailure> { api.listServices() }
        }
        withResponse("<html>fallback</html>", contentType = "text/html") { api ->
            assertFailsWith<ProbeFailure> { api.listServices() }
        }
        for (body in listOf("{", "[] {}")) withResponse(body) { api -> assertFailsWith<ProbeFailure> { api.listServices() } }
    }

    @Test fun `missing and invalid fields are not silently converted into valid services`() {
        for (body in listOf(
            "null", "[null]", "{}",
            """[{"name":"test","url":"http://test","status":"UP"}]""",
            """[{"id":1.5,"name":"test","url":"http://test","status":"UP"}]""",
            """[{"id":"1","name":"test","url":"http://test","status":"UP"}]""",
            """[{"id":1,"name":null,"url":"http://test","status":"UP"}]""",
            """[{"id":1,"name":"test","url":"http://test","status":"INVALID"}]""",
        )) withResponse(body) { api -> assertFailsWith<ProbeFailure>(body) { api.listServices() } }
    }

    @Test fun `invalid incident timestamps IDs and missing resolution field fail validation`() {
        for (body in listOf(
            "[null]",
            """[{"id":1,"serviceId":1,"startedAt":"invalid","resolvedAt":null}]""",
            """[{"id":1,"startedAt":"2026-10-30T12:00:00Z","resolvedAt":null}]""",
            """[{"id":1,"serviceId":1,"startedAt":"2026-10-30T12:00:00Z"}]""",
            """[{"id":1,"serviceId":1,"startedAt":"2026-10-30T12:00:00Z","resolvedAt":"2026-10-30T11:00:00Z"}]""",
        )) withResponse(body) { api -> assertFailsWith<ProbeFailure>(body) { api.listIncidents() } }
    }

    @Test fun `request and scenario timeouts include stalled response bodies`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = executor
        server.createContext("/") { exchange -> exchange.use {
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write('['.code)
            exchange.responseBody.flush()
            release.await()
        } }
        server.start()
        try {
            val config = ProberConfig(apiBaseUrl = "http://127.0.0.1:${server.address.port}", requestTimeoutMs = 150)
            HttpServiceMonitorApi(config).use { api ->
                assertEquals(ProbeOutcome.TIMEOUT, assertFailsWith<ProbeFailure> { api.listServices() }.outcome)
                assertEquals(ProbeOutcome.TIMEOUT, assertFailsWith<ProbeFailure> { api.getService(1, Deadline(10)) }.outcome)
            }
        } finally {
            release.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private fun withResponse(body: String, status: Int = 200, contentType: String = "application/json", check: (HttpServiceMonitorApi) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> exchange.use {
            exchange.responseHeaders.set("Content-Type", contentType)
            if (status == 302) exchange.responseHeaders.set("Location", "/redirected")
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        } }
        server.start()
        try {
            HttpServiceMonitorApi(ProberConfig(apiBaseUrl = "http://127.0.0.1:${server.address.port}")).use(check)
        } finally { server.stop(0) }
    }
}
