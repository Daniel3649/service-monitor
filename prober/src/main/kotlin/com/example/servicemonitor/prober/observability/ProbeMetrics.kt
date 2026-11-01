package com.example.servicemonitor.prober.observability

import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.example.servicemonitor.prober.measurement.ProbeScenario

class ProbeMetrics {
    private class ScenarioMeasurements {
        val outcomes = ProbeOutcome.entries.associateWith { 0L }.toMutableMap()
        var skipped = 0L
        var lastFinishedAt = 0.0
    }

    private val scenarios = ProbeScenario.entries.associateWith { ScenarioMeasurements() }
    private val apiOutcomes = ProbeOutcome.entries.associateWith { 0L }.toMutableMap()
    private var lastApiCheckFinishedAt = 0.0

    @Synchronized
    fun recordScenario(scenario: ProbeScenario, outcome: ProbeOutcome) {
        val measurements = scenarios.getValue(scenario)
        measurements.outcomes[outcome] = measurements.outcomes.getValue(outcome) + 1
        measurements.lastFinishedAt = currentTimestamp()
    }

    @Synchronized
    fun skipScenarios(vararg skippedScenarios: ProbeScenario) {
        skippedScenarios.forEach { scenarios.getValue(it).skipped++ }
    }

    @Synchronized
    fun recordApiCheck(outcome: ProbeOutcome) {
        apiOutcomes[outcome] = apiOutcomes.getValue(outcome) + 1
        lastApiCheckFinishedAt = currentTimestamp()
    }

    @Synchronized
    fun render(): String = buildString {
        fun family(suffix: String, type: String, description: String): String {
            val name = "service_monitor_business_probe_$suffix"
            appendLine("# HELP $name $description")
            appendLine("# TYPE $name $type")
            return name
        }

        fun sample(name: String, value: Number, vararg labels: Pair<String, String>) {
            val allLabels = listOf("application" to "service-monitor-business-prober") + labels
            val formattedLabels = allLabels.joinToString(",") { (key, label) -> "$key=\"$label\"" }
            appendLine("$name{$formattedLabels} $value")
        }

        val results = family("scenario_outcomes_total", "counter", "Completed business scenarios by outcome")
        scenarios.forEach { (scenario, measurements) ->
            measurements.outcomes.forEach { (outcome, count) ->
                sample(results, count, "scenario" to scenario.label, "outcome" to outcome.label)
            }
        }
        val skipped = family("scenario_skipped_total", "counter", "Scenarios whose prerequisites failed")
        scenarios.forEach { (scenario, measurements) -> sample(skipped, measurements.skipped, "scenario" to scenario.label) }
        val lastFinished = family("scenario_last_finished_timestamp_seconds", "gauge", "Last scenario result")
        scenarios.forEach { (scenario, measurements) -> sample(lastFinished, measurements.lastFinishedAt, "scenario" to scenario.label) }
        val apiResults = family("api_checks_total", "counter", "Independent API read checks")
        apiOutcomes.forEach { (outcome, count) -> sample(apiResults, count, "outcome" to outcome.label) }
        sample(family("api_last_finished_timestamp_seconds", "gauge", "Last API read result"), lastApiCheckFinishedAt)
    }

    private fun currentTimestamp() = System.currentTimeMillis() / 1000.0
}
