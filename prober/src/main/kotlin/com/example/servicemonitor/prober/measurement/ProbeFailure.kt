package com.example.servicemonitor.prober.measurement

class ProbeFailure(
    message: String,
    val outcome: ProbeOutcome = ProbeOutcome.ERROR,
    val retryable: Boolean = false,
) : RuntimeException(message)
