package com.example.servicemonitor.prober.client.model

data class ServiceSettings(
    val name: String,
    val url: String,
    val expectedStatusCode: Int,
    val checkIntervalSeconds: Int,
    val timeoutMs: Int,
    val maxResponseTimeMs: Int,
)
