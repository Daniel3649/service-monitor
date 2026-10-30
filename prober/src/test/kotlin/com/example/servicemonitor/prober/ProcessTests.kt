package com.example.servicemonitor.prober

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ProcessTests {
    @TempDir lateinit var directory: Path

    private fun launch(port: Int, vararg args: String): Pair<Process, Path> {
        val output = directory.resolve("probe-$port.log")
        val process = ProcessBuilder(listOf("${System.getProperty("java.home")}/bin/java", "-cp",
            System.getProperty("prober.runtimeClasspath"), "com.example.servicemonitor.prober.MainKt") + args).apply {
            environment().putAll(mapOf("PROBER_PORT" to port.toString(), "PROBER_API_BASE_URL" to "http://127.0.0.1:1",
                "PROBER_REQUEST_TIMEOUT_MS" to "100", "PROBER_API_CHECK_INTERVAL_MS" to "50", "PROBER_CYCLE_INTERVAL_MS" to "50"))
            redirectErrorStream(true); redirectOutput(output.toFile())
        }.start()
        return process to output
    }

    @Test fun `once reports failed API with exit one and closes all threads`() {
        val port = ServerSocket(0).use { it.localPort }
        val (process, output) = launch(port, "--once")
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Process did not exit")
            assertEquals(1, process.exitValue(), Files.readString(output))
            val log = Files.readString(output)
            assertContains(log, "scenario_failed")
            assertContains(log, "prober_stopped")
        } finally { process.destroyForcibly().waitFor() }
    }

    @Test fun `continuous probe exports API errors and health then stops on SIGTERM`() {
        val port = ServerSocket(0).use { it.localPort }
        val (process, output) = launch(port)
        try {
            HttpClient.newHttpClient().use { client ->
                fun get(path: String) = client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    .timeout(Duration.ofSeconds(1)).build(), HttpResponse.BodyHandlers.ofString())
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                var scrape = ""
                while (System.nanoTime() < deadline) {
                    if (!process.isAlive) fail(Files.readString(output))
                    scrape = try { get("/metrics").body() } catch (_: java.io.IOException) { "" }
                    val count = scrape.lineSequence().find { it.startsWith("service_monitor_business_probe_api_checks_total{") &&
                        it.contains("outcome=\"error\"") }?.substringAfterLast(' ')?.toDoubleOrNull() ?: 0.0
                    if (count > 0) break
                    Thread.sleep(50)
                }
                assertTrue(scrape.lineSequence().any { it.startsWith("service_monitor_business_probe_api_checks_total{") &&
                    it.contains("outcome=\"error\"") && it.substringAfterLast(' ').toDouble() > 0 }, Files.readString(output))
                assertEquals(200, get("/healthz").statusCode())
            }
            process.destroy()
            assertTrue(process.waitFor(12, TimeUnit.SECONDS), "SIGTERM did not stop the process")
            assertContains(Files.readString(output), "prober_stopped")
        } finally { process.destroyForcibly().waitFor() }
    }
}
