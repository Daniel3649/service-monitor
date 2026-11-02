package com.example.servicemonitor.prober.measurement

enum class ProbeOutcome(val label: String) {
    SUCCESS("success"),
    TIMEOUT("timeout"),
    ERROR("error"),
}
