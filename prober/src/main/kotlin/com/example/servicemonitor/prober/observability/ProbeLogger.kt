package com.example.servicemonitor.prober.observability

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant

fun interface ProbeLogger {
    fun write(event: String, fields: Map<String, Any?>)

    fun log(event: String, vararg fields: Pair<String, Any?>) = write(event, fields.toMap())

    companion object {
        val NONE = ProbeLogger { _, _ -> }

        fun stdout(): ProbeLogger {
            val objectMapper = jacksonObjectMapper()
            return ProbeLogger { event, fields ->
                println(objectMapper.writeValueAsString(mapOf(
                    "timestamp" to Instant.now().toString(),
                    "service.name" to "service-monitor-business-prober",
                    "event" to event,
                ) + fields))
            }
        }
    }
}
