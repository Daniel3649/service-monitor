package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.UpdateMonitoredServiceForm
import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.IncidentRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Use a separate PostgreSQL database with the project's SQL migrations applied.
@EnabledIfEnvironmentVariable(named = "MONITORING_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = [
        "spring.datasource.url=\${MONITORING_TEST_DB_URL}",
        "spring.datasource.username=monitoring_test",
        "spring.datasource.password=monitoring_test",
        "spring.thymeleaf.cache=false",
        "app.monitoring.failure-threshold=3",
        "app.monitoring.recovery-threshold=2"
    ]
)
class MonitoringServiceIntegrationTests {
    @Autowired private lateinit var monitoringService: MonitoringService
    @Autowired private lateinit var serviceRepository: MonitoredServiceRepository
    @Autowired private lateinit var checkRepository: CheckResultRepository
    @Autowired private lateinit var incidentRepository: IncidentRepository
    @Autowired private lateinit var monitoredServiceService: MonitoredServiceService
    @MockitoBean private lateinit var httpCheckService: HttpCheckService
    @MockitoBean private lateinit var clock: Clock
    @MockitoSpyBean private lateinit var incidentService: IncidentService

    private var now = Instant.parse("2026-09-30T12:00:00Z")

    @BeforeEach
    fun setUp() {
        serviceRepository.deleteAll()
        `when`(clock.instant()).thenAnswer { now }
    }

    @Test
    fun `only due services are checked and response data is saved outside HTTP transaction`() {
        val due = createService()
        val future = createService("Future", nextCheckAt = now.plusSeconds(60))
        `when`(httpCheckService.check(anyService())).thenAnswer {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
            result(CheckResultStatus.SUCCESS)
        }

        monitoringService.checkDueServices()

        verify(httpCheckService).check(anyService())
        val check = checkRepository.findTop50ByServiceIdOrderByCheckedAtDesc(requireNotNull(due.id)).single()
        assertEquals(now, check.checkedAt)
        assertEquals(200.toShort(), check.httpStatusCode)
        assertEquals(12, check.responseTimeMs)
        assertEquals(CheckResultStatus.SUCCESS, check.result)
        assertNull(check.errorMessage)
        val updated = reload(due)
        assertEquals(now, updated.lastCheckedAt)
        assertEquals(now.plusSeconds(30), updated.nextCheckAt)
        assertEquals(now, updated.updatedAt)
        assertNull(reload(future).lastCheckedAt)
    }

    @Test
    fun `DOWN and incident appear at failure threshold and repeated failures do not duplicate incident`() {
        val service = createService()
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.FAILURE)
        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(0L, incidentRepository.count())

        val thresholdTime = now
        runCheck(CheckResultStatus.FAILURE)
        assertEquals(ServiceStatus.DOWN, reload(service).status)
        assertEquals(3, reload(service).consecutiveFailures)
        assertEquals(thresholdTime, incidentRepository.findAll().single().startedAt)

        runCheck(CheckResultStatus.FAILURE)
        assertEquals(4, reload(service).consecutiveFailures)
        assertEquals(1L, incidentRepository.count())
        assertEquals(4L, checkRepository.count())
    }

    @Test
    fun `recovery requires consecutive successes and closes incident at threshold`() {
        val service = createService(status = ServiceStatus.DOWN, failures = 3)
        openIncident(service)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.DOWN, reload(service).status)
        assertEquals(1, reload(service).consecutiveSuccesses)
        assertEquals(0, reload(service).consecutiveFailures)
        assertNull(incidentRepository.findAll().single().resolvedAt)

        val recoveryTime = now
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(2, reload(service).consecutiveSuccesses)
        assertEquals(recoveryTime, incidentRepository.findAll().single().resolvedAt)
    }

    @Test
    fun `success breaks failure streak`() {
        val service = createService()
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.SUCCESS)
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.FAILURE)

        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(2, reload(service).consecutiveFailures)
        assertEquals(0, reload(service).consecutiveSuccesses)
        assertEquals(0L, incidentRepository.count())
    }

    @Test
    fun `failure breaks recovery streak`() {
        val service = createService(status = ServiceStatus.DOWN, failures = 3)
        openIncident(service)
        runCheck(CheckResultStatus.SUCCESS)
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.SUCCESS)

        assertEquals(ServiceStatus.DOWN, reload(service).status)
        assertEquals(1, reload(service).consecutiveSuccesses)
        assertNull(incidentRepository.findAll().single().resolvedAt)
    }

    @Test
    fun `degraded breaks both streaks and does not recover DOWN service`() {
        val service = createService(status = ServiceStatus.DOWN, failures = 3)
        openIncident(service)
        runCheck(CheckResultStatus.SUCCESS)
        runCheck(CheckResultStatus.DEGRADED)

        val updated = reload(service)
        assertEquals(ServiceStatus.DOWN, updated.status)
        assertEquals(0, updated.consecutiveFailures)
        assertEquals(0, updated.consecutiveSuccesses)
        assertNull(incidentRepository.findAll().single().resolvedAt)
    }

    @Test
    fun `degraded service becomes UP only after recovery threshold`() {
        val service = createService()
        runCheck(CheckResultStatus.DEGRADED)
        assertEquals(ServiceStatus.DEGRADED, reload(service).status)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.DEGRADED, reload(service).status)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(0L, incidentRepository.count())
    }

    @Test
    fun `new UNKNOWN service needs successful checks before becoming UP`() {
        val service = createService(status = ServiceStatus.UNKNOWN)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.UNKNOWN, reload(service).status)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.UP, reload(service).status)
    }

    @Test
    fun `service deleted during HTTP check is skipped`() {
        val service = createService()
        `when`(httpCheckService.check(anyService())).thenAnswer {
            serviceRepository.deleteById(requireNotNull(service.id))
            result(CheckResultStatus.FAILURE)
        }

        monitoringService.checkDueServices()

        assertEquals(0L, serviceRepository.count())
        assertEquals(0L, checkRepository.count())
        assertEquals(0L, incidentRepository.count())
    }

    @Test
    fun `result for HTTP settings changed during check is discarded`() {
        val service = createService()
        `when`(httpCheckService.check(anyService())).thenAnswer {
            monitoredServiceService.update(requireNotNull(service.id), UpdateMonitoredServiceForm(
                name = service.name, url = "https://changed.example/health"
            ))
            result(CheckResultStatus.FAILURE)
        }

        monitoringService.checkDueServices()

        assertEquals("https://changed.example/health", reload(service).url)
        assertEquals(0L, checkRepository.count())
        assertNull(reload(service).lastCheckedAt)
    }

    @Test
    fun `result is discarded if another check advanced schedule`() {
        val service = createService()
        `when`(httpCheckService.check(anyService())).thenAnswer {
            val updated = reload(service)
            updated.nextCheckAt = now.plusSeconds(30)
            serviceRepository.saveAndFlush(updated)
            result(CheckResultStatus.FAILURE)
        }

        monitoringService.checkDueServices()

        assertEquals(0L, checkRepository.count())
        assertEquals(0, reload(service).consecutiveFailures)
    }

    @Test
    fun `failed incident write rolls back check and state while other services continue`() {
        val failed = createService("Failed", failures = 2, nextCheckAt = now.minusSeconds(1))
        val healthy = createService("Healthy")
        `when`(httpCheckService.check(anyService())).thenAnswer { invocation ->
            val service = invocation.getArgument<MonitoredServiceEntity>(0)
            result(if (service.id == failed.id) CheckResultStatus.FAILURE else CheckResultStatus.SUCCESS)
        }
        doAnswer { invocation ->
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive())
            invocation.callRealMethod()
            throw IllegalStateException("Simulated incident write failure")
        }.`when`(incidentService).open(anyService(), anyInstant())

        monitoringService.checkDueServices()

        assertEquals(ServiceStatus.UP, reload(failed).status)
        assertEquals(2, reload(failed).consecutiveFailures)
        assertNull(reload(failed).lastCheckedAt)
        assertEquals(0L, incidentRepository.count())
        assertEquals(1L, checkRepository.count())
        assertNotNull(reload(healthy).lastCheckedAt)
    }

    @Test
    fun `interrupted check stops processing remaining services`() {
        createService("First")
        createService("Second")
        `when`(httpCheckService.check(anyService()))
            .thenAnswer { throw InterruptedException("Worker is stopping") }
        try {
            monitoringService.checkDueServices()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        verify(httpCheckService, times(1)).check(anyService())
        assertEquals(0L, checkRepository.count())
        verifyNoInteractions(incidentService)
    }

    private fun anyService(): MonitoredServiceEntity =
        any(MonitoredServiceEntity::class.java) ?: MonitoredServiceEntity()

    private fun anyInstant(): Instant = any(Instant::class.java) ?: now

    private fun runCheck(status: CheckResultStatus) {
        `when`(httpCheckService.check(anyService()))
            .thenAnswer { result(status) }
        monitoringService.checkDueServices()
        now = now.plusSeconds(31)
    }

    private fun result(status: CheckResultStatus) = HttpCheckResult(
        checkedAt = now,
        httpStatusCode = if (status == CheckResultStatus.FAILURE) 500 else 200,
        responseTimeMs = 12,
        result = status,
        errorMessage = if (status == CheckResultStatus.SUCCESS) null else "Test check error"
    )

    private fun createService(
        name: String = "API",
        status: ServiceStatus = ServiceStatus.UP,
        failures: Int = 0,
        nextCheckAt: Instant = now
    ) = serviceRepository.saveAndFlush(MonitoredServiceEntity(
        name = name, url = "https://example.com/$name", status = status,
        consecutiveFailures = failures, nextCheckAt = nextCheckAt,
        createdAt = now.minusSeconds(60), updatedAt = now.minusSeconds(60)
    ))

    private fun reload(service: MonitoredServiceEntity) =
        serviceRepository.findById(requireNotNull(service.id)).orElseThrow()

    private fun openIncident(service: MonitoredServiceEntity) {
        incidentRepository.saveAndFlush(IncidentEntity(service = service, startedAt = now.minusSeconds(30)))
    }
}
