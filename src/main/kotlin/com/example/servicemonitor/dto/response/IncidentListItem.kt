package com.example.servicemonitor.dto.response

import java.time.Instant

data class IncidentListItem(
    val id : Long,
    val serviceId : Long,
    val serviceName : String,
    val startedAt : Instant,
    val resolvedAt : Instant?
) {
    val isOpen : Boolean
        get() = resolvedAt != null
}
