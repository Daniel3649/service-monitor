package com.example.servicemonitor.config

import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "app.monitoring")
data class MonitoringProperties(
    @field:Min(1)
    val failureThreshold: Int,
    @field:Min(1)
    val recoveryThreshold: Int,
    @field:Min(1)
    val claimGraceMs: Long = 5000
)
