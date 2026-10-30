package com.example.servicemonitor.dashboard

class PanelFactory(private val queries: SloQueries) {
    private var nextId = 1

    fun explanation(title: String, content: String): Panel = Panel(
        id = nextId++, type = "text", title = title,
        gridPos = PanelPosition(x = 0, y = 0, w = 24, h = 4),
        options = TextOptions(content),
    )

    fun section(title: String, top: Int): Panel = Panel(
        id = nextId++, type = "row", title = title,
        gridPos = PanelPosition(x = 0, y = top, w = 24, h = 1),
        collapsed = false, panels = emptyList(),
    )

    fun status(
        title: String, output: String, left: Int,
        failureText: String, successText: String, description: String,
        noDataText: String = "Нет данных",
    ): Panel = Panel(
        id = nextId++, type = "stat", title = title, description = description,
        gridPos = PanelPosition(x = left, y = 4, w = 8, h = 4),
        datasource = DataSource(),
        targets = listOf(Query(expr = queries.expression(output), legendFormat = title, instant = true)),
        fieldConfig = FieldConfiguration(FieldDefaults(
            unit = "none", decimals = 0, noValue = noDataText,
            mappings = listOf(
                BinaryMapping(mapOf("0" to DisplayValue(failureText, "red", 0), "1" to DisplayValue(successText, "green", 1))),
                NoDataMapping(NoDataOptions(DisplayValue(noDataText, "gray", 2))),
            ),
        )),
        options = StatusOptions(),
    )

    fun businessSli(title: String, output: String, left: Int, top: Int, description: String): Panel = percentageChart(
        title = "$title · SLO ≥99%", output = "100 * $output", legend = "SLI, %",
        left = left, top = top, width = 8, targetPercent = 99, description = description,
    )

    fun percentageChart(
        title: String, output: String, legend: String, left: Int, top: Int, width: Int,
        targetPercent: Int, description: String, noDataText: String = "Нет данных",
    ): Panel = lineChart(
        title = title, description = description, left = left, top = top, width = width,
        queries = listOf(Query(expr = queries.expression(output), legendFormat = legend)),
        defaults = FieldDefaults(unit = "percent", min = 0, max = 100,
            thresholds = Thresholds.at(targetPercent), noValue = noDataText),
    )

    fun counters(
        title: String, queries: List<Query>, left: Int, top: Int, width: Int,
        redSeriesPattern: String? = null,
    ): Panel {
        val overrides = if (redSeriesPattern == null) emptyList() else listOf(FieldOverride(
            matcher = FieldMatcher(redSeriesPattern),
            properties = listOf(FieldProperty(FieldColor(mode = "fixed", fixedColor = "red"))),
        ))
        return lineChart(title, queries, left, top, width,
            defaults = FieldDefaults(min = 0, decimals = 0), overrides = overrides)
    }

    private fun lineChart(
        title: String, queries: List<Query>, left: Int, top: Int, width: Int,
        defaults: FieldDefaults, description: String = "", overrides: List<FieldOverride> = emptyList(),
    ): Panel = Panel(
        id = nextId++, type = "timeseries", title = title, description = description,
        gridPos = PanelPosition(x = left, y = top, w = width, h = 8),
        datasource = DataSource(), targets = queries, maxDataPoints = 1200, interval = "1m",
        fieldConfig = FieldConfiguration(defaults.copy(
            color = FieldColor(),
            custom = ChartStyle(ThresholdStyle(if (defaults.thresholds == null) "off" else "dashed")),
        ), overrides),
        options = ChartOptions(),
    )
}
