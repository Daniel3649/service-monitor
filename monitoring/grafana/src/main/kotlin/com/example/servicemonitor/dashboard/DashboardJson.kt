package com.example.servicemonitor.dashboard

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import java.nio.file.Path
import kotlin.io.path.writeText

object DashboardJson {
    private val objectMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .defaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
        .build()

    fun serialize(dashboard: Dashboard): String = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(dashboard) + "\n"

    fun write(dashboard: Dashboard, path: Path) = path.writeText(serialize(dashboard))
}
