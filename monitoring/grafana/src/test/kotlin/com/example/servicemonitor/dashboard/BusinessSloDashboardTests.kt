package com.example.servicemonitor.dashboard

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.*

class BusinessSloDashboardTests {
    private val directory = Path.of(System.getProperty("dashboard.directory"))
    private val queries = SloQueries.fromFile(directory.resolve("../business-slo.metricsql"))
    private val generator = BusinessSloDashboard(queries)
    private val dashboard = generator.build()

    @Test fun `generated JSON matches the committed dashboard and generation is repeatable`() {
        val objectMapper = jacksonObjectMapper()
        val committedJson = directory.resolve("service-monitor-business-slo.json").readText()
        assertEquals(objectMapper.readTree(committedJson), objectMapper.readTree(DashboardJson.serialize(dashboard)),
            "Run make grafana-dashboard after changing formulas or dashboard code")
        assertEquals(dashboard, generator.build())
    }

    @Test fun `all charts and status indicators explicitly use VictoriaMetrics`() {
        val queryPanels = dashboard.panels.filter { it.targets != null }
        assertEquals(12, queryPanels.size)
        for (panel in queryPanels) {
            assertEquals(DataSource(), panel.datasource, panel.title)
            for (query in panel.targets.orEmpty()) {
                assertEquals(DataSource(), query.datasource)
                assertEquals("code", query.editorMode)
            }
        }
    }

    @Test fun `three application and three probe SLIs use canonical queries and SLO 99 percent`() {
        for (output in listOf("app_crud", "app_open", "app_resolve", "probe_crud", "probe_open", "probe_resolve")) {
            val panel = dashboard.panels.single { panel -> panel.targets?.any { it.expr == queries.expression("100 * $output") } == true }
            val defaults = assertNotNull(panel.fieldConfig).defaults
            assertEquals("percent", defaults.unit)
            assertEquals(99, assertNotNull(defaults.thresholds).steps.last().value)
            assertFalse(assertNotNull(defaults.custom).spanNulls)
        }
    }

    @Test fun `SLA requires full history and missing status is neutral`() {
        val sla = dashboard.panels.single { it.title.startsWith("SLA за час") }
        val slaQuery = assertNotNull(sla.targets).single()
        assertEquals(queries.expression("report_sla_pct and (report_ready == 1)"), slaQuery.expr)
        assertFalse(slaQuery.instant)
        assertTrue(slaQuery.range)
        val defaults = assertNotNull(sla.fieldConfig).defaults
        assertEquals(95, assertNotNull(defaults.thresholds).steps.last().value)
        assertEquals("Нужна история", defaults.noValue)

        val status = dashboard.panels.single { it.title == "Статус SLA" }
        val statusQuery = assertNotNull(status.targets).single()
        assertEquals(queries.expression("sla_met"), statusQuery.expr)
        assertTrue(statusQuery.instant)
        assertFalse(statusQuery.range)
        val mapping = assertNotNull(status.fieldConfig?.defaults?.mappings).filterIsInstance<NoDataMapping>().single()
        assertEquals("gray", mapping.options.result.color)
        assertEquals("Нужна история", mapping.options.result.text)
    }

    @Test fun `panel identity time resolution and layout are preserved`() {
        assertEquals("service-monitor-business-slo", dashboard.uid)
        assertEquals("30s", dashboard.timepicker.nowDelay)
        assertEquals(16, dashboard.panels.size)
        assertEquals(9, dashboard.panels.count { it.type == "timeseries" })
        assertEquals(dashboard.panels.size, dashboard.panels.map { it.id }.toSet().size)
        for ((index, panel) in dashboard.panels.withIndex()) {
            val position = panel.gridPos
            assertTrue(position.x >= 0 && position.x + position.w <= 24)
            if (panel.type == "timeseries") assertEquals("1m", panel.interval)
            for (other in dashboard.panels.drop(index + 1)) {
                val next = other.gridPos
                val overlap = position.x < next.x + next.w && next.x < position.x + position.w &&
                    position.y < next.y + next.h && next.y < position.y + position.h
                assertFalse(overlap, "Overlapping panels: ${panel.title} / ${other.title}")
            }
        }
    }

    @Test fun `raw counters have no default threshold and failures are red`() {
        val counters = dashboard.panels.filter { it.type == "timeseries" && it.fieldConfig?.defaults?.thresholds == null }
        assertEquals(2, counters.size)
        for (panel in counters) assertEquals("off", panel.fieldConfig?.defaults?.custom?.thresholdsStyle?.mode)
        val operations = counters.single { it.title == "Операции с сервисами за 5 минут" }
        val override = assertNotNull(operations.fieldConfig).overrides.single()
        assertEquals(".*сбой", override.matcher.options)
        assertEquals("red", override.properties.single().value.fixedColor)
    }

    @Test fun `query definitions must have the expected output marker`() {
        assertFailsWith<IllegalArgumentException> { SloQueries("WITH ()\nunknown_output\n") }
        val source = "WITH (sli = 1)\nreport_sla_pct\n"
        assertEquals("WITH (sli = 1)\nsli\n", SloQueries(source).expression("sli"))
    }
}
