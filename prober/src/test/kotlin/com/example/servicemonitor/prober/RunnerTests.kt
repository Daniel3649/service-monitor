package com.example.servicemonitor.prober

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.junit.jupiter.api.Test
import kotlin.test.*

private const val orphanToken = "11111111-1111-1111-1111-111111111111"

internal fun Metrics.sample(suffix: String, labels: String = ""): Double = render().lineSequence()
    .first { it.startsWith("service_monitor_business_probe_$suffix{application=\"service-monitor-business-prober\"$labels} ") }
    .substringAfterLast(' ').toDouble()

private class Fixture {
    val config = Config(openDeadlineMs = 100, resolveDeadlineMs = 100, settleTimeoutMs = 20, pollIntervalMs = 2)
    val target = Target()
    val metrics = Metrics(config)
    val services = linkedMapOf<Long, ObjectNode>()
    var incident: ObjectNode? = null
    var worker = true
    var wrongUpdate = false
    var wrongRecovery = false
    var lateOpen = false
    var unavailable = false
    var lostCreateResponse = false
    var onEvent: ProbeLog = { _, _ -> }
    val events = mutableListOf<String>()
    val api = object : Api {
        override fun request(method: String, path: String, body: JsonNode?, expectedStatus: Int, deadline: Deadline?): JsonNode {
            deadline?.remainingNanos()
            if (unavailable) throw ProbeError("HTTP 503", retryable = true)
            if (method == "GET" && path == "/api/services") return json.valueToTree(services.values)
            if (method == "GET" && path == "/api/incidents") return json.valueToTree(listOfNotNull(incident))
            if (method == "POST") {
                val service = (body!!.deepCopy<JsonNode>() as ObjectNode).put("id", 1).put("status", "UNKNOWN")
                services[1] = service
                if (lostCreateResponse) throw ProbeError("Request timed out", Outcome.TIMEOUT, true)
                return service.deepCopy()
            }
            val match = Regex("^/api/services/(\\d+)(/incidents)?$").matchEntire(path) ?: error(path)
            val id = match.groupValues[1].toLong()
            if (method == "DELETE") { services.remove(id); return json.nullNode() }
            val service = services[id] ?: if (expectedStatus == 404) return json.readTree("{\"code\":\"SERVICE_NOT_FOUND\"}")
                else throw ProbeError("HTTP 404", retryable = true)
            if (method == "PUT") {
                if (!wrongUpdate) service.setAll<ObjectNode>(body as ObjectNode)
                return service.deepCopy()
            }
            val token = service.path("url").asText().substringAfterLast('/')
            if (worker && !lateOpen && target.isFailed(token)) {
                if (incident == null) incident = json.createObjectNode().put("id", 42).put("serviceId", id)
                    .put("startedAt", "2026-10-30T12:00:00Z").putNull("resolvedAt")
                service.put("status", "DOWN")
            } else if (worker && incident != null && !target.isFailed(token)) {
                service.put("status", "UP")
                if (!wrongRecovery) incident!!.put("resolvedAt", "2026-10-30T12:01:00Z")
            }
            if (match.groupValues[2].isNotEmpty()) {
                val incidents = listOfNotNull(incident).toMutableList()
                if (wrongRecovery && incident != null && !target.isFailed(token)) {
                    incidents += incident!!.deepCopy().put("id", 43).put("resolvedAt", "2026-10-30T12:01:00Z")
                }
                return json.valueToTree(incidents)
            }
            return service.deepCopy()
        }
    }
    val runner = Runner(config, api, metrics, target) { event, fields -> events += event; onEvent(event, fields) }
    fun result(scenario: Scenario, outcome: Outcome) = metrics.sample("scenario_outcomes_total",
        ",scenario=\"${scenario.label}\",outcome=\"${outcome.label}\"")
    fun counter(scenario: Scenario, name: String) = metrics.sample("scenario_$name", ",scenario=\"${scenario.label}\"")
}

class RunnerTests {
    @Test fun `full cycle verifies CRUD and the same incident and cleans up`() {
        val f = Fixture()
        assertTrue(f.runner.runCycle())
        assertTrue(f.services.isEmpty())
        Scenario.entries.forEach {
            assertEquals(1.0, f.counter(it, "attempts_total"))
            assertEquals(1.0, f.result(it, Outcome.ON_TIME))
            assertEquals(0.0, f.counter(it, "in_progress"))
            assertTrue(f.counter(it, "last_success_timestamp_seconds") > 0)
        }
    }

    @Test fun `stopped worker times out once and skips recovery`() {
        val f = Fixture().apply { worker = false }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.OPEN, Outcome.TIMEOUT))
        assertEquals(0.0, f.result(Scenario.OPEN, Outcome.ON_TIME))
        assertEquals(0.0, f.counter(Scenario.RESOLVE, "attempts_total"))
        assertEquals(1.0, f.counter(Scenario.RESOLVE, "skipped_total"))
        assertTrue(f.services.isEmpty())
    }

    @Test fun `late opening keeps its timeout and then checks recovery`() {
        val f = Fixture().apply { lateOpen = true }
        f.onEvent = { event, fields -> if (event == "scenario_finished" && fields["scenario"] == "incident_open") f.lateOpen = false }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.OPEN, Outcome.TIMEOUT))
        assertEquals(0.0, f.result(Scenario.OPEN, Outcome.ON_TIME))
        assertEquals(1.0, f.result(Scenario.RESOLVE, Outcome.ON_TIME))
        assertContains(f.events, "late_incident_observed")
    }

    @Test fun `another closed incident cannot satisfy recovery`() {
        val f = Fixture().apply { wrongRecovery = true }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.RESOLVE, Outcome.TIMEOUT))
        assertEquals(1.0, f.result(Scenario.DELETE, Outcome.ON_TIME))
    }

    @Test fun `late recovery is observed before cleanup but remains a timeout`() {
        val f = Fixture().apply { wrongRecovery = true }
        f.onEvent = { event, fields -> if (event == "scenario_finished" && fields["scenario"] == "incident_resolve") f.wrongRecovery = false }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.RESOLVE, Outcome.TIMEOUT))
        assertEquals(0.0, f.result(Scenario.RESOLVE, Outcome.ON_TIME))
        assertContains(f.events, "late_recovery_observed")
        assertTrue(f.services.isEmpty())
    }

    @Test fun `incorrect update is rejected before target outage`() {
        val f = Fixture().apply { wrongUpdate = true }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.UPDATE, Outcome.ERROR))
        assertEquals(0.0, f.counter(Scenario.OPEN, "attempts_total"))
        assertEquals(1.0, f.counter(Scenario.OPEN, "skipped_total"))
        assertEquals(1.0, f.result(Scenario.DELETE, Outcome.ON_TIME))
    }

    @Test fun `API outage remains visible independently of scenarios`() {
        val f = Fixture().apply { unavailable = true }
        assertFalse(f.runner.runCycle())
        f.runner.checkApi()
        assertEquals(1.0, f.result(Scenario.CREATE, Outcome.ERROR))
        assertEquals(1.0, f.metrics.sample("api_checks_total", ",outcome=\"error\""))
        assertEquals(0.0, f.metrics.sample("api_last_success_timestamp_seconds"))
    }

    @Test fun `cleanup requires both exact ownership name and target URL`() {
        val f = Fixture()
        val owned = json.createObjectNode().put("id", 2).put("name", "sli-prober-$orphanToken-updated")
            .put("url", "${f.config.targetBaseUrl}/target/$orphanToken").put("status", "UP")
        f.services[2] = owned
        f.services[3] = owned.deepCopy().put("id", 3).put("url", "https://example.com")
        f.services[4] = owned.deepCopy().put("id", 4).put("name", "User service")
        f.runner.cleanupOrphans()
        assertEquals(setOf(3L, 4L), f.services.keys)
    }

    @Test fun `committed creation with lost response is cleaned on next pass`() {
        val f = Fixture().apply { lostCreateResponse = true }
        assertFalse(f.runner.runCycle())
        assertEquals(1.0, f.result(Scenario.CREATE, Outcome.TIMEOUT))
        assertEquals(1, f.services.size)
        f.runner.cleanupOrphans()
        assertTrue(f.services.isEmpty())
    }

    @Test fun `result after monotonic deadline is not successful`() {
        val f = Fixture()
        val result = f.runner.scenario(Scenario.CREATE, 5) { Thread.sleep(15); "late" }
        assertEquals(Outcome.TIMEOUT, result.outcome)
        assertNull(result.value)
        assertEquals(1.0, f.result(Scenario.CREATE, Outcome.TIMEOUT))
    }

    @Test fun `histogram preserves contract with bounded labels`() {
        val f = Fixture()
        f.runner.runCycle()
        val labels = ",scenario=\"incident_open\",outcome=\"on_time\""
        assertEquals(1.0, f.metrics.sample("scenario_duration_seconds_bucket", "$labels,le=\"0.1\""))
        assertEquals(1.0, f.metrics.sample("scenario_duration_seconds_bucket", "$labels,le=\"+Inf\""))
        assertEquals(1.0, f.metrics.sample("scenario_duration_seconds_count", labels))
        for (label in listOf("service_id=", "url=", "token=")) assertFalse(f.metrics.render().contains(label))
    }

    @Test fun `concurrent target requests and scrapes do not lose metrics`() {
        val metrics = Metrics(Config())
        val threads = (1..4).map { Thread.ofVirtual().start { repeat(1000) { metrics.recordTarget(true); metrics.render() } } }
        threads.forEach { it.join() }
        assertEquals(4000.0, metrics.sample("target_requests_total", ",result=\"failure\""))
    }
}
