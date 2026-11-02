package com.example.servicemonitor.prober.scenario

import com.example.servicemonitor.prober.client.ServiceMonitorApi
import com.example.servicemonitor.prober.client.model.Incident
import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceSettings
import com.example.servicemonitor.prober.client.model.ServiceStatus
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.measurement.Deadline
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeOutcome
import java.time.Instant
import kotlin.test.assertFalse

class FakeServiceMonitorApi(private val target: ControlledTarget) : ServiceMonitorApi {
    val services = linkedMapOf<Long, MonitoredService>()
    var incident: Incident? = null
    var incidentReadDelayMs = 0L
    var workerRunning = true
    var ignoreUpdates = false
    var preventRecovery = false
    var preventOpening = false
    var unavailable = false
    var loseCreationResponse = false
    var returnWrongServiceId = false
    var returnWrongIncidentServiceId = false
    var deletionVerified = false

    private fun checkAvailability() {
        if (unavailable) throw ProbeFailure("HTTP 503", retryable = true)
    }

    override fun listServices(): List<MonitoredService> {
        checkAvailability()
        return services.values.toList()
    }

    override fun createService(settings: ServiceSettings, deadline: Deadline): MonitoredService {
        checkAvailability()
        val service = MonitoredService(1, settings.name, settings.url, ServiceStatus.UNKNOWN,
            settings.expectedStatusCode, settings.checkIntervalSeconds, settings.timeoutMs, settings.maxResponseTimeMs)
        services[service.id] = service
        if (loseCreationResponse) throw ProbeFailure("Request timed out", ProbeOutcome.TIMEOUT, retryable = true)
        return service
    }

    override fun getService(serviceId: Long, deadline: Deadline): MonitoredService {
        checkAvailability()
        updateWorkerState(serviceId)
        val service = services.getValue(serviceId)
        return if (returnWrongServiceId) service.copy(id = serviceId + 100) else service
    }

    override fun updateService(serviceId: Long, settings: ServiceSettings, deadline: Deadline): MonitoredService {
        checkAvailability()
        if (!ignoreUpdates) services[serviceId] = services.getValue(serviceId).copy(name = settings.name)
        return services.getValue(serviceId)
    }

    override fun deleteService(serviceId: Long, deadline: Deadline?) {
        checkAvailability()
        services.remove(serviceId)
    }

    override fun verifyServiceDeleted(serviceId: Long, deadline: Deadline) {
        assertFalse(serviceId in services)
        deletionVerified = true
    }

    override fun listIncidents(serviceId: Long?, deadline: Deadline?): List<Incident> {
        if (incidentReadDelayMs > 0) Thread.sleep(incidentReadDelayMs)
        checkAvailability()
        if (serviceId != null) updateWorkerState(serviceId)
        val currentIncident = incident ?: return emptyList()
        if (returnWrongIncidentServiceId) return listOf(currentIncident.copy(serviceId = currentIncident.serviceId + 100))
        val token = services[currentIncident.serviceId]?.url?.substringAfterLast('/')
        if (preventRecovery && token != null && !target.isUnavailable(token)) {
            return listOf(currentIncident, currentIncident.copy(id = 43, resolvedAt = currentIncident.startedAt.plusSeconds(60)))
        }
        return listOf(currentIncident)
    }

    private fun updateWorkerState(serviceId: Long) {
        if (!workerRunning) return
        val service = services.getValue(serviceId)
        val token = service.url.substringAfterLast('/')
        if (!preventOpening && target.isUnavailable(token)) {
            incident = incident ?: Incident(42, serviceId, Instant.parse("2026-10-30T12:00:00Z"), null)
            services[serviceId] = service.copy(status = ServiceStatus.DOWN)
        } else if (incident != null && !target.isUnavailable(token)) {
            services[serviceId] = service.copy(status = ServiceStatus.UP)
            if (!preventRecovery) incident = incident!!.copy(resolvedAt = incident!!.startedAt.plusSeconds(60))
        }
    }
}
