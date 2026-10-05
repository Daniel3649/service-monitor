package com.example.servicemonitor.dto.response

import com.example.servicemonitor.entity.ServiceStatus
import java.time.Instant

data class ServiceListItem(
    val id: Long,
    val name: String,
    val url: String,
    val status: ServiceStatus,
    val lastCheckedAt: Instant?
)
