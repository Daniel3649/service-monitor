package com.example.servicemonitor.prober

enum class Scenario(val label: String) {
    CREATE("create"), UPDATE("update"), OPEN("incident_open"), RESOLVE("incident_resolve"), DELETE("delete")
}
enum class Outcome(val label: String) { ON_TIME("on_time"), TIMEOUT("timeout"), ERROR("error") }

class Metrics(config: Config) {
    private class Duration { var count = 0L; var sum = 0.0; var within = 0L }
    private class State(val deadline: Double) {
        var attempts = 0L; var skipped = 0L; var inProgress = 0L
        var lastSuccess = 0.0; var lastFinished = 0.0
        val durations = Outcome.entries.associateWith { Duration() }
    }
    private val scenarios = Scenario.entries.associateWith {
        State(when (it) { Scenario.OPEN -> config.openDeadlineMs; Scenario.RESOLVE -> config.resolveDeadlineMs
            else -> config.crudDeadlineMs } / 1000.0)
    }
    private val apiChecks = Outcome.entries.associateWith { 0L }.toMutableMap()
    private var apiLastSuccess = 0.0
    private var apiLastFinished = 0.0
    private val targetRequests = mutableMapOf("healthy" to 0L, "failure" to 0L)
    private var cleanupErrors = 0L
    private var cycleFinished = 0.0

    @Synchronized fun start(name: Scenario) { scenarios.getValue(name).apply { attempts++; inProgress++ } }
    @Synchronized fun finish(name: Scenario, outcome: Outcome, elapsedMs: Double) {
        scenarios.getValue(name).apply {
            inProgress--
            lastFinished = now()
            if (outcome == Outcome.ON_TIME) lastSuccess = lastFinished
            durations.getValue(outcome).apply {
                count++; sum += elapsedMs / 1000
                if (elapsedMs / 1000 <= deadline) within++
            }
        }
    }
    @Synchronized fun skip(name: Scenario) { scenarios.getValue(name).skipped++ }
    @Synchronized fun recordApi(outcome: Outcome) {
        apiChecks[outcome] = apiChecks.getValue(outcome) + 1
        apiLastFinished = now()
        if (outcome == Outcome.ON_TIME) apiLastSuccess = apiLastFinished
    }
    @Synchronized fun recordTarget(failed: Boolean) {
        val result = if (failed) "failure" else "healthy"
        targetRequests[result] = targetRequests.getValue(result) + 1
    }
    @Synchronized fun cleanupFailed() { cleanupErrors++ }
    @Synchronized fun cycleFinished() { cycleFinished = now() }

    // One lock protects updates and a complete scrape across all three HTTP/scenario/API threads.
    @Synchronized fun render(): String = buildString {
        fun family(suffix: String, type: String, help: String): String {
            val name = "service_monitor_business_probe_$suffix"
            appendLine("# HELP $name $help"); appendLine("# TYPE $name $type")
            return name
        }
        fun sample(name: String, labels: String, value: Number) {
            appendLine("$name{application=\"service-monitor-business-prober\"$labels} $value")
        }
        fun scenarioFamily(suffix: String, type: String, help: String, value: (State) -> Number) {
            val name = family(suffix, type, help)
            scenarios.forEach { (scenario, state) -> sample(name, ",scenario=\"${scenario.label}\"", value(state)) }
        }
        scenarioFamily("scenario_attempts_total", "counter", "Started business scenarios") { it.attempts }
        scenarioFamily("scenario_skipped_total", "counter", "Scenarios whose prerequisites failed") { it.skipped }
        scenarioFamily("scenario_in_progress", "gauge", "Currently running scenarios") { it.inProgress }
        scenarioFamily("scenario_last_success_timestamp_seconds", "gauge", "Last timely success") { it.lastSuccess }
        scenarioFamily("scenario_last_finished_timestamp_seconds", "gauge", "Last terminal result") { it.lastFinished }
        val outcomes = family("scenario_outcomes_total", "counter", "Terminal business scenario outcomes")
        scenarios.forEach { (scenario, state) -> state.durations.forEach { (outcome, duration) ->
            sample(outcomes, ",scenario=\"${scenario.label}\",outcome=\"${outcome.label}\"", duration.count)
        } }
        val histogram = family("scenario_duration_seconds", "histogram", "Time to scenario terminal result")
        scenarios.forEach { (scenario, state) -> state.durations.forEach { (outcome, duration) ->
            val labels = ",scenario=\"${scenario.label}\",outcome=\"${outcome.label}\""
            sample("${histogram}_bucket", "$labels,le=\"${java.math.BigDecimal.valueOf(state.deadline).stripTrailingZeros().toPlainString()}\"", duration.within)
            sample("${histogram}_bucket", "$labels,le=\"+Inf\"", duration.count)
            sample("${histogram}_count", labels, duration.count)
            sample("${histogram}_sum", labels, duration.sum)
        } }
        val api = family("api_checks_total", "counter", "Independent API read checks")
        apiChecks.forEach { (outcome, count) -> sample(api, ",outcome=\"${outcome.label}\"", count) }
        sample(family("api_last_success_timestamp_seconds", "gauge", "Last successful API read"), "", apiLastSuccess)
        sample(family("api_last_finished_timestamp_seconds", "gauge", "Last API read result"), "", apiLastFinished)
        val targets = family("target_requests_total", "counter", "Worker requests to controlled target")
        targetRequests.forEach { (result, count) -> sample(targets, ",result=\"$result\"", count) }
        sample(family("cleanup_errors_total", "counter", "Failed cleanup passes"), "", cleanupErrors)
        sample(family("cycle_last_finished_timestamp_seconds", "gauge", "Last completed cycle"), "", cycleFinished)
    }
    private fun now() = System.currentTimeMillis() / 1000.0
}
