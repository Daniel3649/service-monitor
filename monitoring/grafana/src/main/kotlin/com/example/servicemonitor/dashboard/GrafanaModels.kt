package com.example.servicemonitor.dashboard

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

data class Dashboard(
    val panels: List<Panel>,
    val uid: String = "service-monitor-business-slo",
    val title: String = "Service Monitor · Business SLI / SLO / SLA",
    val description: String = "Три бизнес-функции: CRUD, обнаружение отказа и подтверждение восстановления. SLO 99%, SLA 95%, бюджет 3 минуты",
    val schemaVersion: Int = 41,
    val version: Int = 1,
    val editable: Boolean = false,
    val tags: List<String> = listOf("service-monitor", "business", "sli", "slo", "sla"),
    val timezone: String = "browser",
    val refresh: String = "15s",
    val time: TimeRange = TimeRange(),
    val timepicker: TimePicker = TimePicker(),
    val templating: EmptyConfiguration = EmptyConfiguration(),
    val annotations: EmptyConfiguration = EmptyConfiguration(),
    val links: List<String> = emptyList(),
)

data class TimeRange(val from: String = "now-2h", val to: String = "now")
data class TimePicker(
    val nowDelay: String = "30s",
    @get:JsonProperty("refresh_intervals") val refreshIntervals: List<String> = listOf("15s", "30s", "1m", "5m"),
)
data class EmptyConfiguration(val list: List<String> = emptyList())

data class Panel(
    val id: Int,
    val type: String,
    val title: String,
    val gridPos: PanelPosition,
    val description: String? = null,
    val datasource: DataSource? = null,
    val targets: List<Query>? = null,
    val fieldConfig: FieldConfiguration? = null,
    val options: PanelOptions? = null,
    val maxDataPoints: Int? = null,
    val interval: String? = null,
    val collapsed: Boolean? = null,
    val panels: List<Panel>? = null,
)

data class PanelPosition(val x: Int, val y: Int, val w: Int, val h: Int)
data class DataSource(val type: String = "prometheus", val uid: String = "victoriametrics")
data class Query(
    val expr: String,
    val legendFormat: String,
    val refId: String = "A",
    val datasource: DataSource = DataSource(),
    val editorMode: String = "code",
    val instant: Boolean = false,
    val range: Boolean = !instant,
)

interface PanelOptions
data class TextOptions(val content: String, val mode: String = "markdown") : PanelOptions
data class StatusOptions(
    val colorMode: String = "value",
    val graphMode: String = "none",
    val justifyMode: String = "auto",
    val orientation: String = "horizontal",
    val textMode: String = "auto",
    val reduceOptions: ReduceOptions = ReduceOptions(),
) : PanelOptions
data class ReduceOptions(val values: Boolean = false, val calcs: List<String> = listOf("last"), val fields: String = "")
data class ChartOptions(val tooltip: Tooltip = Tooltip(), val legend: Legend = Legend()) : PanelOptions
data class Tooltip(val mode: String = "multi", val sort: String = "desc")
data class Legend(val displayMode: String = "list", val placement: String = "bottom", val calcs: List<String> = emptyList())

data class FieldConfiguration(val defaults: FieldDefaults, val overrides: List<FieldOverride> = emptyList())
data class FieldDefaults(
    val unit: String = "short",
    val decimals: Int = 2,
    val noValue: String = "Нет данных",
    val color: FieldColor? = null,
    val min: Int? = null,
    val max: Int? = null,
    val thresholds: Thresholds? = null,
    val mappings: List<ValueMapping>? = null,
    val custom: ChartStyle? = null,
)
data class FieldColor(val mode: String = "palette-classic", val fixedColor: String? = null)
data class Thresholds(val steps: List<ThresholdStep>, val mode: String = "absolute") {
    companion object {
        fun at(target: Int): Thresholds = Thresholds(listOf(ThresholdStep("red", null), ThresholdStep("orange", target)))
    }
}
data class ThresholdStep(val color: String, @get:JsonInclude(JsonInclude.Include.ALWAYS) val value: Int?)
data class ChartStyle(
    val thresholdsStyle: ThresholdStyle,
    val drawStyle: String = "line",
    val lineInterpolation: String = "linear",
    val lineWidth: Int = 2,
    val fillOpacity: Int = 8,
    val showPoints: String = "never",
    val spanNulls: Boolean = false,
    val axisPlacement: String = "auto",
)
data class ThresholdStyle(val mode: String)
interface ValueMapping
data class BinaryMapping(val options: Map<String, DisplayValue>, val type: String = "value") : ValueMapping
data class NoDataMapping(val options: NoDataOptions, val type: String = "special") : ValueMapping
data class NoDataOptions(val result: DisplayValue, val match: String = "null")
data class DisplayValue(val text: String, val color: String, val index: Int)
data class FieldOverride(val matcher: FieldMatcher, val properties: List<FieldProperty>)
data class FieldMatcher(val options: String, val id: String = "byRegexp")
data class FieldProperty(val value: FieldColor, val id: String = "color")
