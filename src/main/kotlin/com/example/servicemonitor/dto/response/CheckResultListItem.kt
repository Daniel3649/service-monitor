package com.example.servicemonitor.dto.response

import com.example.servicemonitor.entity.CheckResultStatus
import java.time.Instant

data class CheckResultListItem(
    val id: Long,
    val checkedAt: Instant,
    val httpStatusCode: Short?,
    val responseTimeMs: Int?,
    val result: CheckResultStatus,
    val errorMessage: String?
)
