package com.example.servicemonitor.prober

import com.example.servicemonitor.prober.ProbeScenario.CREATE_SERVICE
import com.example.servicemonitor.prober.ProbeScenario.DELETE_SERVICE
import com.example.servicemonitor.prober.ProbeScenario.OPEN_INCIDENT
import com.example.servicemonitor.prober.ProbeScenario.RESOLVE_INCIDENT
import com.example.servicemonitor.prober.ProbeScenario.UPDATE_SERVICE
import java.util.UUID

class BusinessProbe(
    private val config: ProberConfig,
    private val api: ServiceMonitorApi,
    private val metrics: ProbeMetrics,
    private val target: ControlledTarget,
    private val logger: ProbeLogger = ProbeLogger.NONE,
) {
    private val recorder = ScenarioRecorder(metrics, logger)

    private class TestService(val token: String, val settings: ServiceSettings) {
        var id: Long? = null
    }

    fun runCycle(): Boolean {
        deleteLeftoverTestServices()
        val testService = newTestService()
        val businessChecksSucceeded: Boolean
        val deletionSucceeded: Boolean

        try {
            businessChecksSucceeded = verifyBusinessOperations(testService)
        } finally {
            target.markHealthy(testService.token)
            deletionSucceeded = deleteTestService(testService.id)
        }
        return businessChecksSucceeded && deletionSucceeded
    }

    private fun verifyBusinessOperations(testService: TestService): Boolean {
        val creation = recorder.measure(CREATE_SERVICE, config.crudDeadlineMs) { deadline ->
            val created = api.createService(testService.settings, deadline)
            testService.id = created.id
            verifyServiceSettings(created, testService.settings, created.id)
            verifyServiceSettings(api.getService(created.id, deadline), testService.settings, created.id)
            created.id
        }
        val serviceId = creation.value
        if (!creation.succeeded || serviceId == null) {
            metrics.skipScenarios(UPDATE_SERVICE, OPEN_INCIDENT, RESOLVE_INCIDENT)
            return false
        }

        val updatedSettings = testService.settings.copy(name = "${testService.settings.name}-updated")
        val update = recorder.measure(UPDATE_SERVICE, config.crudDeadlineMs) { deadline ->
            verifyServiceSettings(api.updateService(serviceId, updatedSettings, deadline), updatedSettings, serviceId)
            verifyServiceSettings(api.getService(serviceId, deadline), updatedSettings, serviceId)
        }
        if (!update.succeeded) {
            metrics.skipScenarios(OPEN_INCIDENT, RESOLVE_INCIDENT)
            return false
        }

        return verifyIncidentLifecycle(serviceId, testService.token)
    }

    private fun verifyIncidentLifecycle(serviceId: Long, token: String): Boolean {
        val opening = recorder.measure(OPEN_INCIDENT, config.openDeadlineMs) { deadline ->
            target.markUnavailable(token)
            waitForOpenIncident(serviceId, deadline)
        }
        val incident = opening.value ?: if (opening.timedOut) {
            observeLateResult("late_incident_observed", serviceId) { waitForOpenIncident(serviceId, it) }
        } else null

        if (incident == null) {
            metrics.skipScenarios(RESOLVE_INCIDENT)
            return false
        }

        val resolution = recorder.measure(RESOLVE_INCIDENT, config.resolveDeadlineMs) { deadline ->
            target.markHealthy(token)
            waitForResolvedIncident(serviceId, incident.id, deadline)
        }
        if (resolution.timedOut) {
            observeLateResult("late_recovery_observed", serviceId) { waitForResolvedIncident(serviceId, incident.id, it) }
        }
        return opening.succeeded && resolution.succeeded
    }

    private fun deleteTestService(serviceId: Long?): Boolean {
        if (serviceId == null) {
            metrics.skipScenarios(DELETE_SERVICE)
            return false
        }
        return recorder.measure(DELETE_SERVICE, config.crudDeadlineMs) { deadline ->
            api.deleteService(serviceId, deadline)
            api.verifyServiceDeleted(serviceId, deadline)
        }.succeeded
    }

    private fun verifyServiceSettings(service: MonitoredService, expected: ServiceSettings, expectedId: Long) {
        verifyResponse(service.id == expectedId && service.matches(expected), "Service settings were not persisted correctly")
    }

    private data class IncidentState(val service: MonitoredService, val incidents: List<Incident>)

    private fun readIncidentState(serviceId: Long, deadline: Deadline): IncidentState {
        val incidents = api.listIncidents(serviceId, deadline)
        val service = api.getService(serviceId, deadline)
        verifyResponse(service.id == serviceId, "API returned another service")
        verifyResponse(incidents.all { it.serviceId == serviceId }, "Incident belongs to another service")
        return IncidentState(service, incidents)
    }

    private fun waitForOpenIncident(serviceId: Long, deadline: Deadline): Incident = pollUntilReady(deadline) {
        val state = readIncidentState(serviceId, deadline)
        val openIncidents = state.incidents.filter { it.isOpen }
        verifyResponse(openIncidents.size <= 1, "Multiple open incidents for one service")
        openIncidents.singleOrNull()?.takeIf { state.service.status == ServiceStatus.DOWN }
    }

    private fun waitForResolvedIncident(serviceId: Long, incidentId: Long, deadline: Deadline): Incident = pollUntilReady(deadline) {
        val state = readIncidentState(serviceId, deadline)
        val originalIncident = state.incidents.find { it.id == incidentId }
            ?: throw ProbeFailure("Original incident disappeared before recovery")
        originalIncident.takeIf { !it.isOpen && state.service.status == ServiceStatus.UP }
    }

    private fun pollUntilReady(deadline: Deadline, check: () -> Incident?): Incident {
        while (true) {
            deadline.remainingNanos()
            try {
                check()?.let { return it }
            } catch (error: ProbeFailure) {
                if (!error.retryable) throw error
            }
            deadline.pause(config.pollIntervalMs)
        }
    }

    private fun observeLateResult(event: String, serviceId: Long, awaitResult: (Deadline) -> Incident): Incident? {
        return try {
            val incident = awaitResult(Deadline(config.lateResultWaitMs))
            logger.log(event, "service_id" to serviceId, "incident_id" to incident.id)
            incident
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            logger.log("late_result_not_observed", "service_id" to serviceId, "message" to error.message)
            null
        }
    }

    fun deleteLeftoverTestServices() {
        try {
            val namePattern = Regex("^sli-prober-($TARGET_TOKEN_PATTERN)(?:-updated)?$")
            for (service in api.listServices()) {
                val token = namePattern.matchEntire(service.name)?.groupValues?.get(1) ?: continue
                if (service.url != "${config.targetBaseUrl}/target/$token") continue
                api.deleteService(service.id)
                logger.log("orphan_deleted", "service_id" to service.id)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            logger.log("cleanup_failed", "message" to error.message)
        }
    }

    fun checkApiAvailability() {
        try {
            api.listServices()
            api.listIncidents()
            metrics.recordApiCheck(ProbeOutcome.ON_TIME)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            val outcome = (error as? ProbeFailure)?.outcome ?: ProbeOutcome.ERROR
            metrics.recordApiCheck(outcome)
            logger.log("api_check_failed", "outcome" to outcome.label, "message" to error.message)
        }
    }

    private fun newTestService(): TestService {
        val token = UUID.randomUUID().toString()
        val settings = ServiceSettings(
            name = "sli-prober-$token",
            url = "${config.targetBaseUrl}/target/$token",
            expectedStatusCode = 200,
            checkIntervalSeconds = config.serviceCheckIntervalSeconds,
            timeoutMs = config.serviceTimeoutMs,
            maxResponseTimeMs = config.serviceMaxResponseTimeMs,
        )
        return TestService(token, settings)
    }
}
