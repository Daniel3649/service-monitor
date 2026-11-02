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

internal fun ProbeMetrics.sample(suffix: String, labels: String = ""): Double {
    val name = "service_monitor_business_probe_$suffix"
    val expectedLabels = ("application=\"service-monitor-business-prober\"" + labels).split(',').toSet()
    return render().lineSequence().first { line ->
        line.startsWith("$name{") &&
            line.substringAfter('{').substringBefore('}').split(',').toSet() == expectedLabels
    }.substringAfterLast(' ').toDouble()
}

private class ProbeFixture {
    val config = ProberConfig(incidentTimeoutMs = 100, pollIntervalMs = 2)
    val target = ControlledTarget()
    val metrics = ProbeMetrics()
    val api = FakeServiceMonitorApi(target)
    val probe = BusinessProbe(config, api, metrics, target, ProbeLogger.NONE)
    val availability = ApiAvailabilityProbe(api, metrics, ProbeLogger.NONE)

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
            assertEquals(1.0, fixture.outcomes(scenario, ProbeOutcome.SUCCESS))
            assertTrue(fixture.metrics.sample("scenario_last_finished_timestamp_seconds", ",scenario=\"${scenario.label}\"") > 0)
        }
    }

    @Test fun `stopped worker times out once and skips recovery`() {
        val fixture = ProbeFixture()
        fixture.api.workerRunning = false
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(0.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.SUCCESS))
        assertEquals(1.0, fixture.skipped(ProbeScenario.RESOLVE_INCIDENT))
        assertTrue(fixture.api.services.isEmpty())
    }

    @Test fun `slow but completed incident lifecycle succeeds within observation timeout`() {
        val fixture = ProbeFixture()
        fixture.api.incidentReadDelayMs = 25
        assertTrue(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.OPEN_INCIDENT, ProbeOutcome.SUCCESS))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.SUCCESS))
    }

    @Test fun `another closed incident cannot satisfy recovery`() {
        val fixture = ProbeFixture()
        fixture.api.preventRecovery = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.RESOLVE_INCIDENT, ProbeOutcome.TIMEOUT))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.DELETE_SERVICE, ProbeOutcome.SUCCESS))
    }

    @Test fun `incorrect update is rejected before target outage`() {
        val fixture = ProbeFixture()
        fixture.api.ignoreUpdates = true
        assertFalse(fixture.probe.runCycle())
        assertEquals(1.0, fixture.outcomes(ProbeScenario.UPDATE_SERVICE, ProbeOutcome.ERROR))
        assertEquals(1.0, fixture.skipped(ProbeScenario.OPEN_INCIDENT))
        assertEquals(1.0, fixture.outcomes(ProbeScenario.DELETE_SERVICE, ProbeOutcome.SUCCESS))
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

    @Test fun `all metrics start at zero and timestamps change after observations`() {
        ProbeMetrics().use { metrics ->
            for (scenario in ProbeScenario.entries) {
                for (outcome in ProbeOutcome.entries) {
                    assertEquals(0.0, metrics.sample("scenario_outcomes_total",
                        ",scenario=\"${scenario.label}\",outcome=\"${outcome.label}\""))
                }
                assertEquals(0.0, metrics.sample("scenario_skipped_total", ",scenario=\"${scenario.label}\""))
                assertEquals(0.0, metrics.sample("scenario_last_finished_timestamp_seconds", ",scenario=\"${scenario.label}\""))
            }
            for (outcome in ProbeOutcome.entries) {
                assertEquals(0.0, metrics.sample("api_checks_total", ",outcome=\"${outcome.label}\""))
            }
            assertEquals(0.0, metrics.sample("api_last_finished_timestamp_seconds"))

            metrics.recordScenario(ProbeScenario.CREATE_SERVICE, ProbeOutcome.SUCCESS)
            metrics.recordApiCheck(ProbeOutcome.SUCCESS)
            assertTrue(metrics.sample("scenario_last_finished_timestamp_seconds", ",scenario=\"create\"") > 0)
            assertTrue(metrics.sample("api_last_finished_timestamp_seconds") > 0)
        }
    }

    @Test fun `metrics use bounded labels and concurrent updates do not get lost`() {
        ProbeMetrics().use { metrics ->
            val threads = (1..4).map {
                Thread.ofVirtual().start {
                    repeat(1000) {
                        metrics.recordScenario(ProbeScenario.CREATE_SERVICE, ProbeOutcome.SUCCESS)
                        metrics.recordApiCheck(ProbeOutcome.ERROR)
                        metrics.skipScenarios(ProbeScenario.RESOLVE_INCIDENT)
                        metrics.render()
                    }
                }
            }
            threads.forEach { it.join() }
            assertEquals(4000.0, metrics.sample("scenario_outcomes_total", ",scenario=\"create\",outcome=\"success\""))
            assertEquals(4000.0, metrics.sample("api_checks_total", ",outcome=\"error\""))
            assertEquals(4000.0, metrics.sample("scenario_skipped_total", ",scenario=\"incident_resolve\""))
            for (label in listOf("service_id=", "url=", "token=")) assertFalse(metrics.render().contains(label))
            assertEquals(5, metrics.render().lineSequence().count { it.startsWith("# TYPE ") })
        }
    }
}
