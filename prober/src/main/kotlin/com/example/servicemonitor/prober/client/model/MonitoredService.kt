package com.example.servicemonitor.prober.client.model

data class MonitoredService(
    val id: Long,
    val name: String,
    val url: String,
    val status: ServiceStatus,
    val expectedStatusCode: Int? = null,
    val checkIntervalSeconds: Int? = null,
    val timeoutMs: Int? = null,
    val maxResponseTimeMs: Int? = null,
) {
    init {
        require(id > 0) { "Service ID must be positive" }
    }

    fun matches(settings: ServiceSettings): Boolean =
        name == settings.name &&
            url == settings.url &&
            expectedStatusCode == settings.expectedStatusCode &&
            checkIntervalSeconds == settings.checkIntervalSeconds &&
            timeoutMs == settings.timeoutMs &&
            maxResponseTimeMs == settings.maxResponseTimeMs
}
