package com.example.servicemonitor.metrics

import com.example.servicemonitor.config.DemoFaultProperties
import com.example.servicemonitor.config.DemoIncidentFailureInjector
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.transaction.event.TransactionalEventListenerFactory
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IncidentOperationMetricsTests {
    private val registry = SimpleMeterRegistry()
    private val clock = MutableClock()
    private val context = metricsContext(registry)
    private val transaction = TransactionTemplate(TestTransactionManager())

    @AfterEach
    fun closeContextAndRegistry() {
        context.close()
        registry.close()
    }

    @ParameterizedTest
    @CsvSource("OPEN,20000", "OPEN,120000", "RESOLVE,15000", "RESOLVE,120000")
    fun `committed operations succeed regardless of observation latency`(
        operation: IncidentOperation, elapsedMs: Long
    ) {
        val observedAt = clock.instant()
        transaction.executeWithoutResult {
            publishCompletion(operation, observedAt)
            assertEquals(1.0, attempts(operation))
            assertEquals(0.0, outcomes(operation, "success"))
            clock.now = observedAt.plusMillis(elapsedMs)
        }

        assertEquals(1.0, outcomes(operation, "success"))
        val timer = registry.get("service.monitor.incident.operation.duration")
            .tag("operation", label(operation)).timer()
        assertEquals(1, timer.count())
        assertEquals(elapsedMs.toDouble(), timer.totalTime(TimeUnit.MILLISECONDS), 0.000001)
    }

    @Test
    fun `outer rollback counts error even when the incident write returned successfully`() {
        transaction.executeWithoutResult { status ->
            publishCompletion(IncidentOperation.OPEN, clock.instant())
            status.setRollbackOnly()
        }

        assertEquals(1.0, attempts(IncidentOperation.OPEN))
        assertEquals(1.0, outcomes(IncidentOperation.OPEN, "error"))
        assertEquals(0.0, outcomes(IncidentOperation.OPEN, "success"))
        assertEquals(0, registry.get("service.monitor.incident.operation.duration").tag("operation", "open").timer().count())
    }

    @Test
    fun `failed transaction preserves the exception and contributes to denominator`() {
        val failure = IllegalStateException("Database unavailable")

        val thrown = assertFailsWith<IllegalStateException> {
            transaction.executeWithoutResult {
                context.publishEvent(IncidentOperationAttempted(IncidentOperation.RESOLVE))
                throw failure
            }
        }

        assertSame(failure, thrown)
        assertEquals(1.0, attempts(IncidentOperation.RESOLVE))
        assertEquals(1.0, outcomes(IncidentOperation.RESOLVE, "error"))
    }

    @Test
    fun `idempotent operation is classified separately and does not record latency`() {
        transaction.executeWithoutResult {
            context.publishEvent(IncidentOperationAttempted(IncidentOperation.OPEN))
            context.publishEvent(IncidentOperationNotRequired(IncidentOperation.OPEN))
        }

        assertEquals(1.0, attempts(IncidentOperation.OPEN))
        assertEquals(1.0, outcomes(IncidentOperation.OPEN, "not_required"))
        assertEquals(0.0, outcomes(IncidentOperation.OPEN, "success"))
        assertEquals(0, registry.get("service.monitor.incident.operation.duration").tag("operation", "open").timer().count())
    }

    @Test
    fun `missing observation does not make a committed operation unsuccessful`() {
        transaction.executeWithoutResult {
            publishCompletion(IncidentOperation.OPEN, null)
        }

        assertEquals(1.0, outcomes(IncidentOperation.OPEN, "success"))
        assertEquals(0, registry.get("service.monitor.incident.operation.duration").tag("operation", "open").timer().count())
    }

    @Test
    fun `rollback of an idempotent call counts one error instead of not required`() {
        transaction.executeWithoutResult { status ->
            context.publishEvent(IncidentOperationAttempted(IncidentOperation.OPEN))
            context.publishEvent(IncidentOperationNotRequired(IncidentOperation.OPEN))
            status.setRollbackOnly()
        }

        assertEquals(1.0, outcomes(IncidentOperation.OPEN, "error"))
        assertEquals(0.0, outcomes(IncidentOperation.OPEN, "not_required"))
    }

    @Test
    fun `events outside a transaction do not certify a committed incident`() {
        publishCompletion(IncidentOperation.OPEN, clock.instant())

        assertEquals(1.0, attempts(IncidentOperation.OPEN))
        assertEquals(0.0, outcomes(IncidentOperation.OPEN, "success"))
        assertEquals(0.0, outcomes(IncidentOperation.OPEN, "error"))
    }

    @Test
    fun `Prometheus exports successful operations without deadline classifications`() {
        val prometheus = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
        try {
            val prometheusContext = metricsContext(prometheus)
            val observedAt = clock.instant()
            prometheusContext.use {
                transaction.executeWithoutResult {
                    publishCompletion(IncidentOperation.OPEN, observedAt, prometheusContext)
                    clock.now = observedAt.plusSeconds(20)
                }
                transaction.executeWithoutResult {
                    publishCompletion(IncidentOperation.OPEN, observedAt, prometheusContext)
                    clock.now = observedAt.plusSeconds(21)
                }
            }

            val exported = prometheus.scrape()
            assertTrue(!exported.contains("service_monitor_incident_operation_duration_seconds_bucket"), exported)
            assertTrue(exported.contains("service_monitor_incident_operation_duration_seconds_count{operation=\"open\"} 2"), exported)
            assertTrue(exported.contains("service_monitor_incident_operation_outcomes_total{operation=\"open\",outcome=\"success\"} 2"), exported)
        } finally {
            prometheus.close()
        }
    }

    @ParameterizedTest
    @CsvSource("OPEN", "RESOLVE")
    fun `demo failure rolls back a required operation and counts one error`(operation: IncidentOperation) {
        val demo = DemoFaultProperties(incidentOpenFailures = operation == IncidentOperation.OPEN,
            incidentResolveFailures = operation == IncidentOperation.RESOLVE)
        metricsContext(registry, demo).use { publisher ->
            assertFailsWith<IllegalStateException> {
                transaction.executeWithoutResult { publishCompletion(operation, clock.instant(), publisher) }
            }
            assertEquals(1.0, attempts(operation))
            assertEquals(1.0, outcomes(operation, "error"))
            assertEquals(0.0, outcomes(operation, "success"))

            transaction.executeWithoutResult {
                publisher.publishEvent(IncidentOperationAttempted(operation))
                publisher.publishEvent(IncidentOperationNotRequired(operation))
            }
            assertEquals(1.0, outcomes(operation, "not_required"))
            assertEquals(1.0, outcomes(operation, "error"))
        }
    }

    private fun metricsContext(
        meterRegistry: MeterRegistry, demo: DemoFaultProperties = DemoFaultProperties()
    ): AnnotationConfigApplicationContext {
        return AnnotationConfigApplicationContext().apply {
            registerBean(TransactionalEventListenerFactory::class.java, Supplier { TransactionalEventListenerFactory() })
            registerBean(IncidentOperationMetrics::class.java, Supplier {
                IncidentOperationMetrics(meterRegistry, clock)
            })
            registerBean(DemoIncidentFailureInjector::class.java, Supplier { DemoIncidentFailureInjector(demo) })
            refresh()
        }
    }

    private fun publishCompletion(
        operation: IncidentOperation,
        firstObservedAt: Instant?,
        publisher: AnnotationConfigApplicationContext = context
    ) {
        publisher.publishEvent(IncidentOperationAttempted(operation))
        when (operation) {
            IncidentOperation.OPEN -> publisher.publishEvent(IncidentOpened(firstObservedAt))
            IncidentOperation.RESOLVE -> publisher.publishEvent(IncidentResolved(firstObservedAt))
        }
    }

    private fun attempts(operation: IncidentOperation) = registry.get("service.monitor.incident.operation.attempts")
        .tag("operation", label(operation)).counter().count()

    private fun outcomes(operation: IncidentOperation, outcome: String) = registry.get("service.monitor.incident.operation.outcomes")
        .tags("operation", label(operation), "outcome", outcome).counter().count()

    private fun label(operation: IncidentOperation) = operation.name.lowercase(Locale.ROOT)

    private class MutableClock(var now: Instant = Instant.parse("2026-10-30T12:00:00Z")) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }

    private class TestTransactionManager : AbstractPlatformTransactionManager() {
        override fun doGetTransaction(): Any = Any()
        override fun doBegin(transaction: Any, definition: TransactionDefinition) = Unit
        override fun doCommit(status: DefaultTransactionStatus) = Unit
        override fun doRollback(status: DefaultTransactionStatus) = Unit
    }
}
