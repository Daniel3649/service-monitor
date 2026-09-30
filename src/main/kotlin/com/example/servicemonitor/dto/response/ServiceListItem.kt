package com.example.servicemonitor.dto.response

import com.example.servicemonitor.entity.ServiceStatus
import java.time.Instant

data class ServiceListItem(
    val name: String,
    val url: String,
    val status: ServiceStatus,
    val lastCheckedAt: Instant?
)
