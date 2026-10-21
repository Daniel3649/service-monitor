package com.example.servicemonitor.service

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.servicemonitor.config.MonitoringProperties
import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.anyBoolean
import org.mockito.Mockito.anyCollection
import org.mockito.Mockito.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.slf4j.LoggerFactory
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionSystemException
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MonitoringServiceLoggingTests {
    private val logger = LoggerFactory.getLogger(MonitoringService::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private var previousLevel: Level? = null
    private val statusEvents: List<ILoggingEvent>
        get() = appender.list.filter { event ->
            event.keyValuePairs.orEmpty().any { it.key == "event" && it.value == "service_status_changed" }
        }

    @BeforeEach
    fun captureLogs() {
        previousLevel = logger.level
        logger.level = Level.INFO
        appender.context = logger.loggerContext
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun restoreLogger() {
        logger.detachAppender(appender)
        appender.stop()
        logger.level = previousLevel
    }

    @ParameterizedTest
    @CsvSource(
        "UP,FAILURE,2,0,DOWN,WARN",
        "UNKNOWN,FAILURE,2,0,DOWN,WARN",
        "UP,DEGRADED,0,0,DEGRADED,WARN",
        "UNKNOWN,DEGRADED,0,0,DEGRADED,WARN",
        "DOWN,SUCCESS,3,1,UP,INFO",
        "DEGRADED,SUCCESS,0,1,UP,INFO",
        "UNKNOWN,SUCCESS,0,1,UP,INFO"
    )
    fun `status transitions are logged once after commit`(
        previousStatus: ServiceStatus,
        result: CheckResultStatus,
        failures: Int,
        successes: Int,
        newStatus: ServiceStatus,
        level: String
    ) {
        val fixture = Fixture(previousStatus, result, failures, successes)
        doAnswer {
            assertTrue(statusEvents.isEmpty(), "Status event must not be logged before commit")
            null
        }.`when`(fixture.transactions).commit(fixture.saveTransaction)

        fixture.monitoringService.checkDueServices()

        verify(fixture.transactions).commit(fixture.saveTransaction)
        assertEquals(newStatus, fixture.persisted.status)
        val event = statusEvents.single()
        assertEquals(Level.valueOf(level), event.level)
        assertEquals(mapOf(
            "event" to "service_status_changed",
            "monitored_service_id" to 7L,
            "previous_status" to previousStatus.name,
            "new_status" to newStatus.name
        ), event.keyValuePairs.associate { it.key to it.value })
    }

    @ParameterizedTest
    @CsvSource(
        "UP,SUCCESS,0,2",
        "DOWN,FAILURE,3,0",
        "DEGRADED,DEGRADED,0,0",
        "DOWN,DEGRADED,3,0",
        "UP,FAILURE,1,0",
        "DOWN,SUCCESS,3,0",
        "UNKNOWN,SUCCESS,0,0"
    )
    fun `unchanged status is not logged even after thresholds have been reached`(
        status: ServiceStatus,
        result: CheckResultStatus,
        failures: Int,
        successes: Int
    ) {
        val fixture = Fixture(status, result, failures, successes)

        fixture.monitoringService.checkDueServices()

        assertEquals(status, fixture.persisted.status)
        assertTrue(statusEvents.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["deleted", "claim_replaced", "schedule_changed", "settings_changed"])
    fun `discarded check results do not produce status events`(reason: String) {
        val fixture = Fixture(ServiceStatus.UP, CheckResultStatus.FAILURE, failures = 2)
        when (reason) {
            "deleted" -> `when`(fixture.repository.findByIdForUpdate(7)).thenReturn(null)
            "claim_replaced" -> fixture.persisted.claimToken = UUID.randomUUID()
            "schedule_changed" -> fixture.persisted.nextCheckAt = fixture.now.plusSeconds(30)
            "settings_changed" -> fixture.persisted.timeoutMs++
        }

        fixture.monitoringService.checkDueServices()

        assertTrue(statusEvents.isEmpty())
        verifyNoInteractions(fixture.checkResults, fixture.incidents)
    }

    @Test
    fun `failed commit does not produce a status event`() {
        val fixture = Fixture(ServiceStatus.UP, CheckResultStatus.FAILURE, failures = 2)
        doThrow(TransactionSystemException("Commit failed"))
            .`when`(fixture.transactions).commit(fixture.saveTransaction)

        fixture.monitoringService.checkDueServices()

        assertTrue(statusEvents.isEmpty())
        verify(fixture.repository).releaseClaim(7, fixture.token)
        assertEquals(1, appender.list.count { it.level == Level.ERROR })
    }

    @Test
    fun `failed state save rolls back without producing a status event`() {
        val fixture = Fixture(ServiceStatus.UP, CheckResultStatus.FAILURE, failures = 2)
        `when`(fixture.repository.save(fixture.persisted)).thenThrow(IllegalStateException("Save failed"))

        fixture.monitoringService.checkDueServices()

        assertTrue(statusEvents.isEmpty())
        verify(fixture.transactions).rollback(fixture.saveTransaction)
        verify(fixture.repository).releaseClaim(7, fixture.token)
    }

    private class Fixture(
        private val status: ServiceStatus,
        result: CheckResultStatus,
        private val failures: Int = 0,
        private val successes: Int = 0
    ) {
        val now: Instant = Instant.parse("2026-09-30T12:00:00Z")
        val token: UUID = UUID.randomUUID()
        private fun entity() = MonitoredServiceEntity(
            id = 7, status = status, consecutiveFailures = failures, consecutiveSuccesses = successes,
            nextCheckAt = now, claimToken = token, claimedUntil = now.plusSeconds(10)
        )

        private val checked = entity()
        val persisted = entity()
        val repository = mock(MonitoredServiceRepository::class.java)
        val checkResults = mock(CheckResultRepository::class.java)
        val incidents = mock(IncidentService::class.java)
        val transactions = mock(PlatformTransactionManager::class.java)
        val saveTransaction = SimpleTransactionStatus()
        private val httpChecks = mock(HttpCheckService::class.java)
        val monitoringService = MonitoringService(
            repository, checkResults, httpChecks, incidents,
            jacksonObjectMapper().registerModule(JavaTimeModule()),
            MonitoringProperties(3, 2), Clock.fixed(now, ZoneOffset.UTC), transactions
        )

        init {
            `when`(transactions.getTransaction(any(TransactionDefinition::class.java)))
                .thenReturn(SimpleTransactionStatus(), saveTransaction, SimpleTransactionStatus())
            `when`(repository.claimNextDueService(
                any(Instant::class.java) ?: now, any(UUID::class.java) ?: token,
                anyLong(), anyCollection<Long>(), anyBoolean()
            )).thenReturn(checked, null)
            `when`(repository.findByIdForUpdate(7)).thenReturn(persisted)
            `when`(httpChecks.check(checked)).thenReturn(HttpCheckResult(now, 200, 12, result))
        }
    }
}
