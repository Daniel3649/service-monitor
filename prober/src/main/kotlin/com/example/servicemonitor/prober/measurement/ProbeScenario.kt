package com.example.servicemonitor.prober.measurement

enum class ProbeScenario(val label: String) {
    CREATE_SERVICE("create"),
    UPDATE_SERVICE("update"),
    OPEN_INCIDENT("incident_open"),
    RESOLVE_INCIDENT("incident_resolve"),
    DELETE_SERVICE("delete"),
}
