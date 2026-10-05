package com.example.servicemonitor.dto.response

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class IncidentListItem(
    val id: Long,
    @get:JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    val service: ServiceSummary,
    val startedAt: Instant,
    val resolvedAt: Instant?
) {
    val serviceId: Long
        get() = service.id

    val serviceName: String
        get() = service.name

    val isOpen: Boolean
        get() = resolvedAt == null

    data class ServiceSummary(
        val id: Long,
        val name: String
    )
}
