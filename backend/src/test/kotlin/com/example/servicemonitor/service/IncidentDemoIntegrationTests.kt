package com.example.servicemonitor.service

import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.IncidentRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import io.micrometer.core.instrument.MeterRegistry
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
import org.springframework.test.context.ActiveProfiles
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@EnabledIfEnvironmentVariable(named = "MONITORING_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@ActiveProfiles("worker")
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = [
    "spring.datasource.url=\${MONITORING_TEST_DB_URL}",
    "spring.datasource.username=monitoring_test",
    "spring.datasource.password=monitoring_test",
    "app.scheduler.enabled=false",
    "app.metrics.port=0",
    "app.demo.enabled=true",
    "app.demo.incident-open-failures=true",
    "app.demo.incident-resolve-failures=true"
])
class IncidentDemoIntegrationTests {
    @Autowired private lateinit var services: MonitoredServiceRepository
    @Autowired private lateinit var incidents: IncidentRepository
    @Autowired private lateinit var incidentService: IncidentService
    @Autowired private lateinit var registry: MeterRegistry

    @BeforeEach
    fun clearServices() = services.deleteAll()

    @Test
    fun `opening failure rolls back the incident and counts exactly one technical error`() {
        val service = newService()
        val errorsBefore = outcome("open", "error")
        val openedBefore = registry.get("service.monitor.incidents.opened").counter().count()

        assertFailsWith<IllegalStateException> { incidentService.open(service, Instant.now()) }

        assertEquals(0L, incidents.count())
        assertEquals(errorsBefore + 1, outcome("open", "error"))
        assertEquals(openedBefore, registry.get("service.monitor.incidents.opened").counter().count())
    }

    @Test
    fun `resolution failure preserves the open incident and counts exactly one technical error`() {
        val service = newService()
        incidents.saveAndFlush(IncidentEntity(service = service, startedAt = Instant.now()))
        val errorsBefore = outcome("resolve", "error")
        val resolvedBefore = registry.get("service.monitor.incidents.resolved").counter().count()

        assertFailsWith<IllegalStateException> { incidentService.resolve(requireNotNull(service.id), Instant.now()) }

        assertNull(incidents.findAll().single().resolvedAt)
        assertEquals(errorsBefore + 1, outcome("resolve", "error"))
        assertEquals(resolvedBefore, registry.get("service.monitor.incidents.resolved").counter().count())
    }

    @Test
    fun `demo faults do not turn idempotent calls into technical errors`() {
        val service = newService()
        val openErrors = outcome("open", "error")
        val resolveErrors = outcome("resolve", "error")
        val skippedResolutions = outcome("resolve", "not_required")
        val skippedOpenings = outcome("open", "not_required")

        incidentService.resolve(requireNotNull(service.id), Instant.now())
        incidents.saveAndFlush(IncidentEntity(service = service, startedAt = Instant.now()))
        incidentService.open(service, Instant.now())

        assertEquals(openErrors, outcome("open", "error"))
        assertEquals(resolveErrors, outcome("resolve", "error"))
        assertEquals(skippedResolutions + 1, outcome("resolve", "not_required"))
        assertEquals(skippedOpenings + 1, outcome("open", "not_required"))
    }

    private fun newService() = services.saveAndFlush(MonitoredServiceEntity(
        name = "Demo target", url = "https://demo.example"
    ))

    private fun outcome(operation: String, result: String) = registry.get("service.monitor.incident.operation.outcomes")
        .tags("operation", operation, "outcome", result).counter().count()
}
