package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.CreateMonitoredServiceRequest
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceRequest
import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.IncidentRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import io.micrometer.core.instrument.MeterRegistry
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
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
        "app.monitoring.failure-threshold=3",
        "app.monitoring.recovery-threshold=2",
        "app.monitoring.claim-grace-ms=5000",
        "app.scheduler.enabled=false"
    ]
)
@Timeout(15)
class MonitoringServiceIntegrationTests {
    @Autowired private lateinit var monitoringService: MonitoringService
    @Autowired private lateinit var serviceRepository: MonitoredServiceRepository
    @Autowired private lateinit var checkRepository: CheckResultRepository
    @Autowired private lateinit var incidentRepository: IncidentRepository
    @Autowired private lateinit var monitoredServiceService: MonitoredServiceService
    @Autowired private lateinit var jdbcTemplate: JdbcTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var registry: MeterRegistry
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
        assertEquals(now.plusSeconds(5), updated.nextCheckAt)
        assertEquals(now, updated.updatedAt)
        assertNull(updated.claimToken)
        assertNull(updated.claimedUntil)
        assertNull(reload(future).lastCheckedAt)
    }

    @Test
    fun `DOWN and incident appear at failure threshold and repeated failures do not duplicate incident`() {
        val openedBefore = counter("service.monitor.incidents.opened")
        val onTimeBefore = incidentOutcome("open", "on_time")
        val durationBefore = incidentDuration("open")
        val firstFailureAt = now
        val service = createService()
        runCheck(CheckResultStatus.FAILURE)
        assertEquals(firstFailureAt, reload(service).firstFailureAt)
        runCheck(CheckResultStatus.FAILURE)
        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(0L, incidentRepository.count())
        assertEquals(openedBefore, counter("service.monitor.incidents.opened"))

        val thresholdTime = now
        runCheck(CheckResultStatus.FAILURE)
        assertEquals(ServiceStatus.DOWN, reload(service).status)
        assertEquals(3, reload(service).consecutiveFailures)
        assertEquals(thresholdTime, incidentRepository.findAll().single().startedAt)
        assertEquals(openedBefore + 1, counter("service.monitor.incidents.opened"))
        assertEquals(firstFailureAt, reload(service).firstFailureAt)
        assertEquals(onTimeBefore + 1, incidentOutcome("open", "on_time"))
        assertEquals(durationBefore + 12.0, incidentDuration("open"))

        runCheck(CheckResultStatus.FAILURE)
        assertEquals(4, reload(service).consecutiveFailures)
        assertEquals(1L, incidentRepository.count())
        assertEquals(4L, checkRepository.count())
        assertEquals(openedBefore + 1, counter("service.monitor.incidents.opened"))
        assertEquals(onTimeBefore + 1, incidentOutcome("open", "on_time"))
        assertEquals(durationBefore + 12.0, incidentDuration("open"))
    }

    @Test
    fun `recovery requires consecutive successes and closes incident at threshold`() {
        val resolvedBefore = counter("service.monitor.incidents.resolved")
        val onTimeBefore = incidentOutcome("resolve", "on_time")
        val durationBefore = incidentDuration("resolve")
        val firstRecoveryAt = now
        val service = createService(status = ServiceStatus.DOWN, failures = 3)
        openIncident(service)
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.DOWN, reload(service).status)
        assertEquals(1, reload(service).consecutiveSuccesses)
        assertEquals(0, reload(service).consecutiveFailures)
        assertNull(incidentRepository.findAll().single().resolvedAt)
        assertEquals(resolvedBefore, counter("service.monitor.incidents.resolved"))
        assertEquals(firstRecoveryAt, reload(service).firstRecoveryAt)

        val recoveryTime = now
        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(2, reload(service).consecutiveSuccesses)
        assertEquals(recoveryTime, incidentRepository.findAll().single().resolvedAt)
        assertEquals(resolvedBefore + 1, counter("service.monitor.incidents.resolved"))
        assertEquals(onTimeBefore + 1, incidentOutcome("resolve", "on_time"))
        assertEquals(durationBefore + 6.0, incidentDuration("resolve"))

        runCheck(CheckResultStatus.SUCCESS)
        assertEquals(resolvedBefore + 1, counter("service.monitor.incidents.resolved"))
        assertEquals(durationBefore + 6.0, incidentDuration("resolve"))
    }

    @Test
    fun `success breaks failure streak`() {
        val service = createService()
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.SUCCESS)
        assertNull(reload(service).firstFailureAt)
        val newFailureAt = now
        runCheck(CheckResultStatus.FAILURE)
        runCheck(CheckResultStatus.FAILURE)

        assertEquals(ServiceStatus.UP, reload(service).status)
        assertEquals(2, reload(service).consecutiveFailures)
        assertEquals(0, reload(service).consecutiveSuccesses)
        assertEquals(0L, incidentRepository.count())
        assertEquals(newFailureAt, reload(service).firstFailureAt)
        assertNull(reload(service).firstRecoveryAt)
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
        assertNull(updated.firstFailureAt)
        assertNull(updated.firstRecoveryAt)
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
            monitoredServiceService.update(requireNotNull(service.id), UpdateMonitoredServiceRequest(
                name = service.name, url = "https://changed.example/health"
            ))
            result(CheckResultStatus.FAILURE)
        }

        monitoringService.checkDueServices()

        assertEquals("https://changed.example/health", reload(service).url)
        assertEquals(0L, checkRepository.count())
        assertNull(reload(service).lastCheckedAt)
        assertNull(reload(service).claimToken)
        assertNull(reload(service).claimedUntil)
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
        val openedBefore = counter("service.monitor.incidents.opened")
        val errorsBefore = incidentOutcome("open", "error")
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
        assertNull(reload(failed).claimToken)
        assertNull(reload(failed).claimedUntil)
        verify(httpCheckService, times(2)).check(anyService())
        assertEquals(openedBefore, counter("service.monitor.incidents.opened"))
        assertEquals(errorsBefore + 1, incidentOutcome("open", "error"))
        assertNull(reload(failed).firstFailureAt)
    }

    @Test
    fun `service operation counters change only after the outer transaction commits`() {
        val transaction = TransactionTemplate(transactionManager)
        val createdBefore = operationCount("create")
        val updatedBefore = operationCount("update")
        val deletedBefore = operationCount("delete")

        val created = requireNotNull(transaction.execute {
            val response = monitoredServiceService.create(CreateMonitoredServiceRequest(
                name = "Metrics", url = "https://metrics.example/health"
            ))
            assertEquals(createdBefore, operationCount("create"))
            response
        })
        assertEquals(createdBefore + 1, operationCount("create"))

        transaction.executeWithoutResult {
            monitoredServiceService.update(created.id, UpdateMonitoredServiceRequest(
                name = "Metrics updated", url = "https://metrics.example/updated"
            ))
            assertEquals(updatedBefore, operationCount("update"))
        }
        assertEquals(updatedBefore + 1, operationCount("update"))

        transaction.executeWithoutResult {
            monitoredServiceService.delete(created.id)
            assertEquals(deletedBefore, operationCount("delete"))
        }
        assertEquals(deletedBefore + 1, operationCount("delete"))
        assertTrue(serviceRepository.findById(created.id).isEmpty)
    }

    @Test
    fun `rolled back service creation does not increment its counter`() {
        val before = operationCount("create")
        val attemptsBefore = operationAttempts("create")
        val failuresBefore = operationFailures("create")

        TransactionTemplate(transactionManager).executeWithoutResult { transaction ->
            monitoredServiceService.create(CreateMonitoredServiceRequest(
                name = "Rolled back", url = "https://rollback.example/health"
            ))
            assertEquals(before, operationCount("create"))
            transaction.setRollbackOnly()
        }

        assertEquals(before, operationCount("create"))
        assertEquals(attemptsBefore + 1, operationAttempts("create"))
        assertEquals(failuresBefore + 1, operationFailures("create"))
        assertEquals(0L, serviceRepository.count())
    }

    @Test
    fun `rejected duplicate creation does not increment its counter`() {
        val existing = createService()
        val before = operationCount("create")
        val attemptsBefore = operationAttempts("create")
        val failuresBefore = operationFailures("create")
        val rejectedBefore = registry.get("service.monitor.service.operation.rejections").tag("operation", "create").counter().count()

        assertFailsWith<DuplicateMonitoredServiceException> {
            monitoredServiceService.create(CreateMonitoredServiceRequest(
                name = existing.name, url = existing.url
            ))
        }

        assertEquals(before, operationCount("create"))
        assertEquals(attemptsBefore + 1, operationAttempts("create"))
        assertEquals(failuresBefore, operationFailures("create"))
        assertEquals(rejectedBefore + 1, registry.get("service.monitor.service.operation.rejections").tag("operation", "create").counter().count())
        assertEquals(1L, serviceRepository.count())
    }

    @Test
    fun `missing and rolled back incident resolutions do not increment the counter`() {
        val service = createService()
        val serviceId = requireNotNull(service.id)
        val before = counter("service.monitor.incidents.resolved")
        val notRequiredBefore = incidentOutcome("resolve", "not_required")
        val errorsBefore = incidentOutcome("resolve", "error")
        val unobservedBefore = incidentOutcome("resolve", "unobserved")

        incidentService.resolve(serviceId, now)
        assertEquals(before, counter("service.monitor.incidents.resolved"))
        assertEquals(notRequiredBefore + 1, incidentOutcome("resolve", "not_required"))

        openIncident(service)
        TransactionTemplate(transactionManager).executeWithoutResult { transaction ->
            incidentService.resolve(serviceId, now)
            assertEquals(before, counter("service.monitor.incidents.resolved"))
            transaction.setRollbackOnly()
        }

        assertNull(incidentRepository.findAll().single().resolvedAt)
        assertEquals(before, counter("service.monitor.incidents.resolved"))
        assertEquals(errorsBefore + 1, incidentOutcome("resolve", "error"))
        assertEquals(unobservedBefore, incidentOutcome("resolve", "unobserved"))
    }

    @Test
    fun `workers perform different HTTP checks concurrently and check each service once`() {
        repeat(3) { createService("Service $it") }
        val started = CountDownLatch(2)
        val finish = CountDownLatch(1)
        val checkedIds = ConcurrentHashMap.newKeySet<Long>()
        `when`(httpCheckService.check(anyService())).thenAnswer { invocation ->
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
            val service = invocation.getArgument<MonitoredServiceEntity>(0)
            assertTrue(checkedIds.add(requireNotNull(service.id)), "Service was checked by two workers")
            started.countDown()
            assertTrue(finish.await(5, TimeUnit.SECONDS))
            result(CheckResultStatus.SUCCESS)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val workers = List(2) { executor.submit { monitoringService.checkDueServices() } }
            assertTrue(started.await(5, TimeUnit.SECONDS), "Both workers should reach the HTTP check")
            assertEquals(2, checkedIds.size)
            assertEquals(2, serviceRepository.findAll().count { it.claimToken != null })
            finish.countDown()
            workers.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(3, checkedIds.size)
            assertEquals(3L, checkRepository.count())
            assertTrue(serviceRepository.findAll().all { it.claimToken == null && it.claimedUntil == null })
        } finally {
            finish.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `claim skips a row locked by another transaction`() {
        val first = createService("First", nextCheckAt = now.minusSeconds(1))
        val second = createService("Second")
        val firstClaimed = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val firstWorker = executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    assertEquals(first.id, claimNext().id)
                    firstClaimed.countDown()
                    assertTrue(finish.await(5, TimeUnit.SECONDS))
                }
            }
            assertTrue(firstClaimed.await(5, TimeUnit.SECONDS))
            val secondWorker = executor.submit<MonitoredServiceEntity> { claimNext() }
            assertEquals(second.id, secondWorker.get(3, TimeUnit.SECONDS).id)
            finish.countDown()
            firstWorker.get(3, TimeUnit.SECONDS)
        } finally {
            finish.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `active claim prevents another worker from sending HTTP request`() {
        val service = createService()
        val claimed = claimNext()
        assertEquals(service.id, claimed.id)
        assertNotNull(claimed.claimToken)
        assertNotNull(claimed.claimedUntil)
        assertTrue(jdbcTemplate.queryForObject(
            "SELECT claimed_until > CURRENT_TIMESTAMP FROM monitored_services WHERE id = ?",
            Boolean::class.java, service.id
        )!!)

        monitoringService.checkDueServices()

        verifyNoInteractions(httpCheckService)
        assertEquals(claimed.claimToken, reload(service).claimToken)
        assertEquals(0L, checkRepository.count())
    }

    @Test
    fun `expired claim is replaced and abandoned check is completed`() {
        val service = createService()
        val abandonedToken = claimNext().claimToken
        expireClaim(service)
        `when`(httpCheckService.check(anyService())).thenAnswer { invocation ->
            val claimed = invocation.getArgument<MonitoredServiceEntity>(0)
            assertNotNull(claimed.claimToken)
            assertNotEquals(abandonedToken, claimed.claimToken)
            result(CheckResultStatus.SUCCESS)
        }

        monitoringService.checkDueServices()

        assertEquals(1L, checkRepository.count())
        assertEquals(now.plusSeconds(5), reload(service).nextCheckAt)
        assertNull(reload(service).claimToken)
        assertNull(reload(service).claimedUntil)
    }

    @Test
    fun `old worker cannot save result or release a replacement claim`() {
        val service = createService(failures = 2)
        lateinit var replacement: MonitoredServiceEntity
        lateinit var oldToken: UUID
        `when`(httpCheckService.check(anyService())).thenAnswer { invocation ->
            oldToken = requireNotNull(invocation.getArgument<MonitoredServiceEntity>(0).claimToken)
            expireClaim(service)
            replacement = claimNext()
            result(CheckResultStatus.FAILURE)
        }

        monitoringService.checkDueServices()

        assertEquals(0L, checkRepository.count())
        assertEquals(0L, incidentRepository.count())
        assertEquals(2, reload(service).consecutiveFailures)
        assertNull(reload(service).lastCheckedAt)
        assertEquals(0, serviceRepository.releaseClaim(requireNotNull(service.id), oldToken))
        assertEquals(replacement.claimToken, reload(service).claimToken)
        assertEquals(replacement.claimedUntil, reload(service).claimedUntil)
    }

    @Test
    fun `interrupted check releases its claim and stops processing remaining services`() {
        val first = createService("First")
        val second = createService("Second")
        `when`(httpCheckService.check(anyService()))
            .thenAnswer {
                Thread.currentThread().interrupt()
                throw InterruptedException("Worker is stopping")
            }
        try {
            monitoringService.checkDueServices()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        verify(httpCheckService, times(1)).check(anyService())
        assertEquals(0L, checkRepository.count())
        verifyNoInteractions(incidentService)
        assertNull(reload(first).claimToken)
        assertNull(reload(first).claimedUntil)
        assertNull(reload(second).claimToken)
        assertNull(reload(second).lastCheckedAt)
        assertEquals(first.id, claimNext().id)
    }

    @Test
    fun `interrupted worker cannot release a replacement claim`() {
        val service = createService()
        lateinit var replacement: MonitoredServiceEntity
        `when`(httpCheckService.check(anyService())).thenAnswer {
            expireClaim(service)
            replacement = claimNext()
            Thread.currentThread().interrupt()
            throw InterruptedException("Worker is stopping")
        }

        try {
            monitoringService.checkDueServices()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }

        assertEquals(replacement.claimToken, reload(service).claimToken)
        assertEquals(replacement.claimedUntil, reload(service).claimedUntil)
        assertEquals(0L, checkRepository.count())
        verifyNoInteractions(incidentService)
    }

    private fun counter(name: String) = registry.get(name).counter().count()

    private fun operationCount(operation: String) = registry.get("service.monitor.service.operations")
        .tag("operation", operation).counter().count()

    private fun operationAttempts(operation: String) = registry.get("service.monitor.service.operation.attempts")
        .tag("operation", operation).counter().count()

    private fun operationFailures(operation: String) = registry.get("service.monitor.service.operation.failures")
        .tag("operation", operation).counter().count()

    private fun incidentOutcome(operation: String, outcome: String) = registry.get("service.monitor.incident.operation.outcomes")
        .tags("operation", operation, "outcome", outcome).counter().count()

    private fun incidentDuration(operation: String) = registry.get("service.monitor.incident.operation.duration")
        .tag("operation", operation).timer().totalTime(TimeUnit.SECONDS)

    private fun anyService(): MonitoredServiceEntity =
        any(MonitoredServiceEntity::class.java) ?: MonitoredServiceEntity()

    private fun anyInstant(): Instant = any(Instant::class.java) ?: now

    private fun claimNext() = requireNotNull(serviceRepository.claimNextDueService(
        now, UUID.randomUUID(), 5000, emptyList(), false
    ))

    private fun expireClaim(service: MonitoredServiceEntity) {
        jdbcTemplate.update(
            "UPDATE monitored_services SET claimed_until = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE id = ?",
            service.id
        )
    }

    private fun runCheck(status: CheckResultStatus) {
        `when`(httpCheckService.check(anyService()))
            .thenAnswer { result(status) }
        monitoringService.checkDueServices()
        now = now.plusSeconds(6)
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
