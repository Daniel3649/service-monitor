package com.example.servicemonitor.prober.scenario

import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceStatus
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.example.servicemonitor.prober.measurement.ProbeScenario
import com.example.servicemonitor.prober.measurement.ScenarioRecorder
import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics
import org.junit.jupiter.api.Test
import kotlin.test.*

internal fun ProbeMetrics.sample(suffix: String, labels: String = ""): Double = render().lineSequence()
    .first { it.startsWith("service_monitor_business_probe_$suffix{application=\"service-monitor-business-prober\"$labels} ") }
    .substringAfterLast(' ').toDouble()

private class ProbeFixture {
    val config = ProberConfig(openDeadlineMs = 100, resolveDeadlineMs = 100, lateResultWaitMs = 20, pollIntervalMs = 2)
    val target = ControlledTarget()
    val metrics = ProbeMetrics()
    val api = FakeServiceMonitorApi(target)
    var onEvent = ProbeLogger.NONE
    val events = mutableListOf<String>()
    val logger = ProbeLogger { event, fields ->
        events += event
        onEvent.write(event, fields)
    }
    val probe = BusinessProbe(config, api, metrics, target, logger)
    val availability = ApiAvailabilityProbe(api, metrics, logger)

    fun outcomes(scenario: ProbeScenario, outcome: ProbeOutcome) = metrics.sample("scenario_outcomes_total",
        ",scenario=\"${scenario.label}\",outcome=\"${outcome.label}\"")

    fun skipped(scenario: ProbeScenario) = metrics.sample("scenario_skipped_total", ",scenario=\"${scenario.label}\"")
}

class BusinessProbeTests {
    @Test fun `full cycle verifies CRUD and the same incident and cleans up`() {
        val fixture = ProbeFixture()
        assertTrue(fixture.probe.runCycle())
        assertTrue(fixture.api.services.isEmpty())
        assertTrue(fixture.api.deletionVerified)
        ProbeScenario.entries.forEach { scenario ->
            assertEquals(1.0, fixture.outcomes(scenario, ProbeOutcome.ON_TIME))
            assertTrue(fixture.metrics.sample("scenario_last_finished_timestamp_seconds", ",scenario=\"${scenario.label}\"") > 0)
        }
    }

    @Test fun `stopped worker times out once and skips recovery`() {
        val fixture = ProbeFixture()
        fixture.api.workerRunning = false
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(0.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.ON_TIME))
        assertEquals(1.0, fixture.skipped(ProbeScenario.RESOLVE_INCIDENT))
        assertTrue(fixture.api.services.isEmpty())
    }

    @Test fun `late opening keeps its timeout and then checks recovery`() {
        val fixture = ProbeFixture()
        fixture.api.preventOpening = true
        fixture.onEvent = ProbeLogger { event, fields ->
            if (event == "scenario_finished" && fields["scenario"] == "incident_open") fixture.api.preventOpening = false
        }
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(0.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.ON_TIME))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.ON_TIME))
        assertContains(fixture.events, "late_incident_observed")
    }

    @Test fun `another closed incident cannot satisfy recovery`() {
        val fixture = ProbeFixture()
        fixture.api.preventRecovery = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.DELETE_SERVICE, ProbeOutcome.ON_TIME))
    }

    @Test fun `late recovery is observed before cleanup but remains a timeout`() {
        val fixture = ProbeFixture()
        fixture.api.preventRecovery = true
        fixture.onEvent = ProbeLogger { event, fields ->
            if (event == "scenario_finished" && fields["scenario"] == "incident_resolve") fixture.api.preventRecovery = false
        }
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(0.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.ON_TIME))
        assertContains(fixture.events, "late_recovery_observed")
        assertTrue(fixture.api.services.isEmpty())
    }

    @Test fun `incorrect update is rejected before target outage`() {
        val fixture = ProbeFixture()
        fixture.api.ignoreUpdates = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.UPDATE_SERVICE, ProbeOutcome.ERROR))
        assertEquals(1.0, fixture.skipped(ProbeScenario.OPEN_INCIDENT))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.DELETE_SERVICE, ProbeOutcome.ON_TIME))
    }

    @Test fun `API outage remains visible independently of scenarios`() {
        val fixture = ProbeFixture()
        fixture.api.unavailable = true
        assertFalse(fixture.probe.runCycle())
        fixture.availability.check()
        assertEquals(1.0, fixture.outcomes(ProbeScenario.CREATE_SERVICE, ProbeOutcome.ERROR))
        assertEquals(1.0, fixture.metrics.sample("api_checks_total", ",outcome=\"error\""))
        assertEquals(1.0, fixture.skipped(ProbeScenario.OPEN_INCIDENT))
    }

    @Test fun `cleanup requires both exact ownership name and target URL`() {
        val fixture = ProbeFixture()
        val token = "11111111-1111-1111-1111-111111111111"
        val owned = MonitoredService(2, "sli-prober-$token-updated", "${fixture.config.targetBaseUrl}/target/$token", ServiceStatus.UP)
        fixture.api.services[2] = owned
        fixture.api.services[3] = owned.copy(id = 3, url = "https://example.com")
        fixture.api.services[4] = owned.copy(id = 4, name = "User service")
        fixture.probe.deleteLeftovers()
        assertEquals(setOf(3L, 4L), fixture.api.services.keys)
    }

    @Test fun `committed creation with lost response is cleaned on next pass`() {
        val fixture = ProbeFixture()
        fixture.api.loseCreationResponse = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.CREATE_SERVICE, ProbeOutcome.TIMEOUT))
        assertEquals(1, fixture.api.services.size)
        fixture.probe.deleteLeftovers()
        assertTrue(fixture.api.services.isEmpty())
    }

    @Test fun `response with another service ID fails and still cleans up the created service`() {
        val fixture = ProbeFixture()
        fixture.api.returnWrongServiceId = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.CREATE_SERVICE, ProbeOutcome.ERROR))
        assertTrue(fixture.api.services.isEmpty())
    }

    @Test fun `incident belonging to another service is rejected`() {
        val fixture = ProbeFixture()
        fixture.api.returnWrongIncidentServiceId = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.ERROR))
        assertEquals(1.0, fixture.skipped(ProbeScenario.RESOLVE_INCIDENT))
    }

    @Test fun `result after monotonic deadline is not successful`() {
        val metrics = ProbeMetrics()
        val recorder = ScenarioRecorder(metrics, ProbeLogger.NONE)
        val result = recorder.measure(ProbeScenario.CREATE_SERVICE, 5) { Thread.sleep(15); "late" }
        assertEquals(ProbeOutcome.TIMEOUT, result.outcome)
        assertNull(result.value)
    }

    @Test fun `metrics use bounded labels and concurrent updates do not get lost`() {
        val metrics = ProbeMetrics()
        val threads = (1..4).map {
            Thread.ofVirtual().start { repeat(1000) { metrics.recordScenario(ProbeScenario.CREATE_SERVICE, ProbeOutcome.ON_TIME); metrics.render() } }
        }
        threads.forEach { it.join() }
        assertEquals(4000.0, metrics.sample("scenario_outcomes_total", ",scenario=\"create\",outcome=\"on_time\""))
        for (label in listOf("service_id=", "url=", "token=")) assertFalse(metrics.render().contains(label))
        assertEquals(5, metrics.render().lineSequence().count { it.startsWith("# TYPE ") })
    }
}
