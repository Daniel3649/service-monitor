package com.example.servicemonitor.prober.client.model

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class Incident(
    val id: Long,
    val serviceId: Long,
    val startedAt: Instant,
    @param:JsonProperty(required = true) val resolvedAt: Instant?,
) {
    init {
        require(id > 0 && serviceId > 0) { "Incident and service IDs must be positive" }
        require(resolvedAt == null || resolvedAt >= startedAt) { "Incident closed before it started" }
    }

    val isOpen: Boolean get() = resolvedAt == null
}
