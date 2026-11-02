package com.example.servicemonitor.prober.observability

import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.example.servicemonitor.prober.measurement.ProbeScenario
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import java.util.concurrent.atomic.AtomicLong

private const val METRIC_PREFIX = "service.monitor.business.probe"

class ProbeMetrics : AutoCloseable {
    private val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT).apply {
        config().commonTags("application", "service-monitor-business-prober")
    }

    private class ScenarioMetrics(
        val outcomes: Map<ProbeOutcome, Counter>,
        val skipped: Counter,
        val lastFinishedAtMillis: AtomicLong,
    )

    private val scenarios = ProbeScenario.entries.associateWith { scenario ->
        ScenarioMetrics(
            outcomes = ProbeOutcome.entries.associateWith { outcome ->
                Counter.builder("$METRIC_PREFIX.scenario.outcomes")
                    .description("Completed business scenarios by outcome")
                    .tags("scenario", scenario.label, "outcome", outcome.label)
                    .register(registry)
            },
            skipped = Counter.builder("$METRIC_PREFIX.scenario.skipped")
                .description("Scenarios whose prerequisites failed")
                .tag("scenario", scenario.label)
                .register(registry),
            lastFinishedAtMillis = registerTimestamp(
                "$METRIC_PREFIX.scenario.last.finished.timestamp.seconds",
                "Last scenario result", "scenario", scenario.label
            ),
        )
    }

    private val apiOutcomes = ProbeOutcome.entries.associateWith { outcome ->
        Counter.builder("$METRIC_PREFIX.api.checks")
            .description("Independent API read checks")
            .tag("outcome", outcome.label)
            .register(registry)
    }

    private val lastApiCheckFinishedAtMillis = registerTimestamp(
        "$METRIC_PREFIX.api.last.finished.timestamp.seconds", "Last API read result"
    )

    fun recordScenario(scenario: ProbeScenario, outcome: ProbeOutcome) {
        val metrics = scenarios.getValue(scenario)
        metrics.outcomes.getValue(outcome).increment()
        metrics.lastFinishedAtMillis.set(System.currentTimeMillis())
    }

    fun skipScenarios(vararg skippedScenarios: ProbeScenario) {
        skippedScenarios.forEach { scenarios.getValue(it).skipped.increment() }
    }

    fun recordApiCheck(outcome: ProbeOutcome) {
        apiOutcomes.getValue(outcome).increment()
        lastApiCheckFinishedAtMillis.set(System.currentTimeMillis())
    }

    fun render(): String = registry.scrape()

    override fun close() = registry.close()

    private fun registerTimestamp(name: String, description: String, vararg tags: String): AtomicLong {
        val timestampMillis = AtomicLong()
        Gauge.builder(name, timestampMillis) { it.get() / 1000.0 }
            .description(description)
            .tags(*tags)
            .register(registry)
        return timestampMillis
    }
}
