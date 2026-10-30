package com.example.servicemonitor.prober

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.util.UUID

typealias ProbeLog = (String, Map<String, Any?>) -> Unit
data class Result<T>(val outcome: Outcome, val value: T?) { val ok get() = outcome == Outcome.ON_TIME }

class Runner(private val config: Config, private val api: Api, private val metrics: Metrics,
             private val target: Target, private val log: ProbeLog = { _, _ -> }) {
    fun <T> scenario(name: Scenario, deadlineMs: Long, action: (Deadline) -> T): Result<T> {
        val started = System.nanoTime()
        val deadline = Deadline(deadlineMs)
        metrics.start(name)
        log("scenario_started", mapOf("scenario" to name.label))
        var outcome = Outcome.ON_TIME
        var value: T? = null
        try {
            value = action(deadline)
            deadline.remainingNanos()
        } catch (error: InterruptedException) {
            outcome = Outcome.ERROR
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            outcome = (error as? ProbeError)?.outcome ?: Outcome.ERROR
            log("scenario_failed", mapOf("scenario" to name.label, "outcome" to outcome.label, "message" to error.message))
        } finally {
            val elapsed = (System.nanoTime() - started) / 1_000_000.0
            metrics.finish(name, outcome, elapsed)
            log("scenario_finished", mapOf("scenario" to name.label, "outcome" to outcome.label, "elapsed_ms" to elapsed.toLong()))
        }
        return Result(outcome, if (outcome == Outcome.ON_TIME) value else null)
    }

    private fun poll(deadline: Deadline, condition: () -> JsonNode?): JsonNode {
        while (true) {
            deadline.remainingNanos()
            try { condition()?.let { return it } } catch (error: ProbeError) { if (!error.retryable) throw error }
            deadline.pause(config.pollIntervalMs)
        }
    }

    private fun validateService(value: JsonNode, expected: JsonNode, id: Long = value.path("id").asLong()): JsonNode {
        requireContract(validId(value["id"]) && value.path("id").asLong() == id &&
            expected.properties().all { (key, wanted) -> value[key] == wanted },
            "Service settings were not persisted correctly")
        requireContract(validStatus(value), "Invalid service status")
        return value
    }

    private fun incidentState(serviceId: Long, deadline: Deadline): Pair<JsonNode, JsonNode> {
        val incidents = validateIncidents(api.request("GET", "/api/services/$serviceId/incidents", deadline = deadline))
        val service = api.request("GET", "/api/services/$serviceId", deadline = deadline)
        requireContract(validId(service["id"]) && service.path("id").asLong() == serviceId && validStatus(service),
            "Invalid monitored service state")
        requireContract(incidents.all { it.path("serviceId").asLong() == serviceId }, "Incident belongs to another service")
        return incidents to service
    }

    private fun waitForOpen(serviceId: Long, deadline: Deadline) = poll(deadline) {
        val (incidents, service) = incidentState(serviceId, deadline)
        val opened = incidents.filter { it.path("resolvedAt").isNull }
        requireContract(opened.size <= 1, "Multiple open incidents for one service")
        opened.singleOrNull()?.takeIf { service.path("status").asText() == "DOWN" }
    }

    private fun waitForResolved(serviceId: Long, incidentId: Long, deadline: Deadline) = poll(deadline) {
        val (incidents, service) = incidentState(serviceId, deadline)
        val incident = incidents.find { it.path("id").asLong() == incidentId }
            ?: throw ProbeError("Original incident disappeared before recovery")
        incident.takeIf { service.path("status").asText() == "UP" && !it.path("resolvedAt").isNull }
    }

    fun cleanupOrphans() {
        try {
            val ownedName = Regex("^sli-prober-($TOKEN_PATTERN)(?:-updated)?$")
            val services = validateServices(api.request("GET", "/api/services"))
            for (service in services) {
                val token = ownedName.matchEntire(service.path("name").asText())?.groupValues?.get(1) ?: continue
                if (service.path("url").asText() != "${config.targetBaseUrl}/target/$token") continue
                api.request("DELETE", "/api/services/${service.path("id").asLong()}", expectedStatus = 204)
                log("orphan_deleted", mapOf("service_id" to service.path("id").asLong()))
            }
        } catch (error: InterruptedException) { Thread.currentThread().interrupt(); throw error
        } catch (error: Exception) {
            metrics.cleanupFailed()
            log("cleanup_failed", mapOf("message" to error.message))
        }
    }

    private fun settle(event: String, serviceId: Long, action: (Deadline) -> JsonNode): JsonNode? = try {
        action(Deadline(config.settleTimeoutMs)).also {
            log(event, mapOf("service_id" to serviceId, "incident_id" to it.path("id").asLong()))
        }
    } catch (error: InterruptedException) { Thread.currentThread().interrupt(); throw error
    } catch (error: Exception) {
        log("settle_failed", mapOf("service_id" to serviceId, "message" to error.message)); null
    }

    fun runCycle(): Boolean {
        cleanupOrphans()
        val token = UUID.randomUUID().toString()
        val settings = json.valueToTree<ObjectNode>(mapOf(
            "name" to "sli-prober-$token", "url" to "${config.targetBaseUrl}/target/$token",
            "expectedStatusCode" to 200, "checkIntervalSeconds" to config.serviceCheckIntervalSeconds,
            "timeoutMs" to config.serviceTimeoutMs, "maxResponseTimeMs" to config.serviceMaxResponseTimeMs,
        ))
        var serviceId: Long? = null
        var success = true
        try {
            val created = scenario(Scenario.CREATE, config.crudDeadlineMs) { deadline ->
                val service = validateService(api.request("POST", "/api/services", settings, 201, deadline), settings)
                serviceId = service.path("id").asLong()
                validateService(api.request("GET", "/api/services/$serviceId", deadline = deadline), settings, serviceId!!)
            }
            success = success && created.ok
            if (created.ok) {
                val id = serviceId!!
                val updatedSettings = settings.deepCopy().put("name", "sli-prober-$token-updated")
                val updated = scenario(Scenario.UPDATE, config.crudDeadlineMs) { deadline ->
                    validateService(api.request("PUT", "/api/services/$id", updatedSettings, deadline = deadline), updatedSettings, id)
                    validateService(api.request("GET", "/api/services/$id", deadline = deadline), updatedSettings, id)
                }
                success = success && updated.ok
                if (updated.ok) {
                    val opened = scenario(Scenario.OPEN, config.openDeadlineMs) { deadline ->
                        target.fail(token); waitForOpen(id, deadline)
                    }
                    success = success && opened.ok
                    val incident = opened.value ?: if (opened.outcome == Outcome.TIMEOUT)
                        settle("late_incident_observed", id) { waitForOpen(id, it) } else null
                    if (incident != null) {
                        val incidentId = incident.path("id").asLong()
                        val resolved = scenario(Scenario.RESOLVE, config.resolveDeadlineMs) { deadline ->
                            target.recover(token); waitForResolved(id, incidentId, deadline)
                        }
                        success = success && resolved.ok
                        if (resolved.outcome == Outcome.TIMEOUT) {
                            settle("late_recovery_observed", id) { waitForResolved(id, incidentId, it) }
                        }
                    } else metrics.skip(Scenario.RESOLVE)
                } else { metrics.skip(Scenario.OPEN); metrics.skip(Scenario.RESOLVE) }
            } else { metrics.skip(Scenario.UPDATE); metrics.skip(Scenario.OPEN); metrics.skip(Scenario.RESOLVE) }
        } finally {
            target.recover(token)
            try {
                if (serviceId != null) {
                    val deleted = scenario(Scenario.DELETE, config.crudDeadlineMs) { deadline ->
                        api.request("DELETE", "/api/services/$serviceId", expectedStatus = 204, deadline = deadline)
                        val missing = api.request("GET", "/api/services/$serviceId", expectedStatus = 404, deadline = deadline)
                        requireContract(missing.path("code").asText() == "SERVICE_NOT_FOUND", "Deletion was not confirmed")
                    }
                    success = success && deleted.ok
                } else metrics.skip(Scenario.DELETE)
            } finally { metrics.cycleFinished() }
        }
        return success
    }

    fun checkApi() {
        try {
            validateServices(api.request("GET", "/api/services"))
            validateIncidents(api.request("GET", "/api/incidents"))
            metrics.recordApi(Outcome.ON_TIME)
        } catch (error: InterruptedException) { Thread.currentThread().interrupt(); throw error
        } catch (error: Exception) {
            val outcome = (error as? ProbeError)?.outcome ?: Outcome.ERROR
            metrics.recordApi(outcome)
            log("api_check_failed", mapOf("outcome" to outcome.label, "message" to error.message))
        }
    }
}
