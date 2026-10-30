package com.example.servicemonitor.metrics

import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.util.Locale
import java.util.concurrent.TimeUnit

@Component
class ServiceMonitorMetrics(registry: MeterRegistry) {

    private val serviceOperationAttempts =
        ServiceOperation.entries.associateWith { operation ->
            Counter.builder("service.monitor.service.operation.attempts")
                .description("Monitored service operations passing request validation, including rejected operations")
                .tag("operation", operation.name.lowercase(Locale.ROOT))
                .register(registry)
        }

    private val serviceOperationRejections =
        ServiceOperation.entries.associateWith { operation ->
            Counter.builder("service.monitor.service.operation.rejections")
                .description("Monitored service operations rejected due to duplicate or missing services")
                .tag("operation", operation.name.lowercase(Locale.ROOT))
                .register(registry)
        }

    private val serviceOperationFailures =
        ServiceOperation.entries.associateWith { operation ->
            Counter.builder("service.monitor.service.operation.failures")
                .description("Technical failures of monitored service operations, including rolled back completed operations")
                .tag("operation", operation.name.lowercase(Locale.ROOT))
                .register(registry)
        }

    private val serviceOperations =
        ServiceOperation.entries.associateWith { operation ->
            Counter.builder("service.monitor.service.operations")
                .description("Successfully committed monitored service operations")
                .tag("operation", operation.name.lowercase(Locale.ROOT))
                .register(registry)
        }

    private val incidentsOpened =
        Counter.builder("service.monitor.incidents.opened")
            .description("Successfully committed incident openings")
            .register(registry)

    private val incidentsResolved =
        Counter.builder("service.monitor.incidents.resolved")
            .description("Successfully committed incident resolutions")
            .register(registry)

    private val checkDurations =
        CheckResultStatus.entries.associateWith { status ->
            Timer.builder("service.monitor.check.duration")
                .description("Duration of completed HTTP checks")
                .tag("result", status.name.lowercase(Locale.ROOT))
                .register(registry)
        }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun onServiceOperationAttempted(event: ServiceOperationAttempted) {
        serviceOperationAttempts.getValue(event.operation).increment()
    }

    @EventListener
    fun onServiceOperationRejected(event: ServiceOperationRejected) {
        serviceOperationRejections.getValue(event.operation).increment()
    }

    @EventListener
    fun onServiceOperationFailed(event: ServiceOperationFailed) {
        serviceOperationFailures.getValue(event.operation).increment()
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    fun onServiceOperationRolledBack(event: ServiceOperationCompleted) {
        serviceOperationFailures.getValue(event.operation).increment()
    }

    @TransactionalEventListener(
        phase = TransactionPhase.AFTER_COMMIT
    )
    fun onServiceOperation(event: ServiceOperationCompleted) {
        serviceOperations.getValue(event.operation).increment()
    }

    @TransactionalEventListener(
        phase = TransactionPhase.AFTER_COMMIT,
        classes = [IncidentOpened::class]
    )
    fun onIncidentOpened() {
        incidentsOpened.increment()
    }

    @TransactionalEventListener(
        phase = TransactionPhase.AFTER_COMMIT,
        classes = [IncidentResolved::class]
    )
    fun onIncidentResolved() {
        incidentsResolved.increment()
    }

    fun recordCheck(result: HttpCheckResult) {
        checkDurations.getValue(result.result).record(
            result.responseTimeMs.toLong(),
            TimeUnit.MILLISECONDS
        )
    }
}
