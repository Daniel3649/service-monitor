package com.example.servicemonitor.prober.measurement

data class ScenarioResult<T>(val outcome: ProbeOutcome, val value: T?) {
    val succeeded: Boolean get() = outcome == ProbeOutcome.ON_TIME
    val timedOut: Boolean get() = outcome == ProbeOutcome.TIMEOUT
}
