package com.example.servicemonitor.prober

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

class HttpTests {
    @Test fun `default configuration agrees with SLOs`() {
        val config = Config.fromEnv(emptyMap())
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
        )) assertFails { Config.fromEnv(env) }
    }

    @Test fun `target changes status independently of health and metrics`() {
        val target = Target()
        val metrics = Metrics(Config())
        ProbeServer(0, metrics, target).use { server ->
            server.start()
            HttpClient.newHttpClient().use { client ->
                fun request(path: String, method: String = "GET") = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port}$path"))
                        .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
                val token = "11111111-1111-1111-1111-111111111111"
                assertEquals(200, request("/target/$token").statusCode())
                target.fail(token)
                assertEquals(503, request("/target/$token").statusCode())
                assertEquals(200, request("/healthz").statusCode())
                val scrape = request("/metrics")
                assertTrue(scrape.headers().firstValue("content-type").get().startsWith("text/plain; version=0.0.4"))
                assertContains(scrape.body(), "target_requests_total{application=\"service-monitor-business-prober\",result=\"failure\"} 1")
                target.recover(token)
                assertEquals(200, request("/target/$token").statusCode())
                assertEquals(404, request("/target/not-a-token").statusCode())
                assertEquals(405, request("/target/$token", "POST").statusCode())
                assertEquals("", request("/healthz", "HEAD").body())
            }
        }
    }

    @Test fun `HTTP client rejects bad status HTML JSON and redirects and times out stalled bodies`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = executor
        server.createContext("/") { exchange -> exchange.use {
            val path = exchange.requestURI.path
            exchange.responseHeaders.set("Content-Type", if (path == "/html") "text/html" else "application/json")
            if (path == "/redirect") exchange.responseHeaders.set("Location", "/html")
            val status = when (path) { "/status" -> 503; "/redirect" -> 302; "/gone" -> 404; else -> 200 }
            exchange.sendResponseHeaders(status, 0)
            exchange.responseBody.write((if (path == "/gone") "{\"code\":\"SERVICE_NOT_FOUND\"}" else "{").toByteArray())
            exchange.responseBody.flush()
            if (path == "/slow") release.await()
        } }
        server.start()
        try {
            val config = Config(apiBaseUrl = "http://127.0.0.1:${server.address.port}", requestTimeoutMs = 150)
            HttpApi(config).use { api ->
                for (path in listOf("/status", "/html", "/json", "/redirect")) assertFailsWith<ProbeError> { api.request("GET", path) }
                assertEquals("SERVICE_NOT_FOUND", api.request("GET", "/gone", expectedStatus = 404).path("code").asText())
                assertEquals(Outcome.TIMEOUT, assertFailsWith<ProbeError> { api.request("GET", "/slow") }.outcome)
                assertEquals(Outcome.TIMEOUT, assertFailsWith<ProbeError> { api.request("GET", "/slow", deadline = Deadline(10)) }.outcome)
            }
        } finally { release.countDown(); server.stop(0); executor.shutdownNow() }
    }

    @Test fun `invalid incident correlation and timestamps fail validation`() {
        for (text in listOf(
            """[{"id":1,"serviceId":1,"startedAt":"invalid","resolvedAt":null}]""",
            """[{"id":1,"startedAt":"2026-10-30T12:00:00Z","resolvedAt":null}]""",
            """[{"id":1,"serviceId":1,"startedAt":"2026-10-30T12:00:00Z","resolvedAt":"2026-10-30T11:00:00Z"}]""",
        )) assertFailsWith<ProbeError> { validateIncidents(json.readTree(text)) }
    }
}
