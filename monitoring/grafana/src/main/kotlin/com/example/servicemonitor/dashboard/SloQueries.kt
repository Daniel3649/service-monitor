package com.example.servicemonitor.dashboard

import java.nio.file.Path
import kotlin.io.path.readText

class SloQueries(private val definitions: String) {
    private val defaultOutput = "report_sla_pct\n"

    init {
        require(definitions.endsWith(defaultOutput)) { "Expected MetricsQL definitions ending in report_sla_pct" }
    }

    fun expression(output: String): String = definitions.removeSuffix(defaultOutput) + output + "\n"

    fun serviceOperationCounters(): List<Query> = listOf(
        Query(increase("service_monitor_service_operations_total", "service-monitor-app", groupByOperation = true), "{{operation}} · успех"),
        Query(increase("service_monitor_service_operation_failures_total", "service-monitor-app", groupByOperation = true), "{{operation}} · сбой", refId = "B"),
    )

    fun incidentCounters(): List<Query> = listOf(
        Query(increase("service_monitor_incidents_opened_total", "service-monitor-worker"), "Открыто"),
        Query(increase("service_monitor_incidents_resolved_total", "service-monitor-worker"), "Закрыто", refId = "B"),
    )

    private fun increase(metric: String, application: String, groupByOperation: Boolean = false): String {
        val labels = "namespace=\"service-monitor\",job=\"service-monitor-pods\",application=\"$application\""
        val aggregation = if (groupByOperation) "sum by (operation) " else "sum"
        return "$aggregation(increase($metric{$labels}[5m]))"
    }

    companion object {
        fun fromFile(path: Path): SloQueries = SloQueries(path.readText())
    }
}
