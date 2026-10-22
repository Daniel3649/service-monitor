package com.example.servicemonitor.metrics

import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

class ServiceMonitorMetricsTests {
    private val registry = SimpleMeterRegistry()

    @AfterEach
    fun closeRegistry() {
        registry.close()
    }

    @ParameterizedTest
    @EnumSource(CheckResultStatus::class)
    fun `check duration is recorded once in seconds under its result`(status: CheckResultStatus) {
        val metrics = ServiceMonitorMetrics(registry)

        metrics.recordCheck(HttpCheckResult(Instant.EPOCH, 200, 250, status))

        val timer = registry.get("service.monitor.check.duration")
            .tag("result", status.name.lowercase(Locale.ROOT))
            .timer()
        assertEquals(1L, timer.count())
        assertEquals(0.25, timer.totalTime(TimeUnit.SECONDS), 0.000001)
        assertEquals(1L, registry.find("service.monitor.check.duration").timers().sumOf { it.count() })
    }
}
