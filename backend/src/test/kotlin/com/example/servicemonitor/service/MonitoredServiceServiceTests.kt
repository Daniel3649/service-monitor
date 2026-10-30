package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.CreateMonitoredServiceRequest
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceRequest
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.exception.MonitoredServiceNotFoundException
import com.example.servicemonitor.metrics.ServiceOperation
import com.example.servicemonitor.metrics.ServiceMonitorMetrics
import com.example.servicemonitor.metrics.ServiceOperationCompleted
import com.example.servicemonitor.repository.MonitoredServiceRepository
import jakarta.validation.ConstraintViolationException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.hibernate.exception.ConstraintViolationException as DatabaseConstraintViolationException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.context.ApplicationEvent
import org.springframework.context.ApplicationListener
import org.springframework.context.PayloadApplicationEvent
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MonitoredServiceServiceTests {
    private val repository = mock(MonitoredServiceRepository::class.java)
    private val completedOperations = mutableListOf<ServiceOperation>()
    private val registry = SimpleMeterRegistry()
    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java, ValidationAutoConfiguration::class.java))
        .withUserConfiguration(MonitoredServiceService::class.java, ServiceMonitorMetrics::class.java)
        .withBean(io.micrometer.core.instrument.MeterRegistry::class.java, { registry })
        .withBean(MonitoredServiceRepository::class.java, { repository })
        .withInitializer { context ->
            context.addApplicationListener(ApplicationListener<ApplicationEvent> { event ->
                if (event is PayloadApplicationEvent<*>) {
                    (event.payload as? ServiceOperationCompleted)?.let {
                        completedOperations.add(it.operation)
                    }
                }
            })
        }

    @AfterEach
    fun closeRegistry() = registry.close()

    @Test
    fun `missing service is counted as a rejected update or delete`() = withService { service ->
        assertFailsWith<MonitoredServiceNotFoundException> {
            service.update(404, UpdateMonitoredServiceRequest(name = "Missing", url = "https://missing.example"))
        }
        assertFailsWith<MonitoredServiceNotFoundException> { service.delete(404) }

        for (operation in listOf("update", "delete")) {
            assertEquals(1.0, attempts(operation))
            assertEquals(1.0, rejections(operation))
        }
        assertTrue(completedOperations.isEmpty())
    }

    @Test
    fun `create persists custom settings and initializes monitoring state`() = withService { service ->
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenAnswer {
            it.getArgument<MonitoredServiceEntity>(0).apply { id = 7 }
        }
        val response = service.create(CreateMonitoredServiceRequest(
            name = "  API  ", url = "  https://example.com/health  ", expectedStatusCode = 204,
            checkIntervalSeconds = 15, timeoutMs = 3000, maxResponseTimeMs = 800
        ))
        val captor = ArgumentCaptor.forClass(MonitoredServiceEntity::class.java)
        verify(repository).saveAndFlush(captor.capture())
        val saved = captor.value
        assertEquals("API", saved.name)
        assertEquals("https://example.com/health", saved.url)
        assertEquals(204.toShort(), saved.expectedStatusCode)
        assertEquals(15, saved.checkIntervalSeconds)
        assertEquals(3000, saved.timeoutMs)
        assertEquals(800, saved.maxResponseTimeMs)
        assertEquals(ServiceStatus.UNKNOWN, saved.status)
        assertEquals(0, saved.consecutiveFailures)
        assertEquals(0, saved.consecutiveSuccesses)
        assertNull(saved.lastCheckedAt)
        assertNotNull(saved.nextCheckAt)
        assertNull(saved.claimToken)
        assertNull(saved.claimedUntil)
        assertTrue(!saved.updatedAt.isBefore(saved.createdAt))
        assertEquals(7L, response.id)
        assertEquals(saved.nextCheckAt, response.nextCheckAt)
        assertEquals(listOf(ServiceOperation.CREATE), completedOperations)
        assertEquals(1.0, attempts("create"))
        assertEquals(0.0, rejections("create"))
        assertEquals(0.0, failures("create"))
    }

    @Test
    fun `update changes settings on the same entity and preserves monitoring state`() = withService { service ->
        val existing = existingService()
        val previousUpdatedAt = existing.updatedAt
        val previousClaimToken = existing.claimToken
        val previousClaimedUntil = existing.claimedUntil
        `when`(repository.findByIdForUpdate(7)).thenReturn(existing)
        `when`(repository.saveAndFlush(existing)).thenReturn(existing)
        val response = service.update(7, UpdateMonitoredServiceRequest(
            name = "  API v2  ", url = "  https://example.org/health  ", expectedStatusCode = 205,
            checkIntervalSeconds = 45, timeoutMs = 3500, maxResponseTimeMs = 900
        ))
        val captor = ArgumentCaptor.forClass(MonitoredServiceEntity::class.java)
        verify(repository).saveAndFlush(captor.capture())
        val saved = captor.value
        assertSame(existing, saved)
        assertEquals("API v2", saved.name)
        assertEquals("https://example.org/health", saved.url)
        assertEquals(205.toShort(), saved.expectedStatusCode)
        assertEquals(45, saved.checkIntervalSeconds)
        assertEquals(3500, saved.timeoutMs)
        assertEquals(900, saved.maxResponseTimeMs)
        assertEquals(7L, saved.id)
        assertEquals(ServiceStatus.DOWN, saved.status)
        assertEquals(3, saved.consecutiveFailures)
        assertEquals(1, saved.consecutiveSuccesses)
        assertEquals(Instant.parse("2020-01-03T00:00:00Z"), saved.lastCheckedAt)
        assertEquals(Instant.parse("2020-01-04T00:00:00Z"), saved.nextCheckAt)
        assertEquals(Instant.parse("2020-01-01T00:00:00Z"), saved.createdAt)
        assertEquals(previousClaimToken, saved.claimToken)
        assertEquals(previousClaimedUntil, saved.claimedUntil)
        assertTrue(saved.updatedAt.isAfter(previousUpdatedAt))
        assertEquals(saved.updatedAt, response.updatedAt)
        verify(repository).existsByNameAndIdNot("API v2", 7)
        verify(repository).existsByUrlAndIdNot("https://example.org/health", 7)
        verify(repository, never()).existsByName("API v2")
        verify(repository, never()).existsByUrl("https://example.org/health")
        assertEquals(listOf(ServiceOperation.UPDATE), completedOperations)
    }

    @Test
    fun `duplicate settings leave the existing entity unchanged`() = withService { service ->
        val existing = existingService()
        val previousUpdatedAt = existing.updatedAt
        `when`(repository.findByIdForUpdate(7)).thenReturn(existing)
        `when`(repository.existsByNameAndIdNot("Other", 7)).thenReturn(true)
        `when`(repository.existsByUrlAndIdNot("https://other.example", 7)).thenReturn(true)
        val exception = assertFailsWith<DuplicateMonitoredServiceException> {
            service.update(7, UpdateMonitoredServiceRequest(name = "Other", url = "https://other.example"))
        }
        assertEquals(listOf("name", "url"), exception.fields)
        assertEquals("API", existing.name)
        assertEquals("https://example.com", existing.url)
        assertEquals(previousUpdatedAt, existing.updatedAt)
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
        assertTrue(completedOperations.isEmpty())
        assertEquals(1.0, attempts("update"))
        assertEquals(1.0, rejections("update"))
        assertEquals(0.0, failures("update"))
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    fun `service validates create and update requests without MVC`(
        create: CreateMonitoredServiceRequest, update: UpdateMonitoredServiceRequest
    ) = withService { service ->
        assertFailsWith<ConstraintViolationException> { service.create(create) }
        assertFailsWith<ConstraintViolationException> { service.update(7, update) }
        verifyNoInteractions(repository)
        assertTrue(completedOperations.isEmpty())
        assertEquals(0.0, attempts("create"))
        assertEquals(0.0, attempts("update"))
    }

    @Test
    fun `unrelated database constraints preserve the original exception`() = withService { service ->
        val cause = DatabaseConstraintViolationException(
            "Check constraint violation", SQLException("Check constraint violation", "23514"),
            "chk_monitored_services_timeout"
        )
        val exception = DataIntegrityViolationException("Check constraint violation", cause)
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenThrow(exception)
        val thrown = assertFailsWith<DataIntegrityViolationException> {
            service.create(CreateMonitoredServiceRequest(name = "API", url = "https://example.com"))
        }
        assertSame(exception, thrown)
        verify(repository).existsByName("API")
        verify(repository).existsByUrl("https://example.com")
        assertTrue(completedOperations.isEmpty())
        assertEquals(1.0, attempts("create"))
        assertEquals(0.0, rejections("create"))
        assertEquals(1.0, failures("create"))
    }

    private fun attempts(operation: String) = registry.get("service.monitor.service.operation.attempts")
        .tag("operation", operation).counter().count()

    private fun rejections(operation: String) = registry.get("service.monitor.service.operation.rejections")
        .tag("operation", operation).counter().count()

    private fun failures(operation: String) = registry.get("service.monitor.service.operation.failures")
        .tag("operation", operation).counter().count()

    private fun withService(assertions: (MonitoredServiceService) -> Unit) {
        runner.run { context ->
            assertNull(context.startupFailure)
            assertions(context.getBean(MonitoredServiceService::class.java))
        }
    }

    private fun existingService() = MonitoredServiceEntity(
        id = 7, name = "API", url = "https://example.com", status = ServiceStatus.DOWN,
        consecutiveFailures = 3, consecutiveSuccesses = 1,
        lastCheckedAt = Instant.parse("2020-01-03T00:00:00Z"), nextCheckAt = Instant.parse("2020-01-04T00:00:00Z"),
        createdAt = Instant.parse("2020-01-01T00:00:00Z"), updatedAt = Instant.parse("2020-01-02T00:00:00Z"),
        claimToken = UUID.randomUUID(), claimedUntil = Instant.parse("2020-01-04T00:00:05Z")
    )

    companion object {
        @JvmStatic
        fun invalidRequests(): List<Arguments> {
            val create = CreateMonitoredServiceRequest(name = "API", url = "https://example.com")
            val update = UpdateMonitoredServiceRequest(name = "API", url = "https://example.com")
            return listOf(
                Arguments.of(create.copy(name = " "), update.copy(name = " ")),
                Arguments.of(create.copy(url = "ftp://example.com"), update.copy(url = "ftp://example.com")),
                Arguments.of(create.copy(expectedStatusCode = 600), update.copy(expectedStatusCode = 600)),
                Arguments.of(create.copy(checkIntervalSeconds = 4), update.copy(checkIntervalSeconds = 4)),
                Arguments.of(create.copy(timeoutMs = 0), update.copy(timeoutMs = 0)),
                Arguments.of(create.copy(maxResponseTimeMs = 5000), update.copy(maxResponseTimeMs = 5000))
            )
        }
    }
}
