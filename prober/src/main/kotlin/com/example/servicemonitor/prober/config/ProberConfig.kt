package com.example.servicemonitor.prober.config

import java.net.URI

data class ProberConfig(
    val port: Int = 9500,
    val apiBaseUrl: String = "http://127.0.0.1:8080",
    val targetBaseUrl: String = "http://127.0.0.1:9500",
    val requestTimeoutMs: Long = 2000,
    val crudTimeoutMs: Long = 5000,
    val incidentTimeoutMs: Long = 120000,
    val pollIntervalMs: Long = 500,
    val apiCheckIntervalMs: Long = 5000,
    val cycleIntervalMs: Long = 30000,
    val serviceCheckIntervalSeconds: Int = 5,
    val serviceTimeoutMs: Int = 1000,
    val serviceMaxResponseTimeMs: Int = 500,
) {
    init {
        require(port in 1..65535) { "PROBER_PORT must be between 1 and 65535" }
        require(serviceCheckIntervalSeconds >= 5) { "PROBER_SERVICE_CHECK_INTERVAL_SECONDS must be at least 5" }
        require(serviceMaxResponseTimeMs < serviceTimeoutMs) {
            "PROBER_SERVICE_MAX_RESPONSE_TIME_MS must be smaller than PROBER_SERVICE_TIMEOUT_MS"
        }
    }

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): ProberConfig {
            val defaults = ProberConfig()
            return ProberConfig(
                port = env.readInt("PROBER_PORT", defaults.port),
                apiBaseUrl = env.readOrigin("PROBER_API_BASE_URL", defaults.apiBaseUrl),
                targetBaseUrl = env.readOrigin("PROBER_TARGET_BASE_URL", defaults.targetBaseUrl),
                requestTimeoutMs = env.readLong("PROBER_REQUEST_TIMEOUT_MS", defaults.requestTimeoutMs),
                crudTimeoutMs = env.readLong("PROBER_CRUD_TIMEOUT_MS", defaults.crudTimeoutMs),
                incidentTimeoutMs = env.readLong("PROBER_INCIDENT_TIMEOUT_MS", defaults.incidentTimeoutMs),
                pollIntervalMs = env.readLong("PROBER_POLL_INTERVAL_MS", defaults.pollIntervalMs),
                apiCheckIntervalMs = env.readLong("PROBER_API_CHECK_INTERVAL_MS", defaults.apiCheckIntervalMs),
                cycleIntervalMs = env.readLong("PROBER_CYCLE_INTERVAL_MS", defaults.cycleIntervalMs),
                serviceCheckIntervalSeconds = env.readInt("PROBER_SERVICE_CHECK_INTERVAL_SECONDS", defaults.serviceCheckIntervalSeconds),
                serviceTimeoutMs = env.readInt("PROBER_SERVICE_TIMEOUT_MS", defaults.serviceTimeoutMs),
                serviceMaxResponseTimeMs = env.readInt("PROBER_SERVICE_MAX_RESPONSE_TIME_MS", defaults.serviceMaxResponseTimeMs),
            )
        }

        private fun Map<String, String>.readInt(name: String, default: Int): Int =
            readLong(name, default.toLong()).toInt()

        private fun Map<String, String>.readLong(name: String, default: Long): Long {
            val rawValue = this[name] ?: return default
            val value = rawValue.toLongOrNull()
            require(value != null && value in 1..Int.MAX_VALUE.toLong()) {
                "$name must be a positive integer no greater than ${Int.MAX_VALUE}"
            }
            return value
        }

        private fun Map<String, String>.readOrigin(name: String, default: String): String {
            val uri = URI(this[name] ?: default)
            require(uri.scheme in setOf("http", "https") && uri.host != null) {
                "$name must be an HTTP(S) URL with a host"
            }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path in setOf("", "/")) {
                "$name must contain only the scheme, host and optional port"
            }
            require(uri.port == -1 || uri.port in 1..65535) { "$name has an invalid port" }
            return uri.toString().removeSuffix("/")
        }
    }
}
