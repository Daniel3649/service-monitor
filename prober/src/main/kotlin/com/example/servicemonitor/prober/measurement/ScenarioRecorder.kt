package com.example.servicemonitor.prober.measurement

import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics

class ScenarioRecorder(private val metrics: ProbeMetrics, private val logger: ProbeLogger) {
    fun <T> measure(scenario: ProbeScenario, timeoutMs: Long, action: (Deadline) -> T): ScenarioResult<T> {
        val startedAt = System.nanoTime()
        val deadline = Deadline(timeoutMs)
        var outcome = ProbeOutcome.SUCCESS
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

        val confirmedValue = if (outcome == ProbeOutcome.SUCCESS) result else null
        return ScenarioResult(outcome, confirmedValue)
    }
}
