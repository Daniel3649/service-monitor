package com.example.servicemonitor.prober

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class ServiceSettings(
    val name: String,
    val url: String,
    val expectedStatusCode: Int,
    val checkIntervalSeconds: Int,
    val timeoutMs: Int,
    val maxResponseTimeMs: Int,
)

enum class ServiceStatus { UNKNOWN, UP, DOWN, DEGRADED }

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
    init { require(id > 0) { "Service ID must be positive" } }

    fun matches(settings: ServiceSettings): Boolean =
        name == settings.name && url == settings.url && expectedStatusCode == settings.expectedStatusCode &&
            checkIntervalSeconds == settings.checkIntervalSeconds && timeoutMs == settings.timeoutMs &&
            maxResponseTimeMs == settings.maxResponseTimeMs
}

data class Incident(
    val id: Long,
    val serviceId: Long,
    val startedAt: Instant,
    @param:JsonProperty(required = true) val resolvedAt: Instant?,
) {
    init {
        require(id > 0 && serviceId > 0) { "Incident and service IDs must be positive" }
        require(resolvedAt == null || resolvedAt >= startedAt) { "Incident closed before it started" }
    }

    val isOpen: Boolean get() = resolvedAt == null
}

interface ServiceMonitorApi {
    fun listServices(): List<MonitoredService>
    fun getService(serviceId: Long, deadline: Deadline): MonitoredService
    fun createService(settings: ServiceSettings, deadline: Deadline): MonitoredService
    fun updateService(serviceId: Long, settings: ServiceSettings, deadline: Deadline): MonitoredService
    fun deleteService(serviceId: Long, deadline: Deadline? = null)
    fun verifyServiceDeleted(serviceId: Long, deadline: Deadline)
    fun listIncidents(serviceId: Long? = null, deadline: Deadline? = null): List<Incident>
}
