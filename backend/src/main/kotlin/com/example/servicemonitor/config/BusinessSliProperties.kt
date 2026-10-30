package com.example.servicemonitor.config

import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "app.business-sli")
data class BusinessSliProperties(
    @field:Min(1)
    val incidentOpenDeadlineMs: Long = 20_000,
    @field:Min(1)
    val incidentResolveDeadlineMs: Long = 15_000
)
