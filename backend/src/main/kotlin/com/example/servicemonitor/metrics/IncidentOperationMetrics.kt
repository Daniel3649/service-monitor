package com.example.servicemonitor.metrics

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale

@Component
class IncidentOperationMetrics(
    registry: MeterRegistry,
    private val clock: Clock
) {
    private enum class Outcome { SUCCESS, ERROR, NOT_REQUIRED }

    private val attempts = IncidentOperation.entries.associateWith { operation ->
        Counter.builder("service.monitor.incident.operation.attempts")
            .description("Attempts to open or resolve an incident, including idempotent calls")
            .tag("operation", operation.name.lowercase(Locale.ROOT))
            .register(registry)
    }

    private val outcomes = IncidentOperation.entries.associateWith { operation ->
        Outcome.entries.associateWith { outcome ->
            Counter.builder("service.monitor.incident.operation.outcomes")
                .description("Incident operation outcomes after transaction completion")
                .tag("operation", operation.name.lowercase(Locale.ROOT))
                .tag("outcome", outcome.name.lowercase(Locale.ROOT))
                .register(registry)
        }
    }

    private val durations = IncidentOperation.entries.associateWith { operation ->
        Timer.builder("service.monitor.incident.operation.duration")
            .description("Time from the first observed failure or recovery check to transaction completion")
            .tag("operation", operation.name.lowercase(Locale.ROOT))
            .register(registry)
    }

    @EventListener
    fun onOperationAttempted(event: IncidentOperationAttempted) {
        attempts.getValue(event.operation).increment()
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onIncidentOpened(event: IncidentOpened) {
        recordCommittedChange(IncidentOperation.OPEN, event.firstFailureAt)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onIncidentResolved(event: IncidentResolved) {
        recordCommittedChange(IncidentOperation.RESOLVE, event.firstRecoveryAt)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onOperationNotRequired(event: IncidentOperationNotRequired) {
        recordOutcome(event.operation, Outcome.NOT_REQUIRED)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    fun onOperationRolledBack(event: IncidentOperationAttempted) {
        recordOutcome(event.operation, Outcome.ERROR)
    }

    private fun recordCommittedChange(operation: IncidentOperation, firstObservedAt: Instant?) {
        recordOutcome(operation, Outcome.SUCCESS)
        if (firstObservedAt == null) return
        val duration = Duration.between(firstObservedAt, clock.instant()).coerceAtLeast(Duration.ZERO)
        durations.getValue(operation).record(duration)
    }

    private fun recordOutcome(operation: IncidentOperation, outcome: Outcome) {
        outcomes.getValue(operation).getValue(outcome).increment()
    }
}
