package com.example.servicemonitor.prober.config

import java.net.URI

data class ProberConfig(
    val port: Int = 9500,
    val apiBaseUrl: String = "http://127.0.0.1:8080",
    val targetBaseUrl: String = "http://127.0.0.1:9500",
    val requestTimeoutMs: Long = 2000,
    val crudDeadlineMs: Long = 5000,
    val openDeadlineMs: Long = 20000,
    val resolveDeadlineMs: Long = 15000,
    val lateResultWaitMs: Long = 20000,
    val pollIntervalMs: Long = 500,
    val apiCheckIntervalMs: Long = 5000,
    val cycleIntervalMs: Long = 30000,
    val serviceCheckIntervalSeconds: Int = 5,
    val serviceTimeoutMs: Int = 1000,
    val serviceMaxResponseTimeMs: Int = 500,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): ProberConfig {
            fun number(name: String, fallback: Long, minimum: Long = 1): Long {
                val value = env[name]?.toLongOrNull() ?: if (name in env) error("Invalid $name") else fallback
                require(value in minimum..Int.MAX_VALUE.toLong()) { "Invalid $name" }
                return value
            }
            fun origin(name: String, fallback: String): String {
                val uri = URI(env[name] ?: fallback)
                require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null &&
                    uri.query == null && uri.fragment == null && uri.path in setOf("", "/") &&
                    (uri.port == -1 || uri.port in 1..65535)) { "$name must be an HTTP(S) origin" }
                return uri.toString().removeSuffix("/")
            }
            return ProberConfig(
                port = number("PROBER_PORT", 9500).toInt(),
                apiBaseUrl = origin("PROBER_API_BASE_URL", "http://127.0.0.1:8080"),
                targetBaseUrl = origin("PROBER_TARGET_BASE_URL", "http://127.0.0.1:9500"),
                requestTimeoutMs = number("PROBER_REQUEST_TIMEOUT_MS", 2000),
                crudDeadlineMs = number("PROBER_CRUD_DEADLINE_MS", 5000),
                openDeadlineMs = number("PROBER_OPEN_DEADLINE_MS", 20000),
                resolveDeadlineMs = number("PROBER_RESOLVE_DEADLINE_MS", 15000),
                lateResultWaitMs = number("PROBER_SETTLE_TIMEOUT_MS", 20000),
                pollIntervalMs = number("PROBER_POLL_INTERVAL_MS", 500),
                apiCheckIntervalMs = number("PROBER_API_CHECK_INTERVAL_MS", 5000),
                cycleIntervalMs = number("PROBER_CYCLE_INTERVAL_MS", 30000),
                serviceCheckIntervalSeconds = number("PROBER_SERVICE_CHECK_INTERVAL_SECONDS", 5, 5).toInt(),
                serviceTimeoutMs = number("PROBER_SERVICE_TIMEOUT_MS", 1000).toInt(),
                serviceMaxResponseTimeMs = number("PROBER_SERVICE_MAX_RESPONSE_TIME_MS", 500).toInt(),
            ).also {
                require(it.port <= 65535 && it.serviceMaxResponseTimeMs < it.serviceTimeoutMs) {
                    "Invalid port or response time must be smaller than timeout"
                }
            }
        }
    }
}
