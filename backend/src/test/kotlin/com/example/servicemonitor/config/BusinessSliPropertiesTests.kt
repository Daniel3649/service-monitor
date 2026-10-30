package com.example.servicemonitor.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BusinessSliPropertiesTests {
    private val runner = ApplicationContextRunner()
        .withUserConfiguration(MonitoringConfiguration::class.java)
        .withPropertyValues("app.monitoring.failure-threshold=3", "app.monitoring.recovery-threshold=2")

    @Test
    fun `deadlines default to demo thresholds and can be overridden`() {
        runner.run { context ->
            assertNull(context.startupFailure)
            assertEquals(BusinessSliProperties(20_000, 15_000), context.getBean(BusinessSliProperties::class.java))
        }
        runner.withPropertyValues(
            "app.business-sli.incident-open-deadline-ms=90000",
            "app.business-sli.incident-resolve-deadline-ms=60000"
        ).run { context ->
            assertNull(context.startupFailure)
            assertEquals(BusinessSliProperties(90_000, 60_000), context.getBean(BusinessSliProperties::class.java))
        }
    }

    @ParameterizedTest
    @CsvSource("0,15000", "-1,15000", "20000,0", "20000,-1")
    fun `deadlines must be positive`(openMs: Long, resolveMs: Long) {
        runner.withPropertyValues(
            "app.business-sli.incident-open-deadline-ms=$openMs",
            "app.business-sli.incident-resolve-deadline-ms=$resolveMs"
        ).run { context -> assertNotNull(context.startupFailure) }
    }
}
