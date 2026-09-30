package com.example.servicemonitor.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MonitoringPropertiesTests {
    private val runner = ApplicationContextRunner()
        .withUserConfiguration(MonitoringConfiguration::class.java)

    @Test
    fun `thresholds are bound from configuration`() {
        runner.withPropertyValues(
            "app.monitoring.failure-threshold=5",
            "app.monitoring.recovery-threshold=3"
        ).run { context ->
            assertNull(context.startupFailure)
            val properties = context.getBean(MonitoringProperties::class.java)
            assertEquals(5, properties.failureThreshold)
            assertEquals(3, properties.recoveryThreshold)
        }
    }

    @ParameterizedTest
    @CsvSource("0,2", "3,0", "-1,2", "3,-1")
    fun `thresholds must be positive`(failures: Int, successes: Int) {
        runner.withPropertyValues(
            "app.monitoring.failure-threshold=$failures",
            "app.monitoring.recovery-threshold=$successes"
        ).run { context -> assertNotNull(context.startupFailure) }
    }

    @Test
    fun `missing thresholds fail startup`() {
        runner.run { context -> assertNotNull(context.startupFailure) }
    }
}
