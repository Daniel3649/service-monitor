package com.example.servicemonitor.dto.response

data class ApiError(
    val status: Int,
    val code: String,
    val message: String,
    val fieldErrors: Map<String, List<String>> = emptyMap()
)
