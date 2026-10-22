package com.example.servicemonitor.controller.api

import com.example.servicemonitor.dto.request.CreateMonitoredServiceRequest
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceRequest
import com.example.servicemonitor.dto.response.CheckResultListItem
import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.dto.response.ServiceDetails
import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import jakarta.validation.Valid
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
@RequestMapping("/api/services")
class MonitoredServiceApiController(
    private val monitoredServiceService: MonitoredServiceService,
    private val checkResultService: CheckResultService,
    private val incidentService: IncidentService
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @GetMapping
    fun list(): List<ServiceListItem> = monitoredServiceService.findAllByOrderByNameAsc()

    @GetMapping("/{id}")
    fun details(@PathVariable id: Long): ServiceDetails = monitoredServiceService.findById(id)

    @PostMapping
    fun create(@Valid @RequestBody request: CreateMonitoredServiceRequest): ResponseEntity<ServiceDetails> {
        val service = monitoredServiceService.create(request)
        logger.atInfo()
            .addKeyValue("event", "service_created")
            .addKeyValue("monitored_service_id", service.id)
            .log("Monitored service created: id={}", service.id)
        return ResponseEntity.created(URI.create("/api/services/${service.id}")).body(service)
    }

    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @Valid @RequestBody request: UpdateMonitoredServiceRequest): ServiceDetails {
        val service = monitoredServiceService.update(id, request)
        logger.atInfo()
            .addKeyValue("event", "service_updated")
            .addKeyValue("monitored_service_id", service.id)
            .log("Monitored service updated: id={}", service.id)
        return service
    }

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseEntity<Void> {
        monitoredServiceService.delete(id)
        logger.atInfo()
            .addKeyValue("event", "service_deleted")
            .addKeyValue("monitored_service_id", id)
            .log("Monitored service deleted: id={}", id)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/{id}/checks")
    fun checks(@PathVariable id: Long): List<CheckResultListItem> {
        monitoredServiceService.findById(id)
        return checkResultService.findLatestByServiceId(id)
    }

    @GetMapping("/{id}/incidents")
    fun incidents(@PathVariable id: Long): List<IncidentListItem> {
        monitoredServiceService.findById(id)
        return incidentService.findByServiceId(id)
    }
}
