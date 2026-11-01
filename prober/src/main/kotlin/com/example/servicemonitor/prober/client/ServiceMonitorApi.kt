package com.example.servicemonitor.prober.client

import com.example.servicemonitor.prober.client.model.Incident
import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceSettings
import com.example.servicemonitor.prober.measurement.Deadline

interface ServiceMonitorApi {
    fun listServices(): List<MonitoredService>
    fun getService(serviceId: Long, deadline: Deadline): MonitoredService
    fun createService(settings: ServiceSettings, deadline: Deadline): MonitoredService
    fun updateService(serviceId: Long, settings: ServiceSettings, deadline: Deadline): MonitoredService
    fun deleteService(serviceId: Long, deadline: Deadline? = null)
    fun verifyServiceDeleted(serviceId: Long, deadline: Deadline)
    fun listIncidents(serviceId: Long? = null, deadline: Deadline? = null): List<Incident>
}
