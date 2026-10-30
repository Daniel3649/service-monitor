package com.example.servicemonitor.metrics

import com.example.servicemonitor.config.BusinessSliProperties
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale

data class IncidentObservation(val firstObservedAt: Instant?)

@Component
class IncidentOperationMetrics(
    registry: MeterRegistry,
    properties: BusinessSliProperties,
    private val clock: Clock
) {
    private enum class Outcome { ON_TIME, LATE, ERROR, UNOBSERVED, NOT_REQUIRED }

    private val deadlines = mapOf(
        IncidentOperation.OPEN to Duration.ofMillis(properties.incidentOpenDeadlineMs),
        IncidentOperation.RESOLVE to Duration.ofMillis(properties.incidentResolveDeadlineMs)
    )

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
            .serviceLevelObjectives(deadlines.getValue(operation))
            .register(registry)
    }

    // Null means no change was required; a null timestamp means its start was not observed.
    fun measure(operation: IncidentOperation, action: () -> IncidentObservation?) {
        attempts.getValue(operation).increment()
        var observation: IncidentObservation? = null
        var actionCompleted = false

        fun complete(committed: Boolean) {
            val outcome = when {
                !committed || !actionCompleted -> Outcome.ERROR
                observation == null -> Outcome.NOT_REQUIRED
                observation?.firstObservedAt == null -> Outcome.UNOBSERVED
                else -> {
                    val duration = Duration.between(observation?.firstObservedAt, clock.instant()).coerceAtLeast(Duration.ZERO)
                    durations.getValue(operation).record(duration)
                    if (duration <= deadlines.getValue(operation)) Outcome.ON_TIME else Outcome.LATE
                }
            }
            outcomes.getValue(operation).getValue(outcome).increment()
        }

        val transactional = TransactionSynchronizationManager.isActualTransactionActive() &&
            TransactionSynchronizationManager.isSynchronizationActive()
        if (transactional) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    complete(status == TransactionSynchronization.STATUS_COMMITTED)
                }
            })
        }

        try {
            observation = action()
            actionCompleted = true
        } finally {
            if (!transactional) complete(actionCompleted)
        }
    }
}
