package com.example.servicemonitor.config

import com.example.servicemonitor.dto.request.CreateMonitoredServiceRequest
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceRequest
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.metrics.ServiceMonitorMetrics
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.example.servicemonitor.service.MonitoredServiceService
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import jakarta.validation.ConstraintViolationException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoFaultConfigurationTests {
    private val registry = SimpleMeterRegistry()
    private val repository = mock(MonitoredServiceRepository::class.java)
    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java, ValidationAutoConfiguration::class.java))
        .withUserConfiguration(DemoFaultConfiguration::class.java, ServiceMonitorMetrics::class.java, MonitoredServiceService::class.java)
        .withPropertyValues("spring.profiles.active=app")
        .withBean(MeterRegistry::class.java, { registry })
        .withBean(MonitoredServiceRepository::class.java, { repository })

    @AfterEach
    fun closeRegistry() = registry.close()

    @Test
    fun `normal configuration does not create a fault injector`() {
        runner.run { context ->
            assertNull(context.startupFailure)
            assertFalse(context.containsBean("demoCrudFailureInjector"))
            assertEquals(DemoFaultProperties(), context.getBean(DemoFaultProperties::class.java))
        }
    }

    @Test
    fun `failure flag alone cannot enable demonstration faults`() {
        runner.withPropertyValues("app.demo.crud-failures=true").run { context ->
            assertNull(context.startupFailure)
            assertFalse(context.containsBean("demoCrudFailureInjector"))
        }
    }

    @Test
    fun `enabled demo with faults disabled permits normal CRUD`() {
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenAnswer {
            it.getArgument<MonitoredServiceEntity>(0).apply { id = 7 }
        }
        runner.withPropertyValues("app.demo.enabled=true").run { context ->
            assertTrue(context.containsBean("demoCrudFailureInjector"))
            val service = context.getBean(MonitoredServiceService::class.java)
            assertEquals(7L, service.create(CreateMonitoredServiceRequest(name = "Demo", url = "https://demo.example")).id)
            assertEquals(0.0, count("failures", "create"))
        }
    }

    @Test
    fun `all injected failures count attempts and technical failures exactly once before database access`() {
        runner.withPropertyValues("app.demo.enabled=true", "app.demo.crud-failures=true").run { context ->
            val service = context.getBean(MonitoredServiceService::class.java)
            assertFailsWith<IllegalStateException> {
                service.create(CreateMonitoredServiceRequest(name = "Demo", url = "https://demo.example"))
            }
            assertFailsWith<IllegalStateException> {
                service.update(7, UpdateMonitoredServiceRequest(name = "Demo", url = "https://demo.example"))
            }
            assertFailsWith<IllegalStateException> { service.delete(7) }
            for (operation in listOf("create", "update", "delete")) {
                assertEquals(1.0, count("attempts", operation))
                assertEquals(1.0, count("failures", operation))
                assertEquals(0.0, count("rejections", operation))
            }
            verifyNoInteractions(repository)
        }
    }

    @Test
    fun `validation remains outside the injected fault and SLI denominator`() {
        runner.withPropertyValues("app.demo.enabled=true", "app.demo.crud-failures=true").run { context ->
            assertFailsWith<ConstraintViolationException> {
                context.getBean(MonitoredServiceService::class.java).create(CreateMonitoredServiceRequest())
            }
            assertEquals(0.0, count("attempts", "create"))
            assertEquals(0.0, count("failures", "create"))
            verifyNoInteractions(repository)
        }
    }

    @Test
    fun `worker cannot activate the API fault injector`() {
        runner.withPropertyValues("spring.profiles.active=worker", "app.demo.enabled=true", "app.demo.crud-failures=true")
            .run { context ->
                assertNull(context.startupFailure)
                assertFalse(context.containsBean("demoCrudFailureInjector"))
            }
    }

    @Test
    fun `worker faults require demo enabled and stay separate from CRUD faults`() {
        runner.withPropertyValues("spring.profiles.active=worker",
            "app.demo.incident-open-failures=true", "app.demo.incident-resolve-failures=true")
            .run { context ->
                assertNull(context.startupFailure)
                assertFalse(context.containsBean("demoIncidentFailureInjector"))
            }
        runner.withPropertyValues("spring.profiles.active=worker", "app.demo.enabled=true",
            "app.demo.incident-open-failures=true", "app.demo.incident-resolve-failures=true")
            .run { context ->
                assertNull(context.startupFailure)
                assertTrue(context.containsBean("demoIncidentFailureInjector"))
                assertFalse(context.containsBean("demoCrudFailureInjector"))
                val properties = context.getBean(DemoFaultProperties::class.java)
                assertTrue(properties.incidentOpenFailures)
                assertTrue(properties.incidentResolveFailures)
            }
    }

    private fun count(suffix: String, operation: String) = registry.get("service.monitor.service.operation.$suffix")
        .tag("operation", operation).counter().count()
}
