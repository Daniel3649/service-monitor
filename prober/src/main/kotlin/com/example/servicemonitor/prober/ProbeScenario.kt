package com.example.servicemonitor.prober

enum class ProbeScenario(val label: String) {
    CREATE_SERVICE("create"),
    UPDATE_SERVICE("update"),
    OPEN_INCIDENT("incident_open"),
    RESOLVE_INCIDENT("incident_resolve"),
    DELETE_SERVICE("delete"),
}

enum class ProbeOutcome(val label: String) { ON_TIME("on_time"), TIMEOUT("timeout"), ERROR("error") }

class ProbeFailure(
    message: String,
    val outcome: ProbeOutcome = ProbeOutcome.ERROR,
    val retryable: Boolean = false,
) : RuntimeException(message)

fun verifyResponse(condition: Boolean, message: String) {
    if (!condition) throw ProbeFailure(message)
}

data class ScenarioResult<T>(val outcome: ProbeOutcome, val value: T?) {
    val succeeded: Boolean get() = outcome == ProbeOutcome.ON_TIME
    val timedOut: Boolean get() = outcome == ProbeOutcome.TIMEOUT
}

class ScenarioRecorder(private val metrics: ProbeMetrics, private val logger: ProbeLogger) {
    fun <T> measure(scenario: ProbeScenario, timeoutMs: Long, action: (Deadline) -> T): ScenarioResult<T> {
        val startedAt = System.nanoTime()
        val deadline = Deadline(timeoutMs)
        var outcome = ProbeOutcome.ON_TIME
        var result: T? = null
        logger.log("scenario_started", "scenario" to scenario.label)

        try {
            result = action(deadline)
            deadline.remainingNanos()
        } catch (error: InterruptedException) {
            outcome = ProbeOutcome.ERROR
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            outcome = (error as? ProbeFailure)?.outcome ?: ProbeOutcome.ERROR
            logger.log("scenario_failed", "scenario" to scenario.label, "outcome" to outcome.label, "message" to error.message)
        } finally {
            metrics.recordScenario(scenario, outcome)
            logger.log("scenario_finished", "scenario" to scenario.label, "outcome" to outcome.label,
                "elapsed_ms" to (System.nanoTime() - startedAt) / 1_000_000)
        }

        return ScenarioResult(outcome, result.takeIf { outcome == ProbeOutcome.ON_TIME })
    }
}
