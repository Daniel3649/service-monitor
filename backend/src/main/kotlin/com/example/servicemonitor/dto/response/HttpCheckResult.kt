package com.example.servicemonitor.dto.response

import com.example.servicemonitor.entity.CheckResultStatus
import java.time.Instant

data class HttpCheckResult(
    val checkedAt: Instant,
    val httpStatusCode: Short?,
    val responseTimeMs: Int,
    val result: CheckResultStatus,
    val errorMessage: String? = null
)
