package com.example.servicemonitor.metrics

import java.time.Instant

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

data class IncidentOperationAttempted(val operation: IncidentOperation)

data class IncidentOperationNotRequired(val operation: IncidentOperation)

data class IncidentOpened(val firstFailureAt: Instant?)

data class IncidentResolved(val firstRecoveryAt: Instant?)
