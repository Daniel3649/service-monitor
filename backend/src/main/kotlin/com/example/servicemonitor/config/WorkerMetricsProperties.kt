package com.example.servicemonitor.config

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "app.metrics")
data class WorkerMetricsProperties(
    @field:Min(0)
    @field:Max(65535)
    val port : Int
)
