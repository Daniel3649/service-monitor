package com.example.servicemonitor.dto.response

import com.example.servicemonitor.entity.ServiceStatus
import java.time.Instant

data class ServiceDetails(
    val id: Long,
    val name: String,
    val url: String,
    val expectedStatusCode: Short,
    val checkIntervalSeconds: Int,
    val timeoutMs: Int,
    val maxResponseTimeMs: Int,
    val status: ServiceStatus,
    val consecutiveFailures: Int,
    val consecutiveSuccesses: Int,
    val lastCheckedAt: Instant?,
    val nextCheckAt: Instant,
    val createdAt: Instant,
    val updatedAt: Instant
)
