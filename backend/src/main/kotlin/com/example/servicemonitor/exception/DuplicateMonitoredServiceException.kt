package com.example.servicemonitor.exception

class DuplicateMonitoredServiceException(
    val fields: List<String>,
    cause: Throwable? = null
) : RuntimeException("A service with this name or URL already exists.", cause)
