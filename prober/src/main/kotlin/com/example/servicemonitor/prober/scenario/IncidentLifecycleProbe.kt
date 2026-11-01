package com.example.servicemonitor.prober.scenario

import com.example.servicemonitor.prober.client.ServiceMonitorApi
import com.example.servicemonitor.prober.client.model.Incident
import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceStatus
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.measurement.Deadline
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeScenario.OPEN_INCIDENT
import com.example.servicemonitor.prober.measurement.ProbeScenario.RESOLVE_INCIDENT
import com.example.servicemonitor.prober.measurement.ScenarioRecorder
import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics

class IncidentLifecycleProbe(
    private val config: ProberConfig,
    private val api: ServiceMonitorApi,
    private val target: ControlledTarget,
    private val recorder: ScenarioRecorder,
    private val metrics: ProbeMetrics,
    private val logger: ProbeLogger,
) {
    fun verifyLifecycle(serviceId: Long, token: String): Boolean {
        val opening = recorder.measure(OPEN_INCIDENT, config.openDeadlineMs) { deadline ->
            target.markUnavailable(token)
            waitForOpenIncident(serviceId, deadline)
        }

        val incident: Incident?
        if (opening.timedOut) {
            incident = observeLateOpening(serviceId)
        } else {
            incident = opening.value
        }
        if (incident == null) {
            metrics.skipScenarios(RESOLVE_INCIDENT)
            return false
        }

        val resolution = recorder.measure(RESOLVE_INCIDENT, config.resolveDeadlineMs) { deadline ->
            target.markHealthy(token)
            waitForResolvedIncident(serviceId, incident.id, deadline)
        }
        if (resolution.timedOut) {
            observeLateRecovery(serviceId, incident.id)
        }

        return opening.succeeded && resolution.succeeded
    }

    private fun waitForOpenIncident(serviceId: Long, deadline: Deadline): Incident {
        while (true) {
            deadline.remainingNanos()
            val state = readState(serviceId, deadline)
            if (state != null) {
                val openIncidents = state.incidents.filter { it.isOpen }
                if (openIncidents.size > 1) {
                    throw ProbeFailure("Multiple open incidents for one service")
                }
                val incident = openIncidents.singleOrNull()
                if (incident != null && state.service.status == ServiceStatus.DOWN) return incident
            }
            deadline.pause(config.pollIntervalMs)
        }
    }

    private fun waitForResolvedIncident(serviceId: Long, incidentId: Long, deadline: Deadline): Incident {
        while (true) {
            deadline.remainingNanos()
            val state = readState(serviceId, deadline)
            if (state != null) {
                val incident = state.incidents.find { it.id == incidentId }
                    ?: throw ProbeFailure("Original incident disappeared before recovery")
                if (!incident.isOpen && state.service.status == ServiceStatus.UP) return incident
            }
            deadline.pause(config.pollIntervalMs)
        }
    }

    private fun readState(serviceId: Long, deadline: Deadline): IncidentState? {
        return try {
            val incidents = api.listIncidents(serviceId, deadline)
            val service = api.getService(serviceId, deadline)
            if (service.id != serviceId) throw ProbeFailure("API returned another service")
            if (incidents.any { it.serviceId != serviceId }) throw ProbeFailure("Incident belongs to another service")
            IncidentState(service, incidents)
        } catch (error: ProbeFailure) {
            if (!error.retryable) throw error
            null
        }
    }

    private fun observeLateOpening(serviceId: Long): Incident? {
        return try {
            val incident = waitForOpenIncident(serviceId, Deadline(config.lateResultWaitMs))
            logger.log("late_incident_observed", "service_id" to serviceId, "incident_id" to incident.id)
            incident
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            logger.log("late_result_not_observed", "service_id" to serviceId, "message" to error.message)
            null
        }
    }

    private fun observeLateRecovery(serviceId: Long, incidentId: Long) {
        try {
            val incident = waitForResolvedIncident(serviceId, incidentId, Deadline(config.lateResultWaitMs))
            logger.log("late_recovery_observed", "service_id" to serviceId, "incident_id" to incident.id)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            logger.log("late_result_not_observed", "service_id" to serviceId, "message" to error.message)
        }
    }

    private data class IncidentState(val service: MonitoredService, val incidents: List<Incident>)
}
