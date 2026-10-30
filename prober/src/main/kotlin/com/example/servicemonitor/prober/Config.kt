package com.example.servicemonitor.prober

import java.net.URI
import java.util.concurrent.TimeUnit

data class Config(
    val port: Int = 9500,
    val apiBaseUrl: String = "http://127.0.0.1:8080",
    val targetBaseUrl: String = "http://127.0.0.1:9500",
    val requestTimeoutMs: Long = 2000,
    val crudDeadlineMs: Long = 5000,
    val openDeadlineMs: Long = 20000,
    val resolveDeadlineMs: Long = 15000,
    val settleTimeoutMs: Long = 20000,
    val pollIntervalMs: Long = 500,
    val apiCheckIntervalMs: Long = 5000,
    val cycleIntervalMs: Long = 30000,
    val serviceCheckIntervalSeconds: Int = 5,
    val serviceTimeoutMs: Int = 1000,
    val serviceMaxResponseTimeMs: Int = 500,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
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
            return Config(
                number("PROBER_PORT", 9500).toInt(),
                origin("PROBER_API_BASE_URL", "http://127.0.0.1:8080"),
                origin("PROBER_TARGET_BASE_URL", "http://127.0.0.1:9500"),
                number("PROBER_REQUEST_TIMEOUT_MS", 2000), number("PROBER_CRUD_DEADLINE_MS", 5000),
                number("PROBER_OPEN_DEADLINE_MS", 20000), number("PROBER_RESOLVE_DEADLINE_MS", 15000),
                number("PROBER_SETTLE_TIMEOUT_MS", 20000), number("PROBER_POLL_INTERVAL_MS", 500),
                number("PROBER_API_CHECK_INTERVAL_MS", 5000), number("PROBER_CYCLE_INTERVAL_MS", 30000),
                number("PROBER_SERVICE_CHECK_INTERVAL_SECONDS", 5, 5).toInt(),
                number("PROBER_SERVICE_TIMEOUT_MS", 1000).toInt(),
                number("PROBER_SERVICE_MAX_RESPONSE_TIME_MS", 500).toInt(),
            ).also {
                require(it.port <= 65535 && it.serviceMaxResponseTimeMs < it.serviceTimeoutMs) {
                    "Invalid port or response time must be smaller than timeout"
                }
            }
        }
    }
}

// Wall clock changes must not affect scenario deadlines.
class Deadline(milliseconds: Long) {
    private val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(milliseconds)
    fun remainingNanos(): Long {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        return (end - System.nanoTime()).also {
            if (it <= 0) throw ProbeError("Scenario deadline exceeded", Outcome.TIMEOUT)
        }
    }
    fun pause(milliseconds: Long) {
        TimeUnit.NANOSECONDS.sleep(minOf(remainingNanos(), TimeUnit.MILLISECONDS.toNanos(milliseconds)))
    }
}
