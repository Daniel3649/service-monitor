package com.example.servicemonitor.prober.config

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class ProberConfigTests {
    @Test fun `default configuration limits observation without incident latency SLOs`() {
        val config = ProberConfig.fromEnv(emptyMap())
        assertEquals(ProberConfig(), config)
        assertEquals(120000, config.incidentTimeoutMs)
        assertEquals(5, config.serviceCheckIntervalSeconds)
        assertTrue(config.serviceMaxResponseTimeMs < config.serviceTimeoutMs)
    }

    @Test fun `invalid configuration is rejected`() {
        for (env in listOf(
            mapOf("PROBER_INCIDENT_TIMEOUT_MS" to "0"), mapOf("PROBER_POLL_INTERVAL_MS" to "-1"),
            mapOf("PROBER_PORT" to "65536"), mapOf("PROBER_REQUEST_TIMEOUT_MS" to "NaN"),
            mapOf("PROBER_SERVICE_CHECK_INTERVAL_SECONDS" to "4"),
            mapOf("PROBER_SERVICE_TIMEOUT_MS" to "500", "PROBER_SERVICE_MAX_RESPONSE_TIME_MS" to "500"),
            mapOf("PROBER_API_BASE_URL" to "file:///tmp"), mapOf("PROBER_API_BASE_URL" to "http://example.com/api"),
            mapOf("PROBER_API_BASE_URL" to "http://user:password@example.com"),
            mapOf("PROBER_TARGET_BASE_URL" to "http://example.com/?test=1"),
            mapOf("PROBER_TARGET_BASE_URL" to "http://example.com:0"),
            mapOf("PROBER_TARGET_BASE_URL" to "http://example.com:65536"),
            mapOf("PROBER_PORT" to ""),
            mapOf("PROBER_PORT" to "2147483648"),
            mapOf("PROBER_REQUEST_TIMEOUT_MS" to "2147483648"),
        )) assertFails { ProberConfig.fromEnv(env) }
    }

    @Test fun `environment overrides every setting and normalizes origin URLs`() {
        val env = mapOf(
            "PROBER_PORT" to "9600",
            "PROBER_API_BASE_URL" to "http://localhost:9000/",
            "PROBER_TARGET_BASE_URL" to "http://localhost:9600/",
            "PROBER_REQUEST_TIMEOUT_MS" to "100",
            "PROBER_CRUD_TIMEOUT_MS" to "600",
            "PROBER_INCIDENT_TIMEOUT_MS" to "3000",
            "PROBER_POLL_INTERVAL_MS" to "10",
            "PROBER_API_CHECK_INTERVAL_MS" to "1000",
            "PROBER_CYCLE_INTERVAL_MS" to "2000",
            "PROBER_SERVICE_CHECK_INTERVAL_SECONDS" to "10",
            "PROBER_SERVICE_TIMEOUT_MS" to "1500",
            "PROBER_SERVICE_MAX_RESPONSE_TIME_MS" to "1000",
        )
        val expected = ProberConfig(
            port = 9600,
            apiBaseUrl = "http://localhost:9000",
            targetBaseUrl = "http://localhost:9600",
            requestTimeoutMs = 100,
            crudTimeoutMs = 600,
            incidentTimeoutMs = 3000,
            pollIntervalMs = 10,
            apiCheckIntervalMs = 1000,
            cycleIntervalMs = 2000,
            serviceCheckIntervalSeconds = 10,
            serviceTimeoutMs = 1500,
            serviceMaxResponseTimeMs = 1000,
        )
        assertEquals(expected, ProberConfig.fromEnv(env))
    }
}
