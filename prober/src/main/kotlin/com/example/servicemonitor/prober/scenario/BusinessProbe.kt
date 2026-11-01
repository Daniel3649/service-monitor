package com.example.servicemonitor.prober.scenario

import com.example.servicemonitor.prober.client.ServiceMonitorApi
import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceSettings
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeScenario.CREATE_SERVICE
import com.example.servicemonitor.prober.measurement.ProbeScenario.DELETE_SERVICE
import com.example.servicemonitor.prober.measurement.ProbeScenario.OPEN_INCIDENT
import com.example.servicemonitor.prober.measurement.ProbeScenario.RESOLVE_INCIDENT
import com.example.servicemonitor.prober.measurement.ProbeScenario.UPDATE_SERVICE
import com.example.servicemonitor.prober.measurement.ScenarioRecorder
import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics
import java.util.UUID

class BusinessProbe(
    private val config: ProberConfig,
    private val api: ServiceMonitorApi,
    private val metrics: ProbeMetrics,
    private val target: ControlledTarget,
    private val logger: ProbeLogger,
) {
    private val recorder = ScenarioRecorder(metrics, logger)
    private val incidents = IncidentLifecycleProbe(config, api, target, recorder, metrics, logger)
    private val ownedServiceName = Regex("^sli-prober-(${ControlledTarget.TOKEN_PATTERN})(?:-updated)?$")

    fun runCycle(): Boolean {
        deleteLeftovers()
        val testService = newTestService()
        val operationsSucceeded: Boolean
        val deletionSucceeded: Boolean

        try {
            operationsSucceeded = verifyBusinessOperations(testService)
        } finally {
            target.markHealthy(testService.token)
            deletionSucceeded = deleteService(testService)
        }

        return operationsSucceeded && deletionSucceeded
    }

    private fun verifyBusinessOperations(testService: TestService): Boolean {
        val serviceId = createService(testService)
        if (serviceId == null) {
            metrics.skipScenarios(UPDATE_SERVICE, OPEN_INCIDENT, RESOLVE_INCIDENT)
            return false
        }

        if (!updateService(testService)) {
            metrics.skipScenarios(OPEN_INCIDENT, RESOLVE_INCIDENT)
            return false
        }

        return incidents.verifyLifecycle(serviceId, testService.token)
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

    private fun createService(testService: TestService): Long? {
        val result = recorder.measure(CREATE_SERVICE, config.crudDeadlineMs) { deadline ->
            val created = api.createService(testService.settings, deadline)
            testService.id = created.id
            verifySettings(created, testService.settings, created.id)
            verifySettings(api.getService(created.id, deadline), testService.settings, created.id)
            created.id
        }

        return result.value
    }

    private fun updateService(testService: TestService): Boolean {
        val serviceId = checkNotNull(testService.id) { "Create the test service before updating it" }
        val expected = testService.settings.copy(name = "${testService.settings.name}-updated")
        val result = recorder.measure(UPDATE_SERVICE, config.crudDeadlineMs) { deadline ->
            verifySettings(api.updateService(serviceId, expected, deadline), expected, serviceId)
            verifySettings(api.getService(serviceId, deadline), expected, serviceId)
        }

        return result.succeeded
    }

    private fun deleteService(testService: TestService): Boolean {
        val serviceId = testService.id
        if (serviceId == null) {
            metrics.skipScenarios(DELETE_SERVICE)
            return false
        }

        val result = recorder.measure(DELETE_SERVICE, config.crudDeadlineMs) { deadline ->
            api.deleteService(serviceId, deadline)
            api.verifyServiceDeleted(serviceId, deadline)
        }

        return result.succeeded
    }

    fun deleteLeftovers() {
        try {
            for (service in api.listServices()) {
                val token = ownedServiceName.matchEntire(service.name)?.groupValues?.get(1) ?: continue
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

    private fun verifySettings(service: MonitoredService, expected: ServiceSettings, expectedId: Long) {
        if (service.id != expectedId || !service.matches(expected)) {
            throw ProbeFailure("Service settings were not persisted correctly")
        }
    }

    private class TestService(val token: String, val settings: ServiceSettings) {
        var id: Long? = null
    }
}
