package com.example.servicemonitor.prober.measurement

enum class ProbeOutcome(val label: String) {
    ON_TIME("on_time"),
    TIMEOUT("timeout"),
    ERROR("error"),
}
