package com.example.servicemonitor.metrics

enum class ServiceOperation {
    CREATE,
    UPDATE,
    DELETE
}

data class ServiceOperationCompleted(
    val operation: ServiceOperation
)

class IncidentOpened

class IncidentResolved
