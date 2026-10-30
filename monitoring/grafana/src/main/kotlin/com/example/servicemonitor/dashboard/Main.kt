package com.example.servicemonitor.dashboard

import java.nio.file.Path

fun main(args: Array<String>) {
    require(args.size == 1) { "Usage: service-monitor-dashboard <dashboard-directory>" }
    val directory = Path.of(args.single()).toAbsolutePath().normalize()
    val queries = SloQueries.fromFile(directory.resolve("../business-slo.metricsql"))
    val dashboard = BusinessSloDashboard(queries).build()
    val output = directory.resolve("service-monitor-business-slo.json")
    DashboardJson.write(dashboard, output)
    println("Updated $output")
}
