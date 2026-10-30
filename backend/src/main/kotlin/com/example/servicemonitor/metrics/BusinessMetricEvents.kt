package com.example.servicemonitor.metrics

enum class ServiceOperation {
    CREATE,
    UPDATE,
    DELETE
}

data class ServiceOperationCompleted(
    val operation: ServiceOperation
)

data class ServiceOperationAttempted(val operation: ServiceOperation)

data class ServiceOperationRejected(val operation: ServiceOperation)

data class ServiceOperationFailed(val operation: ServiceOperation)

enum class IncidentOperation {
    OPEN,
    RESOLVE
}

class IncidentOpened

class IncidentResolved
