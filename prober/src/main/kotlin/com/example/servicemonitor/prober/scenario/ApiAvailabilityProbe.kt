package com.example.servicemonitor.prober.scenario

import com.example.servicemonitor.prober.client.ServiceMonitorApi
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics

class ApiAvailabilityProbe(
    private val api: ServiceMonitorApi,
    private val metrics: ProbeMetrics,
    private val logger: ProbeLogger,
) {
    fun check() {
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
}
